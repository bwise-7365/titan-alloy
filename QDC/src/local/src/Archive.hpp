#pragma once

#include <qdc/domain/Entry.hpp>
#include <functional>
#include <map>
#include <memory>
#include <span>

namespace qdc::local {
inline constexpr std::size_t archiveMemberLimit = 100000;
inline constexpr std::uintmax_t archiveByteLimit = 128ull * 1024 * 1024 * 1024;
inline constexpr unsigned archivePathDepthLimit = 128;
inline constexpr std::size_t archivePathByteLimit = 4096;

struct ArchiveMember {
    domain::Entry entry;
    std::optional<std::size_t> ordinal{};
};

struct ArchiveIndex {
    std::map<domain::Path, ArchiveMember> members;
    std::map<domain::Path, std::vector<domain::Path>> children;

    domain::Listing list(const domain::Path& directory) const;
};

using ArchiveCheckpoint = std::function<void()>;

// Owns the open, identity-checked file and libarchive reader. Positioning by
// ordinal lets copy-out process members sequentially even inside gzipped tar.
class ArchiveStream {
public:
    ArchiveStream(const domain::Location&, ArchiveCheckpoint);
    ~ArchiveStream();
    ArchiveIndex index();
    void select(std::size_t ordinal);
    std::size_t read(std::span<char>);
    void recheck() const;

private:
    struct Impl;
    std::unique_ptr<Impl> impl_;
};
} // namespace qdc::local
