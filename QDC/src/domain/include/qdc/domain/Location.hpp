#pragma once

#include <qdc/domain/FileStamp.hpp>
#include <filesystem>
#include <optional>
#include <vector>

namespace qdc::domain {
using Path = std::filesystem::path;

struct ArchivePosition {
    Path directory;
    std::optional<FileStamp> container;
    // Each path names the next archive file within its immediate enclosing archive.
    std::vector<Path> containers{};
    bool operator==(const ArchivePosition&) const = default;
};

// path is a native directory for a local location and a native file for an archive.

struct Location {
    Path path;
    std::optional<ArchivePosition> archive{};
    bool local() const { return !archive; }
    [[nodiscard]] Location child(const Path& name) const;
    [[nodiscard]] Path leaf() const;
    bool operator==(const Location&) const = default;
    [[nodiscard]] std::optional<Location> parent() const;
    [[nodiscard]] std::optional<Path> childToward(const Location& descendant) const;
};

Location localPath(Path path);
enum class ArchiveFormat { Zip, Tar, GzipTar };
std::optional<ArchiveFormat> archiveFormat(const Path& name);
inline bool supportedArchive(const Path& name) { return archiveFormat(name).has_value(); }
} // namespace qdc::domain
