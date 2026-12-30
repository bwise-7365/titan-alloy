// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#pragma once

#include <cstdint>

namespace qdc::domain {
enum class Kind { Parent, Directory, File, Other };

// The native ID detects aliases and replacement. Size and write time also
// detect changes to an ordinary file between listing and transfer.
struct FileStamp {
    Kind kind;
    std::uint64_t volume;
    std::uint64_t index;
    std::uint64_t size;
    std::uint64_t written;
    bool sameObject(const FileStamp& other) const {
        return (volume == other.volume) && (index == other.index) && (kind == other.kind);
    }
    bool operator==(const FileStamp&) const = default;
};

} // namespace qdc::domain

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
