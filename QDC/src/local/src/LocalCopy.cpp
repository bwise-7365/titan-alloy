#include <qdc/local/LocalCopy.hpp>
#include "NativeFile.hpp"
#include "Archive.hpp"
#include "ArchiveWriter.hpp"
#include <qdc/local/LocalDirectoryReader.hpp>
#include <algorithm>
#include <QCryptographicHash>
#include <array>
#include <limits>
#include <map>
#include <set>
#include <stdexcept>

using qdc::local::native::File;
using std::exception;
using std::optional;
using std::runtime_error;
using std::uintmax_t;
using std::vector;

namespace qdc::local {
namespace {
using namespace domain;
using namespace app;
namespace fs = std::filesystem;

struct Stop {};
struct Node {
    Path source;
    FileStamp stamp;
    vector<Node> children;
    uintmax_t bytes = 0;
    optional<std::size_t> archiveOrdinal{};
};
using Identity = std::pair<std::uint64_t, std::uint64_t>;
Identity key(const FileStamp& stamp) { return {stamp.volume, stamp.index}; }

void unchanged(const FileStamp& expected, const FileStamp& actual) {
    if (!expected.sameObject(actual) || ((expected.kind == Kind::File) && (expected != actual))) {
        throw runtime_error("File or directory changed since it was selected");
    }
}

bool contains(const FileStamp& directory, const Path& path) {
    for (auto current = optional{localPath(path)}; current; current = current->parent()) {
        if (native::required(current->path).sameObject(directory)) {
            return true;
        }
    }

    return false;
}

ArchiveFormat supportedFormat(const Path& name) {
    const auto format = archiveFormat(name);

    if (!format) {
        throw runtime_error("Use .zip, .tar, .tgz or .tar.gz for the archive name");
    }

    return *format;
}

Collision collisionType(Kind source, Kind existing) {
    if (source != existing) {
        return Collision::DifferentKind;
    }

    if (existing == Kind::Directory) {
        return Collision::Directory;
    }

    return Collision::File;
}

class Transfer {
public:
    Transfer(const CopyPlan& input, CopyControl& control, const ITrash* trash, const LocalDirectoryReader* reader)
        : plan_(input), control_(control), trash_(trash), reader_(reader),
          itemSource_(input.source.path), itemTarget_(input.destination.path) {}

    CopyReport run() {
        try {
            return perform();
        } catch (const Stop&) {
            report_.cancelled = true;
            reportEnd(true, Result::Cancelled, {});
        } catch (const exception& error) {
            reportEnd(plan_.operation == Operation::CreateArchive, Result::Failed, error.what());
        }

        return std::move(report_);
    }

private:
    // Names the file in progress, if that is wanted and known, or else the whole item.
    void reportEnd(bool nameCurrent, Result result, std::string detail) {
        auto source = itemSource_;
        auto target = itemTarget_;

        if (nameCurrent && !current_.empty()) {
            source = current_;
        }

        if (nameCurrent && !currentTarget_.empty()) {
            target = currentTarget_;
        }

        report_.items.push_back({source, target, result, std::move(detail)});
    }

    const CopyPlan& plan_;
    CopyControl& control_;
    const ITrash* trash_;
    const LocalDirectoryReader* reader_;
    std::unique_ptr<ArchiveStream> archive_;
    struct PendingMember {
        const Node* node;
        Path target;
        FileStamp parent;
        optional<FileStamp> existing;
    };
    vector<PendingMember> pendingMembers_;
    CopyReport report_;
    Progress progress_;
    Path current_, currentTarget_;

    // The selected item being handled, or the two folders before the first one.
    // Reports fall back on these when current_ or currentTarget_ is empty, as
    // currentTarget_ is during a deletion.
    Path itemSource_, itemTarget_;
    FileStamp sourceRoot_{}, destinationRoot_{};
    optional<std::uint64_t> sourceMount_;
    std::set<Identity> sources_, outputs_;
    std::map<Path, FileStamp> verifiedOutputs_;
    std::size_t packingCount_ = 0;
    std::array<optional<Choice>, 3> rules_{};
    vector<char> buffer_ = vector<char>(256 * 1024);

    void check() {
        if (!control_.checkpoint()) {
            throw Stop{};
        }
    }

