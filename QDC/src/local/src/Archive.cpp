// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#include "Archive.hpp"
#include "NativeFile.hpp"
#include <archive.h>
#include <archive_entry.h>
#include <QByteArrayView>
#include <QFile>
#include <QTemporaryDir>
#include <QString>
#include <QStringList>
#include <array>
#include <cerrno>
#include <exception>
#include <set>
#include <stdexcept>

using std::make_unique;
using std::runtime_error;
using std::size_t;
using std::uintmax_t;
using std::unique_ptr;

using qdc::local::native::File;

namespace qdc::local {
using namespace domain;

namespace {
constexpr size_t archiveLayerLimit = 4;
constexpr uintmax_t nestedByteLimit = 1024ull * 1024 * 1024;

// Accepts only a relative path that stays below the archive's root and has a
// valid file name at every step.
Path memberPath(archive_entry* entry) {
    const char* raw = archive_entry_pathname_utf8(entry);

    if (!raw) {
        throw runtime_error("An archive member has an undecodable name");
    }

    const auto text = QByteArrayView(raw);

    if (text.empty() || (text.size() > static_cast<qsizetype>(archivePathByteLimit)) || (text.front() == '/') || text.contains('\\') ||
        text.contains(':') || !text.isValidUtf8()) {
        throw runtime_error("An archive member has an unsafe or unsupported path");
    }

    const auto name = QString::fromUtf8(text);
    Path path;
    unsigned depth = 0;

    for (const auto& part : name.split('/', Qt::SkipEmptyParts)) {
        if (part == ".") {
            continue;
        }
#ifdef _WIN32
        const auto component = Path(part.toStdWString());
#else
        const auto component = Path(part.toUtf8().toStdString());
#endif
        native::validateName(component);
        if (++depth > archivePathDepthLimit) {
            throw runtime_error("An archive member path is too deep");
        }
        path /= component;
    }

    return path;
}

// An archive may hold a/b/c without ever listing a or a/b.
void addParents(ArchiveIndex& index, const Path& path) {
    if (path.empty()) {
        return;
    }

    auto [found, inserted] = index.members.try_emplace(path);

    if (inserted) {
        found->second.entry.name = path.filename();
        found->second.entry.kind = Kind::Directory;
        found->second.entry.hidden = path.filename().native().front() == '.';
        addParents(index, path.parent_path());
    }
    else if (found->second.entry.kind != Kind::Directory) {
        throw runtime_error("An archive file is also used as a directory");
    }
}

uintmax_t expandedSize(archive_entry* header) {
    const auto size = archive_entry_size(header);

    if ((archive_entry_filetype(header) != AE_IFREG) || (size < 0)) {
        return 0;
    }

    return static_cast<uintmax_t>(size);
}

// Links, devices and encrypted members are left out of the listing. They do not
// make the rest of the archive unreadable.
bool canBrowse(archive_entry* header) {
    if (archive_entry_symlink(header) || archive_entry_hardlink(header) ||
        (archive_entry_is_encrypted(header) > 0)) {
        return false;
    }

    const auto type = archive_entry_filetype(header);
    return (type == AE_IFREG) || (type == AE_IFDIR);
}

std::optional<std::chrono::sys_time<std::chrono::milliseconds>> modifiedTime(archive_entry* header) {
    // From the start of year 1 to the end of year 9999.
    constexpr long long earliest = -62135596800LL;
    constexpr long long latest = 253402300799LL;
    const auto seconds = archive_entry_mtime(header);

    if (!archive_entry_mtime_is_set(header) || (seconds < earliest) || (seconds > latest)) {
        return {};
    }

    return std::chrono::sys_seconds(std::chrono::seconds(seconds));
}

void addMember(ArchiveIndex& index, const Path& path, archive_entry* header, size_t ordinal) {
    const bool directory = archive_entry_filetype(header) == AE_IFDIR;
    addParents(index, path.parent_path());
    auto [found, inserted] = index.members.try_emplace(path);
    auto& [entry, position] = found->second;

    // A directory may come after its contents, or more than once. Nothing else
    // may share a name.
    if (!inserted && (!directory || (entry.kind != Kind::Directory))) {
        throw runtime_error("The archive contains duplicate or conflicting member names");
    }

    entry.name = path.filename();
    entry.hidden = entry.name.native().front() == '.';
    position = ordinal;

    if (directory) {
        entry.kind = Kind::Directory;
    }
    else {
        if (!archive_entry_size_is_set(header) || (archive_entry_size(header) < 0)) {
            throw runtime_error("An archive member has an unknown size");
        }

        entry.kind = Kind::File;
        entry.size = expandedSize(header);
    }

    if (const auto modified = modifiedTime(header)) {
        entry.modified = modified;
    }
}

void rejectCaseClashes([[maybe_unused]] const ArchiveIndex& index) {
#ifdef _WIN32
    // Such members would overwrite each other when copied out.
    std::set<QString> folded;

    for (const auto& [path, unused] : index.members) {
        if (!folded.insert(QString::fromStdWString(path.native()).toCaseFolded()).second) {
            throw runtime_error("The archive contains names that differ only by case");
        }
    }
#endif
}
}

struct ArchiveStream::Impl {
    Location location;
    ArchiveCheckpoint checkpoint;
    unique_ptr<File> file;
    std::optional<QTemporaryDir> scratch;
    unique_ptr<native::StagedFile> stagedMember;
    unique_ptr<File> stagedInput;
    std::array<char, 64 * 1024> buffer;
    std::exception_ptr callbackError;
    struct Free {
        void operator()(archive* reader) const { archive_read_free(reader); }
    };
    unique_ptr<archive, Free> reader;
    size_t nextOrdinal = 0;

