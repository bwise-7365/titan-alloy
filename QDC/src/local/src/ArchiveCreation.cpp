// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#include "ArchiveCreation.hpp"
#include "ArchiveWriter.hpp"
#include "FileCopier.hpp"
#include "NativeFile.hpp"
#include <QCryptographicHash>
#include <stdexcept>

using qdc::local::native::File;
using std::optional;
using std::runtime_error;
using std::uintmax_t;
using std::vector;

namespace qdc::local::transfer {
using app::Answer;
using app::Choice;
using app::Collision;
using app::Result;
using domain::ArchiveFormat;
using domain::Kind;

namespace {
ArchiveFormat supportedFormat(const Path& name) {
    const auto format = domain::archiveFormat(name);

    if (!format) {
        throw runtime_error("Use .zip, .tar, .tgz or .tar.gz for the archive name");
    }

    return *format;
}

class ArchiveCreation {
public:
    explicit ArchiveCreation(TransferJob& job) : job_(job), tree_(job, {.limitForArchive = true}) {}

    void run(const Path& name) {
        // Reject a bad archive name before the scan, which may take a while.
        job_.current = job_.plan.source.path;
        job_.currentTarget = job_.plan.destination.path / name;
        native::validateName(name);
        supportedFormat(name);

        const auto roots = scanItems();

        if (const auto target = chooseTarget(name)) {
            write(roots, *target);
            job_.add(job_.plan.source.path, target->path, Result::Created);
        }
        else {
            job_.add(job_.plan.source.path, job_.currentTarget, Result::Skipped);
        }
    }

private:
    struct Target {
        Path path;
        ArchiveFormat format;
        optional<FileStamp> existing;
    };

    vector<Node> scanItems() {
        vector<Node> roots;
        std::set<Path> selected;

        for (const auto& item : job_.plan.items) {
            native::validateName(item.name);

            if (!item.expected || !selected.insert(item.name).second) {
                throw runtime_error("An entry is repeated or its identity cannot be verified");
            }

            if ((item.expected->kind == Kind::Directory) &&
                contains(*item.expected, job_.plan.destination.path)) {
                throw runtime_error("Choose a destination outside the folders being archived");
            }

            job_.checkSourceFolder();
            roots.push_back(tree_.scan(job_.plan.source.path / item.name, &*item.expected));
        }

        return roots;
    }

    // Ask until the name is free or may be replaced. Empty means skip, and
    // leaves the refused path in currentTarget.
    optional<Target> chooseTarget(Path name) {
        for (;;) {
            job_.check();
            const auto format = supportedFormat(name);
            const auto path = job_.plan.destination.path / name;
            job_.currentTarget = path;
            unchanged(job_.destinationRoot, native::directory(path.parent_path()));
            const auto existing = native::inspect(path);

            if (!existing) {
                return Target{path, format, {}};
            }

            const auto answer = askAbout(path, *existing);

            switch (answer.choice) {
            case Choice::Cancel: throw Stop{};
            case Choice::Skip: return {};
            case Choice::Overwrite: return Target{path, format, existing};
            case Choice::Rename:
                // The new name may be taken too, so go around again.
                native::validateName(answer.newName);
                name = answer.newName;
                break;
            }
        }
    }

    Answer askAbout(const Path& path, const FileStamp& existing) {
        const bool file = existing.kind == Kind::File;
        auto type = Collision::DifferentKind;

        if (file) {
            type = Collision::File;
        }

        // The old archive may itself be among the files being packed.
        const bool allowReplace = file && !tree_.identities().contains(key(existing));
        const auto answer = job_.control.decide({job_.plan.source.path, path, type, allowReplace});

        if ((answer.choice == Choice::Overwrite) && !allowReplace) {
            throw runtime_error("Cannot replace a source entry or a directory with the archive");
        }

        return answer;
    }

