// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#pragma once

#include <qdc/app/Workspace.hpp>
#include <QPalette>

namespace qdc::ui {
// Moves the first color towards the second by a percentage.
QColor blend(const QColor& from, const QColor& towards, int percent);

// The WCAG contrast ratio, from 1 for equal colors to 21 for black on white.
double contrast(const QColor&, const QColor&);

// The colors of a file table, based on the system's palette and the user's
// choices. If the user chose a color, the text is made readable on every row.
QPalette paneColors(QPalette system, const app::FilePanelPreferences&,
                    std::optional<std::uint32_t> textColor, bool active);
} // namespace qdc::ui

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