    CopyReport perform() {
        check();

        if (!plan_.destination.local()) {
            throw runtime_error("Archives are read-only destinations");
        }

        destinationRoot_ = native::directory(plan_.destination.path);

        if (plan_.source.archive) {
            return copyOut();
        }

        sourceRoot_ = native::directory(plan_.source.path);
        sourceMount_ = native::mountId(plan_.source.path);

        if (plan_.operation == Operation::MakeDirectory) {
            return makeDirectory();
        }

        if (plan_.operation == Operation::CreateArchive) {
            return createArchive();
        }

        validateRequest();
        validateItems();

        // Discover the complete tree and protect source identities before
        // changing anything on disk.
        const auto roots = scanItems();
        progress_.planning = false;
        control_.progress(progress_);
        transferItems(roots);
        return std::move(report_);
    }

    void validateRequest() const {
        if (plan_.external && (plan_.operation != Operation::Copy)) {
            throw runtime_error("External file URLs can only be copied");
        }

        if ((plan_.operation == Operation::Rename) &&
            ((plan_.source.path != plan_.destination.path) || (plan_.items.size() != 1))) {
            throw runtime_error("Rename requires one item in the same directory");
        }

        if (plan_.items.empty()) {
            throw runtime_error("No entries selected");
        }
    }

    // One bad name or target rejects the whole job, before anything is scanned.
    void validateItems() {
        std::set<Path> requested;

        for (const auto& item : plan_.items) {
            check();
            native::validateName(item.name);
            native::validateName(item.target);

            if (!requested.insert(item.target).second) {
                throw runtime_error("Duplicate destination names in this job");
            }

            if (!deleting() && item.expected && (item.expected->kind == Kind::Directory) &&
                contains(*item.expected, plan_.destination.path)) {
                throw runtime_error("Cannot copy a directory into itself or a descendant");
            }
        }
    }

    // An item that cannot be read is reported and left out. It need not block
    // the others.
    vector<std::pair<Node, Path>> scanItems() {
        vector<std::pair<Node, Path>> roots;

        for (const auto& item : plan_.items) {
            itemSource_ = plan_.source.path / item.name;
            itemTarget_ = plan_.destination.path / item.target;
            current_ = itemSource_;
            currentTarget_ = itemTarget_;
            const auto before = progress_.total;

            try {
                roots.emplace_back(scanItem(item), itemTarget_);
            } catch (const exception& error) {
                // Scanning may have failed further down the tree. Name that entry.
                progress_.total = before;
                const auto relative = current_.lexically_relative(itemSource_);
                const auto failedTarget = current_ == itemSource_ ? itemTarget_ : itemTarget_ / relative;
                report_.items.push_back({current_, failedTarget, Result::Failed, error.what()});
            }
        }

        return roots;
    }

    Node scanItem(const CopyItem& item) {
        check();

        if (!item.expected && !plan_.external) {
            throw runtime_error("Cannot verify identity, or unsupported link or special file");
        }

        unchanged(sourceRoot_, native::directory(plan_.source.path));
        auto node = scan(itemSource_, 0, item.expected ? &*item.expected : nullptr);

        // External items arrive without an identity, so validateItems() could
        // not make this test for them.
        if (!deleting() && (node.stamp.kind == Kind::Directory) && contains(node.stamp, itemTarget_.parent_path())) {
            throw runtime_error("Cannot copy or move a directory into itself or a descendant");
        }

        return node;
    }

    void transferItems(const vector<std::pair<Node, Path>>& roots) {
        const bool moving = (plan_.operation == Operation::Move) || (plan_.operation == Operation::Rename);

        for (const auto& [node, target] : roots) {
            itemSource_ = node.source;
            itemTarget_ = target;

            if (deleting()) {
                erase(node);
            }
            else {
                copy(node, target, destinationRoot_, moving);
            }
        }
    }

    Path shownSource(const Node& node) const {
        if (!archive_) {
            return node.source;
        }

        auto shown = plan_.source.path;

        for (const auto& container : plan_.source.archive->containers) {
            shown /= container;
        }

        return shown / node.source;
    }

    Node archiveNode(const ArchiveIndex& index, const Path& path) {
        check();
        const auto found = index.members.find(path);

        if (found == index.members.end()) {
            throw runtime_error("The selected archive member is unavailable");
        }

        const auto& member = found->second;
        const auto size = member.entry.size.value_or(0);
        Node result{path, {member.entry.kind, 0, 0, size, 0}, {}, size, member.ordinal};

        addToTotal(size);

        if (const auto children = index.children.find(path); children != index.children.end()) {
            for (const auto& child : children->second) {
                result.children.push_back(archiveNode(index, child));
            }
        }

        return result;
    }

