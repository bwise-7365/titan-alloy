#pragma once

#include <qxe/base/File.hpp>
#include <optional>
#include <string>
#include <string_view>

namespace qxe::xml {
// file:///D:/some%20dir/a.xml
std::string fileUri(const base::Path& path);

// Empty for anything that is not a local file, such as http://...
std::optional<base::Path> pathFromUri(std::string_view uri);
} // namespace qxe::xml
