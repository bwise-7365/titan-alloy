#pragma once

#include <qxe/base/Result.hpp>
#include <filesystem>
#include <optional>
#include <string>
#include <string_view>

namespace qxe::base {
using Path = std::filesystem::path;

// Text inside the program is UTF-8, whatever the system's code page is.
Path pathFromUtf8(std::string_view text);
std::string toUtf8(const Path& path);

Result<std::string> readFile(const Path& path);

// Replaces the file only once the new contents are completely written, so a
// failure leaves the old file as it was. Returns the problem, if any.
std::optional<Error> writeFile(const Path& path, std::string_view bytes);
} // namespace qxe::base
