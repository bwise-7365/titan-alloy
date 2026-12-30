#pragma once

#include <qxe/xml/Insert.hpp>

namespace qxe::xml {
// The rule for an element that is open in the text, if the grammar has one.
const ElementRule* ruleFor(const Vocabulary& grammar, const OpenElement& element);

// Whether the position is after "&" in a reference that is not finished.
bool inReference(std::string_view text, std::size_t from, std::size_t position);
} // namespace qxe::xml
