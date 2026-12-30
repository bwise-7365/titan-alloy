#pragma once

#include <qxe/base/Diagnostic.hpp>
#include <qxe/xml/Source.hpp>
#include <map>
#include <optional>
#include <string>

namespace qxe::xml {
struct Transformed {
    // In the encoding that xsl:output asks for. Absent if the transform failed.
    std::optional<std::string> output;
    // Its name, or empty if the stylesheet leaves it to the default, UTF-8.
    std::string encoding;
    // Errors, or xsl:message text from a transform that worked.
    base::Diagnostics diagnostics;
};

using Parameters = std::map<std::string, std::string>;

// XSLT 1.0 with EXSLT. Parameters are passed as strings. Stylesheets cannot
// write files.
Transformed transform(const Source& source, const base::Path& stylesheet, const Parameters& parameters = {},
                      const Access& access = {});
} // namespace qxe::xml
