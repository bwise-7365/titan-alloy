#include "console_size.hpp"

#if defined(_WIN32)

#define WIN32_LEAN_AND_MEAN
#define NOMINMAX
#include <windows.h>

namespace modcurses {

std::optional<Size> console_window_size() {
    CONSOLE_SCREEN_BUFFER_INFO info{};

    if (GetConsoleScreenBufferInfo(GetStdHandle(STD_OUTPUT_HANDLE), &info) == 0) {
        return std::nullopt;
    }

    const SMALL_RECT& window = info.srWindow;
    return Size{window.Right - window.Left + 1, window.Bottom - window.Top + 1};
}

}  // namespace modcurses

#endif
