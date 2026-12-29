#pragma once

#include <qdc/domain/Location.hpp>
#include <chrono>
#include <cstdint>
#include <string>
#include <vector>

namespace qdc::domain {
// Keys are scoped to a single directory. The unmodified name distinguishes hard links.
using EntryKey = Path;
struct Entry {
    EntryKey name;
    Kind kind = Kind::File;
    bool link = false;
    bool hidden = false;
    std::optional<std::uintmax_t> size;
    std::optional<std::chrono::sys_time<std::chrono::milliseconds>> modified;
    std::string attributes;
    std::optional<FileStamp> stamp;

    bool markable() const { return kind != Kind::Parent; }
    bool navigable() const { return (kind == Kind::Parent) || (kind == Kind::Directory); }
};

using Listing = std::vector<Entry>;
} // namespace qdc::domain
