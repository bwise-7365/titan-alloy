#pragma once

#include <qxe/base/Diagnostic.hpp>
#include <qxe/xml/Source.hpp>
#include <limits>
#include <map>
#include <string>
#include <vector>

namespace qxe::xml {
struct Match {
    // Markup for an element, otherwise the plain value.
    std::string text;
    // An XPath that leads to this node.
    std::string path;
    base::Position position;
};

struct XPathResult {
    // False for a number, string or boolean, which gives exactly one match
    // without a path or position.
    bool nodes = false;
    std::vector<Match> matches;
    // Can be more than the matches, if those were limited.
    std::size_t total = 0;
};

using Namespaces = std::map<std::string, std::string>;

// For showing results. Longer text is cut off, at a whole character.
struct XPathLimits {
    std::size_t matches = std::numeric_limits<std::size_t>::max();
    std::size_t text = std::numeric_limits<std::size_t>::max();
};

// What the document element declares, with the default namespace under "". The
// text need not be well-formed.
Namespaces rootNamespaces(std::string_view text);

// Prefixes declared on the root element work as they are. A default namespace
// has no prefix, so give it one through "namespaces".
base::Result<XPathResult> evaluateXPath(const Source& source, const std::string& expression,
                                        const Namespaces& namespaces = {}, const Access& access = {},
                                        const XPathLimits& limits = {});
} // namespace qxe::xml