    CopyReport copyOut() {
        if ((plan_.operation != Operation::Copy) || plan_.external || plan_.items.empty()) {
            throw runtime_error("Only copying out selected members is supported");
        }
        current_ = plan_.source.path;
        currentTarget_ = plan_.destination.path;
        const auto checkpoint = [this] { check(); };
        auto index = reader_ ? reader_->archiveIndex(plan_.source, checkpoint)
            : std::make_shared<const ArchiveIndex>(ArchiveStream(plan_.source, checkpoint).index());
        archive_ = std::make_unique<ArchiveStream>(plan_.source, checkpoint);
        sources_.insert(key(*plan_.source.archive->container));
        vector<std::pair<Node, Path>> roots;
        std::set<Path> requested;
        for (const auto& item : plan_.items) {
            native::validateName(item.name);
            native::validateName(item.target);
            if (!requested.insert(item.target).second) {
                throw runtime_error("Duplicate destination names in this job");
            }
            roots.emplace_back(archiveNode(*index, plan_.source.archive->directory / item.name),
                               plan_.destination.path / item.target);
        }
        progress_.planning = false;
        control_.progress(progress_);

        // Resolve directory merges and file targets first. Then read members
        // in archive order so a TGZ is decompressed in one forward pass.
        for (const auto& [node, target] : roots) {
            copy(node, target, destinationRoot_);
        }
        std::ranges::sort(pendingMembers_, {}, [](const PendingMember& member) {
            return *member.node->archiveOrdinal;
        });
        for (const auto& member : pendingMembers_) {
            const auto& node = *member.node;
            current_ = progress_.current = shownSource(node);
            currentTarget_ = member.target;
            try {
                stream(node, member.target, member.parent, member.existing);
                report_.items.push_back({current_, currentTarget_, Result::Copied, {}});
            } catch (const exception& error) {
                report_.items.push_back({current_, currentTarget_, Result::Failed, error.what()});
            }
        }
        return std::move(report_);
    }

    bool deleting() const {
        return (plan_.operation == Operation::Recycle) || (plan_.operation == Operation::Delete);
    }

    CopyReport makeDirectory() {
        if ((plan_.source != plan_.destination) || (plan_.items.size() != 1)) {
            throw runtime_error("Create directory requires one name in the current folder");
        }

        const auto& name = plan_.items.front().target;
        native::validateName(name);
        const auto target = plan_.destination.path / name;
        progress_.planning = false;
        progress_.current = currentTarget_ = target;
        control_.progress(progress_);
        check();
        unchanged(destinationRoot_, native::directory(target.parent_path()));

        if (!fs::create_directory(target)) {
            return {{{{}, target, Result::Failed, "Directory already exists"}}, false};
        }

        return {{{{}, target, Result::Created, {}}}, false};
    }

    struct ArchiveTarget {
        Path path;
        ArchiveFormat format;
        optional<FileStamp> existing;
    };

    CopyReport createArchive() {
        if (plan_.external || plan_.items.empty()) {
            throw runtime_error("Select local files or directories to archive");
        }

        // Reject a bad archive name before the scan, which may take a while.
        current_ = plan_.source.path;
        currentTarget_ = plan_.destination.path / plan_.archiveName;
        native::validateName(plan_.archiveName);
        supportedFormat(plan_.archiveName);

        const auto roots = scanArchiveItems();
        const auto target = chooseArchive();

        if (!target) {
            return {{{plan_.source.path, currentTarget_, Result::Skipped, {}}}, false};
        }

        writeArchive(roots, *target);
        return {{{plan_.source.path, target->path, Result::Created, {}}}, false};
    }

    // Unlike a copy, an archive is all or nothing. One bad item stops the job.
    vector<Node> scanArchiveItems() {
        vector<Node> roots;
        std::set<Path> selected;

        for (const auto& item : plan_.items) {
            native::validateName(item.name);

            if (!item.expected || !selected.insert(item.name).second) {
                throw runtime_error("An entry is repeated or its identity cannot be verified");
            }

            if ((item.expected->kind == Kind::Directory) && contains(*item.expected, plan_.destination.path)) {
                throw runtime_error("Choose a destination outside the folders being archived");
            }

            unchanged(sourceRoot_, native::directory(plan_.source.path));
            roots.push_back(scan(plan_.source.path / item.name, 0, &*item.expected));
        }

        return roots;
    }

