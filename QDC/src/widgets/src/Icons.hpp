// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#pragma once
#include <QIcon>

namespace qdc::ui {
enum class Glyph { Folder, File, Parent, Back, Forward, Up, Home, Refresh,
                   Eye, Check, SwapFocus, Edit, Close };

// Drawn by QDC, so that it looks the same on every system.
QIcon icon(Glyph glyph);
} // namespace qdc::ui

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
