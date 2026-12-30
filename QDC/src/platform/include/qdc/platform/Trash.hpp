// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#pragma once

#include <qdc/app/Copy.hpp>

namespace qdc::platform {
// Moves items to the Windows Recycle Bin or the desktop's Trash. It refuses where
// the system would delete the item for good instead.
class Trash final : public app::ITrash {
public:
    void recycle(const domain::Path&) const override;
};
} // namespace qdc::platform

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