    // Ask until the name is free or may be replaced. Empty means skip, and
    // leaves the refused path in currentTarget_.
    optional<ArchiveTarget> chooseArchive() {
        auto name = plan_.archiveName;

        for (;;) {
            check();
            const auto format = supportedFormat(name);
            const auto path = plan_.destination.path / name;
            currentTarget_ = path;
            unchanged(destinationRoot_, native::directory(path.parent_path()));
            const auto existing = native::inspect(path);

            if (!existing) {
                return ArchiveTarget{path, format, {}};
            }

            const auto answer = askAboutArchive(path, *existing);

            switch (answer.choice) {
            case Choice::Cancel: throw Stop{};
            case Choice::Skip: return {};
            case Choice::Overwrite: return ArchiveTarget{path, format, existing};
            case Choice::Rename:
                // The new name may be taken too, so go around again.
                native::validateName(answer.newName);
                name = answer.newName;
                break;
            }
        }
    }

    Answer askAboutArchive(const Path& path, const FileStamp& existing) {
        const bool file = existing.kind == Kind::File;
        const auto type = file ? Collision::File : Collision::DifferentKind;

        // The old archive may itself be among the files being packed.
        const bool allowReplace = file && !sources_.contains(key(existing));
        const auto answer = control_.decide({plan_.source.path, path, type, allowReplace});

        if ((answer.choice == Choice::Overwrite) && !allowReplace) {
            throw runtime_error("Cannot replace a source entry or a directory with the archive");
        }

        return answer;
    }

    void writeArchive(const vector<Node>& roots, const ArchiveTarget& target) {
        progress_.planning = false;

        for (unsigned retry = 0; retry <= copyRetryLimit; ++retry) {
            progress_.transferred = 0;
            progress_.verification.reset();
            progress_.retry = retry;
            progress_.current = target.path;
            control_.progress(progress_);

            if (packAttempt(roots, target.path, target.format, target.existing)) {
                return;
            }
        }

        throw runtime_error("Archive SHA-256 verification failed after " +
                                 std::to_string(copyRetryLimit + 1) + " attempts");
    }

    bool packAttempt(const vector<Node>& roots, const Path& target, ArchiveFormat format,
                     const optional<FileStamp>& existing) {
        check();
        unchanged(destinationRoot_, native::directory(target.parent_path()));
        if (native::inspect(target) != existing) {
            throw runtime_error("The destination changed. Review it before retrying.");
        }
        native::StagedFile stage(target.parent_path());
        QCryptographicHash hash(QCryptographicHash::Sha256);
        uintmax_t count = 0;
        ArchiveWriter writer(format, [&](std::span<const char> bytes) {
            check();
            stage.file.write(bytes);
            hash.addData(QByteArrayView(bytes.data(), static_cast<qsizetype>(bytes.size())));
            count += bytes.size();
        });
        for (const auto& root : roots) {
            packNode(writer, root, root.source.filename());
        }
        writer.finish();
        stage.file.flush();
        stage.file.close();

        progress_.current = current_ = target;
        progress_.verification = VerificationProgress{0, count};
        control_.progress(progress_);
        const auto staged = native::required(stage.path);
        if (!stage.identity.sameObject(staged) || (staged.size != count)) {
            throw runtime_error("The staging file changed during archive creation");
        }
        if (!verify(stage.path, staged, hash.result())) {
            return false;
        }

        // Do not publish an archive of files that changed while it was being made.
        unchanged(sourceRoot_, native::directory(plan_.source.path));
        for (const auto& root : roots) {
            validateTree(root);
        }
        check();
        unchanged(staged, native::required(stage.path));
        unchanged(destinationRoot_, native::directory(target.parent_path()));
        if (native::inspect(target) != existing) {
            throw runtime_error("The destination changed. Review it before retrying.");
        }
        native::publish(stage.path, target, existing.has_value());
        return true;
    }

    void packNode(ArchiveWriter& writer, const Node& node, const Path& relative) {
        check();
        progress_.current = current_ = node.source;
        control_.progress(progress_);
        native::directory(node.source.parent_path());
        unchanged(node.stamp, native::required(node.source));
        writer.header(relative, node.stamp);
        if (node.stamp.kind == Kind::Directory) {
            for (const auto& child : node.children) {
                packNode(writer, child, relative / child.source.filename());
            }
            return;
        }

        File source(node.source, File::Mode::Read);
        unchanged(node.stamp, source.stamp());
        uintmax_t count = 0;
        for (;;) {
            check();
            const auto size = source.read(buffer_);
            if (!size) {
                break;
            }
            if (size > node.stamp.size - count) {
                throw runtime_error("A source file grew during archive creation");
            }
            writer.write({buffer_.data(), size});
            count += size;
            progress_.transferred += size;
            control_.progress(progress_);
        }
        if (count != node.stamp.size) {
            throw runtime_error("A source file ended before its expected size");
        }
        unchanged(node.stamp, source.stamp());
    }

