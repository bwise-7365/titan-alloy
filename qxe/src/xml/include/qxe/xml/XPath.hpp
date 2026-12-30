#pragma once

#include <qxe/base/Diagnostic.hpp>
#include <qxe/xml/Source.hpp>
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
};

using Namespaces = std::map<std::string, std::string>;

// Prefixes declared on the root element work as they are. A default namespace
// has no prefix, so give it one through "namespaces".
base::Result<XPathResult> evaluateXPath(const Source& source, const std::string& expression,
                                        const Namespaces& namespaces = {}, const Access& access = {});
} // namespace qxe::xml
