// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#pragma once

#include <qdc/app/FileTools.hpp>
#include <qdc/app/Workspace.hpp>

class QWidget;

namespace qdc::ui {
// Opens a window that compares two folders. The jump callback takes the user to
// an item in one of the panes.
void showComparison(QWidget*, app::IFileTasks&, app::CompareDirectories,
                    std::function<void(app::Side, const domain::Path&, bool hidden)> jump);
} // namespace qdc::ui

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