    void rejectMount(const Path& path, const FileStamp& stamp) {
        if ((stamp.volume != sourceRoot_.volume) || (sourceMount_ && (native::mountId(path) != sourceMount_))) {
            throw runtime_error("Mounted volumes inside the source are unsupported");
        }
    }

    void validateTree(const Node& node, bool crossVolume = false) {
        check();
        unchanged(node.stamp, native::required(node.source));
        rejectMount(node.source, node.stamp);

        if (crossVolume) {
            native::requirePlainData(node.source);
        }

        if (node.stamp.kind == Kind::Directory) {
            std::set<Path> names;
            for (const auto& child : fs::directory_iterator(node.source)) {
                names.insert(child.path().filename());
            }
            if (names.size() != node.children.size()) {
                throw runtime_error("Directory contents changed since planning");
            }
            for (const auto& child : node.children) {
                if (!names.contains(child.source.filename())) {
                    throw runtime_error("Directory contents changed since planning");
                }
                validateTree(child, crossVolume);
            }
        }
    }

    void removeTree(const Node& node, const optional<Path>& counterpart) {
        // Children go first, since only an empty directory can be removed.
        for (const auto& child : node.children) {
            removeTree(child, counterpart ? optional{*counterpart / child.source.filename()} : std::nullopt);
        }

        current_ = progress_.current = node.source;
        control_.progress(progress_);
        check();

        // A move deletes nothing unless its copy is still there and intact.
        if (counterpart) {
            native::directory(counterpart->parent_path());
            unchanged(verifiedOutputs_.at(*counterpart), native::required(*counterpart));
        }

        unchanged(sourceRoot_, native::directory(plan_.source.path));
        native::directory(node.source.parent_path());
        rejectMount(node.source, node.stamp);

        if (counterpart) {
            native::requirePlainData(node.source);
        }

        native::remove(node.source, node.stamp);

        if (counterpart) {
            report_.items.push_back({node.source, *counterpart, Result::Moved, {}});
        }
        else {
            report_.items.push_back({node.source, {}, Result::Deleted, {}});
        }
    }

    void erase(const Node& node) {
        current_ = node.source;
        currentTarget_.clear();

        try {
            unchanged(sourceRoot_, native::directory(plan_.source.path));
            validateTree(node);
            if (plan_.operation == Operation::Recycle) {
                if (!trash_) {
                    throw runtime_error("The trash service is unavailable");
                }
                check();
                unchanged(sourceRoot_, native::directory(plan_.source.path));
                unchanged(node.stamp, native::required(node.source));
                trash_->recycle(node.source);

                // The service may not report every failure, so make sure that the item left.
                if (auto remaining = native::inspect(node.source); remaining && remaining->sameObject(node.stamp)) {
                    throw runtime_error("The original item is still present after the trash operation");
                }
                report_.items.push_back({node.source, {}, Result::Recycled, {}});
            } else {
                removeTree(node, {});
            }
        } catch (const exception& error) {
            report_.items.push_back({current_, {}, Result::Failed, error.what()});
        }
    }

    Node scan(const Path& source, unsigned depth, const FileStamp* expected = nullptr) {
        current_ = source;
        check();
        checkLimits(depth);
        progress_.current = source;
        control_.progress(progress_);
        Node node{source, native::required(source), {}};
        const auto& stamp = node.stamp;

        if (plan_.operation != Operation::Copy) {
            rejectMount(source, stamp);
        }

        if (expected) {
            unchanged(*expected, stamp);
        }

        const bool first = sources_.insert(key(stamp)).second;

        if (stamp.kind == Kind::File) {
            addToTotal(stamp.size);
            node.bytes = stamp.size;
            return node;
        }

        // Files may repeat, as hard links do. A repeated directory is a loop.
        if (!first || (!deleting() && stamp.sameObject(destinationRoot_))) {
            throw runtime_error("Recursive or repeated directory");
        }

        scanChildren(node, depth);
        return node;
    }

    void scanChildren(Node& node, unsigned depth) {
        unchanged(node.stamp, native::directory(node.source));

        for (const auto& child : fs::directory_iterator(node.source)) {
            // An error should name the child, or this directory between children.
            current_ = child.path();
            native::validateName(child.path().filename());
            node.children.push_back(scan(child.path(), depth + 1));
            node.bytes += node.children.back().bytes;
            current_ = node.source;
        }
    }

