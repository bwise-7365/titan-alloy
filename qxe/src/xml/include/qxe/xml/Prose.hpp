#pragma once

#include <qxe/xml/Insert.hpp>
#include <string>
#include <string_view>
#include <vector>

namespace qxe::xml {
// Stands for markup between two pieces of prose.
inline constexpr std::string_view gapMark = "\xEF\xBF\xBC";
// Stands for a reference whose meaning only the DTD knows.
inline constexpr std::string_view unknownMark = "\xEF\xBF\xBD";

// What a reader would see of a document, for checks that know nothing of XML.
// Character references are resolved. Tags, comments, CDATA sections and white
// space that is only layout are left out.
struct Prose {
    std::string text;
    // Where a part of it is in the document.
    [[nodiscard]] Range source(Range part) const;

    struct Place {
        std::size_t at;
        std::size_t source;
    };
    // In order. Each holds up to the next one.
    std::vector<Place> places;
};

// If a language is given, such as "en", leaves out elements that are marked
// with another one by xml:lang. The text need not be well-formed.
Prose prose(std::string_view text, std::string_view language = {});

// Ready to be put between tags.
std::string escapeText(std::string_view text);
} // namespace qxe::xml
