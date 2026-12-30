#pragma once

#include <qxe/base/Diagnostic.hpp>
#include <qxe/xml/Source.hpp>
#include <compare>
#include <map>
#include <set>
#include <string>
#include <vector>

namespace qxe::xml {
struct Name {
    std::string local;
    // The namespace URI, not its prefix.
    std::string space;
    auto operator<=>(const Name&) const = default;
};

struct ElementRule {
    // Every element that may appear inside, wherever its place in the order.
    std::set<Name> children;
    // As they are to be typed.
    std::set<std::string> requiredAttributes;
    // All of them, each with its values if the grammar lists those.
    std::map<std::string, std::set<std::string>> attributes;
    bool empty = false;
};

// Which elements and entities a grammar offers. If it declares one element
// name in several ways, the rule covers them all.
struct Vocabulary {
    // A DTD knows nothing of namespaces. Its names include any prefix.
    bool prefixed = false;
    std::map<Name, ElementRule> elements;
    // What the document element may be.
    std::set<Name> roots;
    std::set<std::string> entities;
};

// These give what they can, and nothing for a grammar that cannot be read.
// Validation is what reports the reasons.
Vocabulary vocabularyOfDtd(const base::Path& dtd, const Access& access = {});
Vocabulary vocabularyOfSchema(const base::Path& schema, const Access& access = {});
Vocabulary vocabularyOfRelaxNg(const base::Path& schema, const Access& access = {});

// What the document type declaration contains, and with Access::external also
// the DTD that it names.
Vocabulary vocabularyOfDeclaredDtd(const Source& source, const Access& access = {});
// The XML Schemas that the document element names. Implies Access::external.
Vocabulary vocabularyOfDeclaredSchema(const Source& source, const Access& access = {});

// The elements already in the text, and where they appear. The text need not
// be well-formed.
Vocabulary vocabularyOfText(std::string_view text);

// The text up to and including the start tag of the document element, closed
// so that it is a document by itself. Its grammar is that of the whole.
std::string outline(std::string_view text);
} // namespace qxe::xml
