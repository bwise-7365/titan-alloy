#pragma once

#include <qdc/app/Ports.hpp>
#include <memory>
#include <mutex>

namespace qdc::local {
struct ArchiveIndex;

class LocalDirectoryReader final : public app::IDirectoryReader {
public:
    app::ListResult list(const domain::Location&, std::stop_token) const override;
    std::shared_ptr<const ArchiveIndex> archiveIndex(const domain::Location&, const std::function<void()>&) const;

private:
    app::ListResult listArchive(const domain::Location&, std::stop_token) const;
    mutable std::mutex cacheMutex_;
    mutable domain::Location cachedArchive_;
    mutable std::shared_ptr<const ArchiveIndex> cachedIndex_;
};
} // namespace qdc::local
