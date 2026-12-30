#pragma once

#include <qxe/xml/Insert.hpp>

namespace qxe::xml {
struct Choice {
    std::string label;
    std::string text;
    // Where the cursor goes, from the start of the text.
    std::size_t caret = 0;
};

// Ways to finish the word before the cursor, sorted by label.
struct Completion {
    std::size_t from = 0;
    std::vector<Choice> choices;
};

// Element names after "<", attributes and their values inside a tag, and
// entities after "&". Empty if nothing fits, whatever part of the word is
// there already. Filtering by that part is up to the caller.
Completion complete(const std::vector<Vocabulary>& grammars, const std::set<std::string>& entities,
                    std::string_view text, std::size_t position);

// For a ">" or "/" just typed before the position. Adds the end tag that is
// missing, or steps over it if it is there.
std::optional<Edit> closeTag(std::string_view text, std::size_t position);
} // namespace qxe::xml
