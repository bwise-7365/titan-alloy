#pragma once

#include <optional>
#include <string>
#include <string_view>

// Conversions that the operating system provides: Windows code pages, or iconv.
namespace qxe::xml::system {
bool supports(const std::string& name);
// Empty if any part cannot be converted.
std::optional<std::string> toUtf8(std::string_view bytes, const std::string& name);
std::optional<std::string> fromUtf8(std::string_view text, const std::string& name);
} // namespace qxe::xml::system
