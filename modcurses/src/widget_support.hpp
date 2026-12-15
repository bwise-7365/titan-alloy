#pragma once
//
// widget_support.hpp - helpers that several widget sources share. It lives in
// src/, so it is not part of the public API.

#include <cstdint>
#include <string_view>

#include "modcurses/render.hpp"
#include "modcurses/utf8.hpp"

namespace modcurses {

// Column count, not codepoint count - the two diverge once M6 lands
// double-width glyphs, and every widget must be measuring columns.
inline int text_width(std::u32string_view s) {
    int w = 0;
    for (char32_t c : s) {
        w += col_width(c);
    }
    return w;
}

// Merges one style over a base style rather than replacing it, so an
// application's own colours survive being focused or selected.
inline Style merge(Style base, const Style& over) {
    base.traits = static_cast<std::uint8_t>(base.traits | over.traits);

    if (over.fg != Color::Default) {
        base.fg = over.fg;
    }

    if (over.bg != Color::Default) {
        base.bg = over.bg;
    }

    return base;
}

}  // namespace modcurses
