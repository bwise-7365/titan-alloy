#pragma once

#include <qxe/base/File.hpp>
#include <memory>
#include <string>

namespace qxe::xml {
// An OASIS XML catalog: maps public and system identifiers to local files.
class Catalog {
public:
    static base::Result<Catalog> load(const base::Path& path);
    Catalog(Catalog&&) noexcept;
    Catalog& operator=(Catalog&&) noexcept;
    ~Catalog();

    // The mapped URI, or an empty string.
    [[nodiscard]] std::string resolve(const std::string& publicId, const std::string& systemId) const;

private:
    struct Data;
    explicit Catalog(std::unique_ptr<Data> data);
    std::unique_ptr<Data> data_;
};
} // namespace qxe::xml
