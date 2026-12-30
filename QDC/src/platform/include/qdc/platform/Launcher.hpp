// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#pragma once

#include <qdc/app/FileTools.hpp>

namespace qdc::platform {
// Starts programs through the desktop, and commands in a new terminal window.
class Launcher final : public app::ILauncher {
public:
    bool open(const domain::Path&) const override;
    bool editor(const domain::Path& program, const domain::Path& file) const override;
    bool terminal(const domain::Location&) const override;
    bool command(const domain::Location&, const std::string& text) const override;
};
} // namespace qdc::platform

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