    void write(const vector<Node>& roots, const Target& target) {
        job_.progress.planning = false;

        for (unsigned retry = 0; retry <= app::copyRetryLimit; ++retry) {
            job_.progress.transferred = 0;
            job_.progress.verification.reset();
            job_.progress.retry = retry;
            job_.progress.current = target.path;
            job_.showProgress();

            if (attempt(roots, target)) {
                return;
            }
        }

        throw runtime_error("Archive SHA-256 verification failed after " +
                            std::to_string(app::copyRetryLimit + 1) + " attempts");
    }

    // False means that the staged archive did not match what was written.
    bool attempt(const vector<Node>& roots, const Target& target) {
        job_.check();
        checkTarget(target);
        native::StagedFile stage(target.path.parent_path());
        QCryptographicHash hash(QCryptographicHash::Sha256);
        const auto size = pack(roots, target.format, stage.file, hash);

        job_.progress.current = job_.current = target.path;
        job_.progress.verification = app::VerificationProgress{0, size};
        job_.showProgress();
        const auto staged = native::required(stage.path);

        if (!stage.identity.sameObject(staged) || (staged.size != size)) {
            throw runtime_error("The staging file changed during archive creation");
        }

        if (!verifyStaged(job_, stage.path, staged, hash.result())) {
            return false;
        }

        // Do not publish an archive of files that changed while it was being made.
        job_.checkSourceFolder();

        for (const auto& root : roots) {
            tree_.validate(root);
        }

        job_.check();
        unchanged(staged, native::required(stage.path));
        checkTarget(target);
        native::publish(stage.path, target.path, target.existing.has_value());
        return true;
    }

    void checkTarget(const Target& target) const {
        unchanged(job_.destinationRoot, native::directory(target.path.parent_path()));

        if (native::inspect(target.path) != target.existing) {
            throw runtime_error("The destination changed. Review it before retrying.");
        }
    }

    // Writes and closes the staged file. The result is its size.
    uintmax_t pack(const vector<Node>& roots, ArchiveFormat format, File& stage, QCryptographicHash& hash) {
        uintmax_t count = 0;
        ArchiveWriter writer(format, [&](std::span<const char> bytes) {
            job_.check();
            stage.write(bytes);
            hash.addData(QByteArrayView(bytes.data(), static_cast<qsizetype>(bytes.size())));
            count += bytes.size();
        });

        for (const auto& root : roots) {
            packNode(writer, root, root.source.filename());
        }

        writer.finish();
        stage.flush();
        stage.close();
        return count;
    }

    void packNode(ArchiveWriter& writer, const Node& node, const Path& relative) {
        job_.check();
        job_.progress.current = job_.current = node.source;
        job_.showProgress();
        native::directory(node.source.parent_path());
        unchanged(node.stamp, native::required(node.source));
        writer.header(relative, node.stamp);

        if (node.stamp.kind == Kind::Directory) {
            for (const auto& child : node.children) {
                packNode(writer, child, relative / child.source.filename());
            }
        }
        else {
            packBytes(writer, node);
        }
    }

    void packBytes(ArchiveWriter& writer, const Node& node) {
        File source(node.source, File::Mode::Read);
        unchanged(node.stamp, source.stamp());
        uintmax_t count = 0;

        for (;;) {
            job_.check();
            const auto size = source.read(job_.buffer);

            if (!size) {
                break;
            }

            if (size > node.stamp.size - count) {
                throw runtime_error("A source file grew during archive creation");
            }

            writer.write({job_.buffer.data(), size});
            count += size;
            job_.progress.transferred += size;
            job_.showProgress();
        }

        if (count != node.stamp.size) {
            throw runtime_error("A source file ended before its expected size");
        }

        unchanged(node.stamp, source.stamp());
    }

    TransferJob& job_;
    SourceTree tree_;
};
}

void createArchive(TransferJob& job, const Path& name) {
    if (job.plan.items.empty()) {
        throw runtime_error("Select local files or directories to archive");
    }

    ArchiveCreation(job).run(name);
}
} // namespace qdc::local::transfer

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
