#pragma once

#include <cstddef>
#include <string>
#include <string_view>
#include <vector>

namespace qxe::xml {
// An element in a list of all of them, in the order of the text.
struct Element {
    std::string tag;
    // What tells it from its siblings: an identifying attribute, or else the
    // beginning of its text.
    std::string hint;
    std::size_t from = 0;
    // After the end tag.
    std::size_t to = 0;
    // An index in the list, or -1.
    int parent = -1;
};

// Works for text that is not well-formed. An element without an end tag ends
// where the one around it does.
std::vector<Element> structure(std::string_view text);

// The innermost element there, or -1.
int elementAt(const std::vector<Element>& elements, std::size_t position);

// Which elements of an older list are in a newer one, judged by their
// surroundings: the new index for each old one, or -1.
std::vector<int> follow(const std::vector<Element>& before, const std::vector<Element>& after);
} // namespace qxe::xml
