// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#pragma once
#include <qdc/app/FileTools.hpp>

class QWidget;

namespace qdc::ui {
// Opens a window that searches below a folder. The open callback gets the item
// that the user picks.
void searchFiles(QWidget*, app::IFileTasks&, const domain::Location&, bool hidden,
                 std::function<void(domain::Path)> open);
} // namespace qdc::ui

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
