#pragma once
//
// PRIVATE HEADER. The size of the Windows console window, kept apart from
// curses_terminal.cpp because <windows.h> and PDCurses define clashing macros.

#if defined(_WIN32)

#include <optional>

#include "modcurses/core.hpp"

namespace modcurses {

// Returns nullopt when standard output is not a console, for example a pipe.
[[nodiscard]] std::optional<Size> console_window_size();

}  // namespace modcurses

#endif
