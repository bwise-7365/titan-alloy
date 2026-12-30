#pragma once

#include <qxe/base/Diagnostic.hpp>
#include <string>
#include <string_view>

namespace qxe::cli {
// The text as a quoted JSON string.
std::string jsonString(std::string_view text);
std::string toJson(const base::Diagnostic& diagnostic);
} // namespace qxe::cli