    // Called once for each entry, since it also counts them for an archive.
    void checkLimits(unsigned depth) {
        if (depth > 256) {
            throw runtime_error("Directory tree is too deep");
        }

        if ((plan_.operation == Operation::CreateArchive) &&
            ((++packingCount_ > archiveMemberLimit) || (depth >= archivePathDepthLimit))) {
            throw runtime_error("The selection exceeds the archive entry or folder depth limit");
        }
    }

    void addToTotal(uintmax_t size) {
        if (size > std::numeric_limits<uintmax_t>::max() - progress_.total) {
            throw runtime_error("Copy size exceeds the supported range");
        }

        progress_.total += size;

        if ((plan_.operation == Operation::CreateArchive) && (progress_.total > archiveByteLimit)) {
            throw runtime_error("The selection exceeds 128 GiB of expanded contents");
        }
    }

    Answer resolve(const Node& node, const Path& target, const FileStamp& existing, bool moving) {
        const auto type = collisionType(node.stamp.kind, existing.kind);
        const bool allowOverwrite = mayOverwrite(type, moving);
        auto& rule = rules_[static_cast<std::size_t>(type)];

        if (rule && ((*rule != Choice::Overwrite) || allowOverwrite)) {
            return {*rule, {}, false};
        }

        auto response = control_.decide({shownSource(node), target, type, allowOverwrite});
        const bool overwrite = response.choice == Choice::Overwrite;

        if (overwrite && !allowOverwrite) {
            throw runtime_error("This operation cannot replace the existing item");
        }

        // A new name suits only one item, so it never becomes a rule.
        if (response.applyAll && (overwrite || (response.choice == Choice::Skip))) {
            rule = response.choice;
        }

        return response;
    }

    // A copy can merge directories. A move replaces only files, and a rename
    // replaces nothing.
    bool mayOverwrite(Collision type, bool moving) const {
        if (type == Collision::DifferentKind) {
            return false;
        }

        if (!moving) {
            return true;
        }

        return (type == Collision::File) && (plan_.operation != Operation::Rename);
    }

    // Where an item goes, once any conflict there is settled.
    struct Destination {
        Path path;
        optional<FileStamp> existing{};
        bool caseOnly = false; // A rename that changes only upper and lower case.
    };

    void copy(const Node& node, const Path& target, const FileStamp& parent, bool moving = false,
              bool moveChild = false) {
        current_ = progress_.current = shownSource(node);
        currentTarget_ = target;
        progress_.verification.reset();
        progress_.retry = 0;
        control_.progress(progress_);

        // Declared outside the try block, so that a failure names the new
        // target when the user chose one.
        Destination destination{target};

        try {
            if (!chooseDestination(node, parent, destination, moving, moveChild)) {
                report_.items.push_back({shownSource(node), destination.path, Result::Skipped, {}});
                return;
            }

            check();
            checkPaths(node, destination.path, parent, destination.existing);

            if (moving) {
                move(node, destination, parent);
            }
            else {
                copyContents(node, destination.path, parent, destination.existing, moveChild);
            }
        } catch (const exception& error) {
            report_.items.push_back({shownSource(node), destination.path, Result::Failed, error.what()});
        }
    }

    // Ask about conflicts until the target is free or may be replaced. False
    // means that the user skipped the item.
    bool chooseDestination(const Node& node, const FileStamp& parent, Destination& destination,
                           bool moving, bool moveChild) {
        for (;;) {
            check();
            unchanged(parent, native::directory(destination.path.parent_path()));
            destination.existing = native::inspect(destination.path);

            if (!destination.existing) {
                return true;
            }

            if (moveChild) {
                throw runtime_error("An item appeared inside the new destination tree");
            }

            const auto& existing = *destination.existing;
            destination.caseOnly = moving && onlyCaseDiffers(node, destination.path, existing);

            if (destination.caseOnly) {
                return true;
            }

            protectSources(node, existing);
            const auto decision = resolve(node, destination.path, existing, moving);

            switch (decision.choice) {
            case Choice::Cancel:
                throw Stop{};
            case Choice::Skip:
                return false;
            case Choice::Rename:
                renameDestination(destination, decision.newName);
                break; // The new name may be taken as well, so look again.
            case Choice::Overwrite:
                if (existing.kind != node.stamp.kind) {
                    throw runtime_error("Cannot replace a directory with a file or vice versa");
                }
                return true;
            }
        }
    }

