#pragma once

#include <qxe/base/Version.hpp>
#include <string>
#include <string_view>

namespace qxe::app {
// Shown by the GUI's About box and by qxe-cli --version.
std::string_view credit();
base::Components components();
std::string versionReport(std::string_view program);
} // namespace qxe::app
