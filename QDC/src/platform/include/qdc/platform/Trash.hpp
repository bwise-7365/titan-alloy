#pragma once

#include <qdc/app/Copy.hpp>

namespace qdc::platform {
class Trash final : public app::ITrash {
public:
    void recycle(const domain::Path&) const override;
};
} // namespace qdc::platform
