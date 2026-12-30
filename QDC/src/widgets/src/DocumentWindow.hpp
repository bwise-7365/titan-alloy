// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#pragma once

#include <qdc/app/FileTools.hpp>

class QWidget;

namespace qdc::ui {
// Shows the files read-only, as text or as hex. Does nothing without files.
void previewFiles(QWidget*, app::IFileTasks&, const std::vector<domain::Path>&);

// Opens the built-in editor. The callback is called after each successful save.
void editFile(QWidget*, app::IFileTasks&, const domain::Path&, bool create,
              std::function<void(const domain::Path&)> saved);

// False if one of them stays open, because the user cancelled or it is saving.
bool closeDocumentWindows(QWidget*);
} // namespace qdc::ui

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
