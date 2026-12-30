// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#pragma once

#include <qdc/domain/Entry.hpp>
#include <functional>
#include <map>
#include <memory>
#include <span>

namespace qdc::local {
// An archive may come from anywhere, so a hostile one must not exhaust the
// memory or the disk. QDC keeps to the same limits when it creates archives.
inline constexpr std::size_t archiveMemberLimit = 100000;
inline constexpr std::uintmax_t archiveByteLimit = 128ull * 1024 * 1024 * 1024;
inline constexpr unsigned archivePathDepthLimit = 128;
inline constexpr std::size_t archivePathByteLimit = 4096;

struct ArchiveMember {
    domain::Entry entry;
    std::optional<std::size_t> ordinal{}; // Empty for a folder that only a path implies.
};

// The contents of an archive as a tree of folders.
struct ArchiveIndex {
    std::map<domain::Path, ArchiveMember> members;
    std::map<domain::Path, std::vector<domain::Path>> children;

    domain::Listing list(const domain::Path& directory) const;
};

// Called often during slow work. It throws to stop the work.
using ArchiveCheckpoint = std::function<void()>;

// Owns the open, identity-checked file and libarchive reader. Positioning by
// ordinal lets copy-out process members sequentially even inside gzipped tar.
class ArchiveStream {
public:
    ArchiveStream(const domain::Location&, ArchiveCheckpoint);
    ~ArchiveStream();
    ArchiveIndex index();

    // Going back to an earlier member starts again from the beginning.
    void select(std::size_t ordinal);
    std::size_t read(std::span<char>); // Zero at the end of the member.
    void recheck() const; // Throws if the archive file changed since it was opened.

private:
    struct Impl;
    std::unique_ptr<Impl> impl_;
};
} // namespace qdc::local

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
