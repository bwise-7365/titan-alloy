// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#pragma once

#include <qdc/domain/FileStamp.hpp>
#include <filesystem>
#include <optional>
#include <vector>

namespace qdc::domain {
using Path = std::filesystem::path;

// A place inside an archive file.
struct ArchivePosition {
    Path directory; // Within the innermost archive. Empty at its root.
    std::optional<FileStamp> container; // The archive file on disk, as it was when opened.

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

    // The way up. It leads out of an archive, and is empty at the root of a drive.
    [[nodiscard]] std::optional<Location> parent() const;

    // The name of the child that leads to the descendant. Empty if it is not below here.
    [[nodiscard]] std::optional<Path> childToward(const Location& descendant) const;
};

// Uses the system's separators and drops one at the end, so that equal places compare equal.
Location localPath(Path path);

enum class ArchiveFormat { Zip, Tar, GzipTar };

// Goes by the extension alone. Empty if QDC cannot open such a file.
std::optional<ArchiveFormat> archiveFormat(const Path& name);
inline bool supportedArchive(const Path& name) { return archiveFormat(name).has_value(); }
} // namespace qdc::domain

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
