#pragma once

#include <qxe/xml/Insert.hpp>
#include <optional>
#include <string>
#include <string_view>

// Edits that leave the markup alone: every tag, comment, processing
// instruction, declaration and CDATA section. The text need not be well-formed.
namespace qxe::xml {
// Whether both have the same markup in the same order.
bool sameMarkup(std::string_view a, std::string_view b);

// Puts new text, already escaped, in place of the text in the range. Markup in
// the range stays, after the new text, and so do line breaks that are only
// layout between tags. A reference such as "&amp;" goes as a whole. Nothing if
// the place is inside markup or a reference.
std::optional<Edit> replaceText(std::string_view text, Range range, std::string_view replacement);

// Deletes the character or reference before or after a place, on the other side
// of markup if need be. Nothing if there is none, or if the place is inside
// markup.
std::optional<Edit> deleteBefore(std::string_view text, std::size_t position);
std::optional<Edit> deleteAfter(std::string_view text, std::size_t position);

// With hidden tags, several places look the same. This is the one that the user
// must mean: beside the words, or inside an element that is empty.
std::size_t textPlace(std::string_view text, std::size_t position);

// What is left of a part without its markup.
std::string withoutMarkup(std::string_view text, Range range);

// Like escapeText, but references stay.
std::string escapeAroundReferences(std::string_view text);
} // namespace qxe::xml