    static bool onlyCaseDiffers(const Node& node, const Path& target, const FileStamp& existing) {
        return node.stamp.sameObject(existing) && native::caseAlias(node.source, target);
    }

    // Never offer to replace something that this job reads or has written.
    void protectSources(const Node& node, const FileStamp& existing) const {
        if (sources_.contains(key(existing)) || node.stamp.sameObject(existing)) {
            throw runtime_error("Destination is a source item or an alias of one");
        }

        if (outputs_.contains(key(existing))) {
            throw runtime_error("Destination already used by this job");
        }

        if ((existing.kind == Kind::Directory) && contains(existing, plan_.source.path)) {
            throw runtime_error("Destination contains the source");
        }
    }

    void renameDestination(Destination& destination, const Path& newName) {
        native::validateName(newName);

        if (newName == destination.path.filename()) {
            throw runtime_error("The new name is unchanged");
        }

        destination.path = destination.path.parent_path() / newName;
        currentTarget_ = destination.path;
    }

    void move(const Node& node, const Destination& destination, const FileStamp& parent) {
        const bool replace = destination.existing && !destination.caseOnly;

        if ((node.stamp.volume == parent.volume) && native::rename(node.source, destination.path, replace)) {
            progress_.transferred += node.bytes;
            outputs_.insert(key(node.stamp));
            report_.items.push_back({node.source, destination.path, Result::Moved, {}});
        }
        else if (plan_.operation == Operation::Rename) {
            throw runtime_error("Rename cannot cross volumes");
        }
        else {
            crossVolumeMove(node, destination.path, parent, destination.existing);
        }
    }

    void copyContents(const Node& node, const Path& target, const FileStamp& parent,
                      const optional<FileStamp>& existing, bool moving) {
        if (node.stamp.kind == Kind::File) {
            if (archive_) {
                pendingMembers_.push_back({&node, target, parent, existing});
                return;
            }
            stream(node, target, parent, existing);
            report_.items.push_back({node.source, target, Result::Copied, {}});
            return;
        }

        if (!existing && !fs::create_directory(target)) {
            throw runtime_error("A directory appeared at the destination");
        }

        auto directory = native::directory(target);

        if (existing) {
            unchanged(*existing, directory);
        }

        outputs_.insert(key(directory));

        if (moving) {
            verifiedOutputs_.emplace(target, directory);
        }

        report_.items.push_back({shownSource(node), target, existing ? Result::Merged : Result::Created, {}});

        for (const auto& child : node.children) {
            copy(child, target / child.source.filename(), directory, false, moving);
        }
    }

    void crossVolumeMove(const Node& node, const Path& target, const FileStamp& parent,
                         const optional<FileStamp>& existing) {
        const auto before = report_.items.size();
        verifiedOutputs_.clear();
        validateTree(node, true);
        copyContents(node, target, parent, existing, true);

        for (std::size_t i = before; i < report_.items.size(); ++i) {
            if (report_.items[i].result == Result::Failed) {
                return; // Keep the entire source on incomplete copy.
            }
        }

        try {
            // Do not delete a source that changed after it was copied.
            unchanged(sourceRoot_, native::directory(plan_.source.path));
            validateTree(node, true);
            for (const auto& [path, stamp] : verifiedOutputs_) {
                check();
                unchanged(stamp, native::required(path));
            }
            progress_.verification.reset();
            progress_.retry = 0;
            removeTree(node, target);
        } catch (const exception& error) {
            report_.items.push_back({current_, target, Result::Failed,
                                     std::string("Copy published, source removal incomplete: ") + error.what()});
        }
    }

    void stream(const Node& node, const Path& target, const FileStamp& parent,
                const optional<FileStamp>& existing) {
        const auto before = progress_.transferred;

        for (unsigned retry = 0; retry <= copyRetryLimit; ++retry) {
            check();
            progress_.retry = retry;
            progress_.verification.reset();
            progress_.transferred = before;
            control_.progress(progress_);
            if (streamAttempt(node, target, parent, existing)) {
                return;
            }
        }

        progress_.verification.reset();
        progress_.transferred = before;
        control_.progress(progress_);
        throw runtime_error("SHA-256 verification failed after " +
                                 std::to_string(copyRetryLimit + 1) + " attempts");
    }

