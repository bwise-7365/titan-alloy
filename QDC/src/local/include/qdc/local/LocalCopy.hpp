// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#pragma once

#include <qdc/app/Copy.hpp>

namespace qdc::local {
class LocalDirectoryReader;

// Carries out every kind of file operation. Without a trash it cannot recycle.
// The reader is optional, and saves reading an open archive's index again.
class LocalCopy final : public app::ICopyEngine {
public:
    explicit LocalCopy(const app::ITrash* trash = nullptr, const LocalDirectoryReader* reader = nullptr)
        : trash_(trash), reader_(reader) {}
    app::CopyReport run(const app::CopyPlan&, app::CopyControl&) const override;

private:
    const app::ITrash* trash_;
    const LocalDirectoryReader* reader_;
};
} // namespace qdc::local

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
