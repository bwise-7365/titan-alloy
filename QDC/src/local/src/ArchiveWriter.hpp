// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#pragma once

#include <qdc/domain/Location.hpp>
#include <functional>
#include <memory>
#include <span>

namespace qdc::local {
// Turns files into the bytes of an archive. Call header() for each item, then
// write() for its contents if it is a file, and finish() once at the end.
class ArchiveWriter {
public:
    using Output = std::function<void(std::span<const char>)>;
    ArchiveWriter(domain::ArchiveFormat, Output);
    ~ArchiveWriter();

    void header(const domain::Path& relative, const domain::FileStamp&);
    void write(std::span<const char>);
    void finish();

private:
    struct Impl;
    std::unique_ptr<Impl> impl_;
};
} // namespace qdc::local

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