    void checkPaths(const Node& node, const Path& target, const FileStamp& parent,
                    const optional<FileStamp>& existing) {
        unchanged(parent, native::directory(target.parent_path()));

        if (archive_) {
            archive_->recheck();
        } else {
            unchanged(sourceRoot_, native::directory(plan_.source.path));
            native::directory(node.source.parent_path());
            unchanged(node.stamp, native::required(node.source));
        }

        if (native::inspect(target) != existing) {
            throw runtime_error("Destination changed during transfer. Review it before retrying.");
        }
    }

    // Copy one file through a staging file beside the target. The target is
    // replaced only by the last step. False means that the staged bytes did
    // not match the source, so the caller may try again.
    bool streamAttempt(const Node& node, const Path& target, const FileStamp& parent,
                       const optional<FileStamp>& existing) {
        check();
        checkPaths(node, target, parent, existing);
        optional<QCryptographicHash> sourceHash;

        if (mustVerify()) {
            sourceHash.emplace(QCryptographicHash::Sha256);
        }

        optional<File> input; // Stays empty when the archive supplies the bytes.
        openSource(node, input);
        native::StagedFile stage(target.parent_path());
        fillStage(node, input, stage.file, sourceHash);

        // The transfer may have taken a while, so look at the paths again.
        check();
        checkPaths(node, target, parent, existing);

        if (sourceHash) {
            // Publish verification progress before opening the staged file for read-back.
            progress_.verification = VerificationProgress{0, node.stamp.size};
            control_.progress(progress_);
        }

        const auto staged = native::required(stage.path);

        if (!stage.identity.sameObject(staged) || (staged.size != node.stamp.size)) {
            throw runtime_error("Staging file changed during transfer");
        }

        if (sourceHash && !verify(stage.path, staged, sourceHash->result())) {
            return false;
        }

        // Nothing may have changed during the read-back either.
        check();
        unchanged(staged, native::required(stage.path));
        checkPaths(node, target, parent, existing);
        native::publish(stage.path, target, existing.has_value());
        outputs_.insert(key(staged));

        if (plan_.operation == Operation::Move) {
            verifiedOutputs_.emplace(target, staged);
        }

        return true;
    }

    // Moves and extractions are verified even if the user turned that off. A move
    // goes on to delete its source.
    bool mustVerify() const {
        return archive_ || plan_.verify || (plan_.operation == Operation::Move);
    }

    void openSource(const Node& node, optional<File>& input) {
        if (archive_) {
            archive_->select(*node.archiveOrdinal);
        }
        else {
            input.emplace(node.source, File::Mode::Read);
            unchanged(node.stamp, input->stamp());
        }
    }

    // Write exactly the number of bytes that the scan found, then close both files.
    void fillStage(const Node& node, optional<File>& input, File& stage, optional<QCryptographicHash>& sourceHash) {
        uintmax_t count = 0;

        for (;;) {
            check();
            const auto size = input ? input->read(buffer_) : archive_->read(buffer_);

            if (!size) {
                break;
            }

            if (size > node.stamp.size - count) {
                throw runtime_error("Source grew during the copy");
            }

            if (sourceHash) {
                sourceHash->addData(QByteArrayView(buffer_.data(), static_cast<qsizetype>(size)));
            }

            stage.write({buffer_.data(), size});
            count += size;
            progress_.transferred += size;
            control_.progress(progress_);
        }

        if (count != node.stamp.size) {
            throw runtime_error("Source ended before its expected size");
        }

        if (input) {
            unchanged(node.stamp, input->stamp());
            input->close();
        }

        stage.flush();
        stage.close();
    }

    bool verify(const Path& path, const FileStamp& staged, const QByteArray& expected) {
        check();
        File input(path, File::Mode::Read);
        unchanged(staged, input.stamp());
        QCryptographicHash hash(QCryptographicHash::Sha256);
        auto& status = *progress_.verification;

        for (;;) {
            check();
            const auto size = input.read(buffer_);
            if (!size) {
                break;
            }
            if (size > status.total - status.checked) {
                throw runtime_error("Staging file grew during verification");
            }
            hash.addData(QByteArrayView(buffer_.data(), static_cast<qsizetype>(size)));
            status.checked += size;
            control_.progress(progress_);
        }

        unchanged(staged, input.stamp());
        input.close();
        return (status.checked == status.total) && (hash.result() == expected);
    }
};
}

app::CopyReport LocalCopy::run(const app::CopyPlan& plan, app::CopyControl& control) const {
    return Transfer(plan, control, trash_, reader_).run();
}
} // namespace qdc::local