    Impl(const Location& where, ArchiveCheckpoint check)
        : location(where), checkpoint(std::move(check)) { reset(); }

    // An exception cannot pass through the library's C code. The callbacks keep
    // it, and it goes on from here.
    void checkStatus(int status) const {
        if (callbackError) {
            std::rethrow_exception(callbackError);
        }

        if (status != ARCHIVE_OK) {
            const auto* error = archive_error_string(reader.get());

            // The library does not explain every failure.
            if (!error) {
                error = "The archive could not be read";
            }

            throw runtime_error(error);
        }
    }

    void recheck() const {
        native::directory(location.path.parent_path());

        if (!location.archive || !location.archive->container || !file ||
            (file->stamp() != *location.archive->container) ||
            (native::required(location.path) != *location.archive->container)) {
            throw runtime_error("The archive changed. Return to its folder and reopen it.");
        }
    }

    // The file that the reader works on: the innermost archive.
    File& input() const {
        if (stagedInput) {
            return *stagedInput;
        }

        return *file;
    }

    void reset() {
        checkpoint();

        if (!location.archive || !location.archive->container) {
            throw runtime_error("The archive file identity is unavailable");
        }

        native::directory(location.path.parent_path());
        reader.reset();

        if (!file) {
            file = make_unique<File>(location.path, File::Mode::Read);
        }

        recheck();
        input().seek(0, SEEK_SET);
        nextOrdinal = 0;
        callbackError = {};
        reader.reset(archive_read_new());

        if (!reader) {
            throw runtime_error("Cannot allocate an archive reader");
        }

        checkStatus(archive_read_support_format_tar(reader.get()));
        checkStatus(archive_read_support_format_zip(reader.get()));
        checkStatus(archive_read_support_filter_gzip(reader.get()));
        checkStatus(archive_read_set_seek_callback(reader.get(), &seekCallback));
        checkStatus(archive_read_open2(reader.get(), this, nullptr, &readCallback, nullptr, nullptr));

        if (archive_filter_count(reader.get()) > 2) {
            throw runtime_error("Nested archive compression is unsupported");
        }
    }

    archive_entry* next() {
        checkpoint();
        archive_entry* entry{};
        const auto status = archive_read_next_header(reader.get(), &entry);

        if ((status == ARCHIVE_EOF) && !callbackError) {
            const auto format = archive_format(reader.get()) & ARCHIVE_FORMAT_BASE_MASK;
            if ((format != ARCHIVE_FORMAT_TAR) && (format != ARCHIVE_FORMAT_ZIP)) {
                throw runtime_error("Expected a ZIP, TAR or gzipped TAR archive");
            }
            return nullptr;
        }

        checkStatus(status);
        ++nextOrdinal;
        return entry;
    }

    // Goes one layer deeper, to an inner archive that was extracted to a file.
    void useMember(unique_ptr<native::StagedFile> member, uintmax_t size) {
        member->file.close();
        recheck();
        auto opened = make_unique<File>(member->path, File::Mode::Read);
        const auto stamp = opened->stamp();

        if (!member->identity.sameObject(stamp) || (stamp.size != size)) {
            throw runtime_error("The temporary inner archive changed");
        }

        // The reader uses the old file, so it has to go first.
        reader.reset();
        stagedInput.reset();
        stagedMember = std::move(member);
        stagedInput = std::move(opened);
        reset();
    }

    static la_ssize_t readCallback(archive* arc, void* data, const void** out) noexcept {
        auto& self = *static_cast<Impl*>(data);

        try {
            self.checkpoint();
            *out = self.buffer.data();
            return self.input().read(self.buffer);
        }
        catch (...) {
            self.callbackError = std::current_exception();
            archive_set_error(arc, EIO, "Archive input failed");
            return -1;
        }
    }

