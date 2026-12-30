#pragma once

#include <qxe/xml/Vocabulary.hpp>
#include <cstddef>
#include <optional>
#include <string>
#include <string_view>
#include <vector>

namespace qxe::xml {
// All positions are byte offsets into UTF-8 text.
struct Range {
    std::size_t from = 0;
    std::size_t to = 0;
    bool operator==(const Range&) const = default;
};

struct OpenElement {
    // As written, with any prefix.
    std::string tag;
    // The start tag.
    Range start;
    // Prefixes in scope inside it. The empty one is the default namespace.
    std::map<std::string, std::string> namespaces;
};

// Where a position is. Works for text that is not well-formed, as text that
// is being typed seldom is.
struct Context {
    // The elements around it, outermost first.
    std::vector<OpenElement> open;
    // Not in the middle of a tag, comment, reference or the like.
    bool insertable = false;
    // Outside the document element, and there is none yet.
    bool needsRoot = false;
};

Context contextAt(std::string_view text, std::size_t position);

struct Suggestion {
    // The element's name as it is to be typed here.
    std::string tag;
    std::string startTag;
    // Empty for an element that takes no content.
    std::string endTag;
};

// What may go inside the innermost element, or be the document element.
std::vector<Suggestion> suggestChildren(const std::vector<Vocabulary>& grammars, const Context& context);
// What may go after the innermost element.
std::vector<Suggestion> suggestSiblings(const std::vector<Vocabulary>& grammars, const Context& context);

// For a name that is not among the suggestions.
Suggestion plainElement(const std::string& tag);
bool isName(std::string_view text);

// Replaces a range, and then selects one in the new text.
struct Edit {
    Range replaced;
    std::string text;
    Range selection;
};

// Puts the element at the selection and around what is selected. Empty if
// that would cut a tag or an element in two.
std::optional<Edit> insertChild(std::string_view text, Range selection, const Suggestion& element);
// Puts it after the end of the element around the position, on a line of its
// own if that element has one. Empty if there is no such element, or no end.
std::optional<Edit> insertSibling(std::string_view text, std::size_t position, const Suggestion& element);
std::optional<Edit> insertEntity(std::string_view text, Range selection, const std::string& entity);
} // namespace qxe::xml
