#pragma once

#include <qdc/domain/Location.hpp>
#include <functional>
#include <memory>
#include <span>

namespace qdc::local {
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
