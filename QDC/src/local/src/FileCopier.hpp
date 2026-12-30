// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#pragma once

#include "SourceTree.hpp"
#include <QByteArray>
#include <memory>
#include <span>

class QCryptographicHash;

namespace qdc::local::native {
class File;
}

namespace qdc::local::transfer {
struct SourceReader {
    virtual ~SourceReader() = default;
    virtual std::size_t read(std::span<char>) = 0; // Zero at the end.
    virtual void finish() = 0; // Checks that the source did not change, then closes it.
};

// Where the bytes come from: a folder on disk or an archive.
struct TransferSource {
    virtual ~TransferSource() = default;
    virtual Path shown(const Node&) const = 0; // The path to show the user.
    virtual void recheck(const Node&) const = 0;
    virtual std::unique_ptr<SourceReader> open(const Node&) = 0;
};

class LocalSource final : public TransferSource {
public:
    explicit LocalSource(const TransferJob& job) : job_(job) {}
    Path shown(const Node& node) const override { return node.source; }
    void recheck(const Node&) const override;
    std::unique_ptr<SourceReader> open(const Node&) override;

private:
    const TransferJob& job_;
};

// Copies one file through a staging file beside the target. The target is
// replaced only by the last step.
class FileCopier {
public:
    FileCopier(TransferJob& job, TransferSource& source, bool verify)
        : job_(job), source_(source), verify_(verify) {}

    // Tries again if the staged bytes do not match the source.
    FileStamp copy(const Node&, const Path& target, const FileStamp& parent,
                   const std::optional<FileStamp>& existing);
    void checkPaths(const Node&, const Path& target, const FileStamp& parent,
                    const std::optional<FileStamp>& existing) const;

private:
    // Empty means that the staged bytes did not match.
    std::optional<FileStamp> attempt(const Node&, const Path& target, const FileStamp& parent,
                                     const std::optional<FileStamp>& existing);
    void fill(const Node&, SourceReader&, native::File& stage, QCryptographicHash*);

    TransferJob& job_;
    TransferSource& source_;
    bool verify_;
};

// Reads a staged file back and compares its SHA-256. progress.verification must be set.
bool verifyStaged(TransferJob&, const Path&, const FileStamp& staged, const QByteArray& expected);
} // namespace qdc::local::transfer

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
