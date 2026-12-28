#pragma once
#include <QIcon>

namespace qdc::ui {
enum class Glyph { Folder, File, Parent, Back, Forward, Up, Home, Refresh,
                   Eye, Check, SwapFocus, Edit, Close };
QIcon icon(Glyph glyph);
} // namespace qdc::ui
