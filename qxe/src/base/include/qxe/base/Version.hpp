#pragma once

#include <string>
#include <string_view>
#include <vector>

namespace qxe::base {
// A third-party library and the version this program was built with.
struct Component {
    std::string name;
    std::string version;
    bool operator==(const Component&) const = default;
};

using Components = std::vector<Component>;

std::string_view version();
} // namespace qxe::base
