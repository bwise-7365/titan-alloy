#pragma once

#include <qdc/app/FileTools.hpp>

namespace qdc::platform {
class Launcher final : public app::ILauncher {
public:
    bool open(const domain::Path&) const override;
    bool editor(const domain::Path& program, const domain::Path& file) const override;
    bool terminal(const domain::Location&) const override;
    bool command(const domain::Location&, const std::string& text) const override;
};
} // namespace qdc::platform
