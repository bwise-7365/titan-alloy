// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#include "FileCopier.hpp"
#include "NativeFile.hpp"
#include <QCryptographicHash>
#include <stdexcept>

using qdc::local::native::File;
using std::optional;
using std::runtime_error;
using std::uintmax_t;

namespace qdc::local::transfer {
using app::copyRetryLimit;

namespace {
class LocalReader final : public SourceReader {
public:
    explicit LocalReader(const Node& node) : stamp_(node.stamp), file_(node.source, File::Mode::Read) {
        unchanged(stamp_, file_.stamp());
    }

    std::size_t read(std::span<char> buffer) override { return file_.read(buffer); }

    void finish() override {
        unchanged(stamp_, file_.stamp());
        file_.close();
    }

private:
    FileStamp stamp_;
    File file_;
};
}

void LocalSource::recheck(const Node& node) const {
    job_.checkSourceFolder();
    native::directory(node.source.parent_path());
    unchanged(node.stamp, native::required(node.source));
}

std::unique_ptr<SourceReader> LocalSource::open(const Node& node) {
    return std::make_unique<LocalReader>(node);
}

FileStamp FileCopier::copy(const Node& node, const Path& target, const FileStamp& parent,
                           const optional<FileStamp>& existing) {
    const auto before = job_.progress.transferred;

    for (unsigned retry = 0; retry <= copyRetryLimit; ++retry) {
        job_.check();
        job_.progress.retry = retry;
        job_.progress.verification.reset();
        job_.progress.transferred = before;
        job_.showProgress();

        if (const auto written = attempt(node, target, parent, existing)) {
            return *written;
        }
    }

    job_.progress.verification.reset();
    job_.progress.transferred = before;
    job_.showProgress();
    throw runtime_error("SHA-256 verification failed after " + std::to_string(copyRetryLimit + 1) + " attempts");
}

void FileCopier::checkPaths(const Node& node, const Path& target, const FileStamp& parent,
                            const optional<FileStamp>& existing) const {
    unchanged(parent, native::directory(target.parent_path()));
    source_.recheck(node);

    if (native::inspect(target) != existing) {
        throw runtime_error("Destination changed during transfer. Review it before retrying.");
    }
}

optional<FileStamp> FileCopier::attempt(const Node& node, const Path& target, const FileStamp& parent,
                                        const optional<FileStamp>& existing) {
    job_.check();
    checkPaths(node, target, parent, existing);
    QCryptographicHash hash(QCryptographicHash::Sha256);
    const auto reader = source_.open(node);
    native::StagedFile stage(target.parent_path());
    fill(node, *reader, stage.file, verify_ ? &hash : nullptr);

    // The transfer may have taken a while, so look at the paths again.
    job_.check();
    checkPaths(node, target, parent, existing);

    if (verify_) {
        // Publish verification progress before opening the staged file for read-back.
        job_.progress.verification = app::VerificationProgress{0, node.stamp.size};
        job_.showProgress();
    }

    const auto staged = native::required(stage.path);

    if (!stage.identity.sameObject(staged) || (staged.size != node.stamp.size)) {
        throw runtime_error("Staging file changed during transfer");
    }

    if (verify_ && !verifyStaged(job_, stage.path, staged, hash.result())) {
        return {};
    }

    // Nothing may have changed during the read-back either.
    job_.check();
    unchanged(staged, native::required(stage.path));
    checkPaths(node, target, parent, existing);
    native::publish(stage.path, target, existing.has_value());
    return staged;
}

// Write exactly the number of bytes that the scan found, then close both files.
void FileCopier::fill(const Node& node, SourceReader& reader, File& stage, QCryptographicHash* hash) {
    uintmax_t count = 0;

    for (;;) {
        job_.check();
        const auto size = reader.read(job_.buffer);

        if (!size) {
            break;
        }

        if (size > node.stamp.size - count) {
            throw runtime_error("Source grew during the copy");
        }

        if (hash) {
            hash->addData(QByteArrayView(job_.buffer.data(), static_cast<qsizetype>(size)));
        }

        stage.write({job_.buffer.data(), size});
        count += size;
        job_.progress.transferred += size;
        job_.showProgress();
    }

    if (count != node.stamp.size) {
        throw runtime_error("Source ended before its expected size");
    }

    reader.finish();
    stage.flush();
    stage.close();
}

bool verifyStaged(TransferJob& job, const Path& path, const FileStamp& staged, const QByteArray& expected) {
    job.check();
    File input(path, File::Mode::Read);
    unchanged(staged, input.stamp());
    QCryptographicHash hash(QCryptographicHash::Sha256);
    auto& status = *job.progress.verification;

    for (;;) {
        job.check();
        const auto size = input.read(job.buffer);

        if (!size) {
            break;
        }

        if (size > status.total - status.checked) {
            throw runtime_error("Staging file grew during verification");
        }

        hash.addData(QByteArrayView(job.buffer.data(), static_cast<qsizetype>(size)));
        status.checked += size;
        job.showProgress();
    }

    unchanged(staged, input.stamp());
    input.close();
    return (status.checked == status.total) && (hash.result() == expected);
}
} // namespace qdc::local::transfer

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