    static la_int64_t seekCallback(archive* arc, void* data, la_int64_t offset, int origin) noexcept {
        auto& self = *static_cast<Impl*>(data);

        try {
            self.checkpoint();
            return self.input().seek(offset, origin);
        }
        catch (...) {
            self.callbackError = std::current_exception();
            archive_set_error(arc, EIO, "Archive seek failed");
            return -1;
        }
    }
};

ArchiveStream::ArchiveStream(const Location& location, ArchiveCheckpoint check)
    : impl_(make_unique<Impl>(location, std::move(check))) {
    const auto& chain = location.archive->containers;

    if (chain.empty()) {
        return;
    }

    if (chain.size() >= archiveLayerLimit) {
        throw runtime_error("Browsing is limited to four archive layers");
    }

    auto& scratch = impl_->scratch.emplace();

    if (!scratch.isValid()) {
        throw runtime_error("Cannot create a temporary directory for the inner archive");
    }

    const auto tempPath = QFile(scratch.path()).filesystemFileName();
    uintmax_t stagedBytes = 0;
    std::array<char, 64 * 1024> buffer;

    for (const auto& nested : chain) {
        const auto enclosing = index();
        const auto entry = enclosing.members.find(nested);
        if ((entry == enclosing.members.end()) || (entry->second.entry.kind != Kind::File) ||
            !entry->second.ordinal || !entry->second.entry.size || !supportedArchive(nested.filename())) {
            throw runtime_error("The selected inner archive is unavailable");
        }
        const auto expected = *entry->second.entry.size;
        if (expected > nestedByteLimit - stagedBytes) {
            throw runtime_error("Inner archives exceed the 1 GiB temporary extraction limit");
        }
        stagedBytes += expected;

        auto member = make_unique<native::StagedFile>(tempPath);
        select(*entry->second.ordinal);
        uintmax_t count = 0;
        while (const auto size = read(buffer)) {
            if (size > expected - count) {
                throw runtime_error("An inner archive exceeded its declared size");
            }
            member->file.write({buffer.data(), size});
            count += size;
        }
        if (count != expected) {
            throw runtime_error("An inner archive ended before its expected size");
        }
        impl_->useMember(std::move(member), count);
    }
}
ArchiveStream::~ArchiveStream() = default;

ArchiveIndex ArchiveStream::index() {
    ArchiveIndex result;
    uintmax_t total = 0;

    while (auto* header = impl_->next()) {
        if (impl_->nextOrdinal > archiveMemberLimit) {
            throw runtime_error("The archive exceeds 100,000 entries");
        }

        // Names and sizes are checked even for members that are left out below.
        const auto path = memberPath(header);
        const auto size = expandedSize(header);

        if (size > archiveByteLimit - total) {
            throw runtime_error("The archive exceeds 128 GiB of expanded contents");
        }

        total += size;

        // The path is empty for the archive's own root, such as "./".
        if (path.empty() || !canBrowse(header)) {
            continue;
        }

        addMember(result, path, header, impl_->nextOrdinal - 1);

        // Implied parents count too, so a few deep paths can add many entries.
        if (result.members.size() > archiveMemberLimit) {
            throw runtime_error("The archive directory index is too large");
        }
    }

    rejectCaseClashes(result);

    for (const auto& [path, unused] : result.members) {
        result.children[path.parent_path()].push_back(path);
    }

    recheck();
    return result;
}

Listing ArchiveIndex::list(const Path& directory) const {
    if (!directory.empty()) {
        const auto member = members.find(directory);
        if ((member == members.end()) || (member->second.entry.kind != Kind::Directory)) {
            throw runtime_error("This archive folder does not exist");
        }
    }

    Listing result;

    if (const auto it = children.find(directory); it != children.end()) {
        result.reserve(it->second.size());
        for (const auto& child : it->second) {
            result.push_back(members.at(child).entry);
        }
    }

    return result;
}

void ArchiveStream::select(size_t ordinal) {
    if (ordinal < impl_->nextOrdinal) {
        impl_->reset();
    }

    while (impl_->nextOrdinal <= ordinal) {
        if (!impl_->next()) {
            throw runtime_error("The selected member disappeared from the archive");
        }
    }
}

size_t ArchiveStream::read(std::span<char> output) {
    impl_->checkpoint();
    const auto size = archive_read_data(impl_->reader.get(), output.data(), output.size());

    if ((size < 0) || impl_->callbackError) {
        impl_->checkStatus(static_cast<int>(size));
    }

    return static_cast<size_t>(size);
}

void ArchiveStream::recheck() const {
    impl_->recheck();
}
} // namespace qdc::local

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
