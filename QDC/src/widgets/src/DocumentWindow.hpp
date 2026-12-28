#pragma once

#include <qdc/app/FileTools.hpp>

class QWidget;

namespace qdc::ui {
void previewFiles(QWidget*, app::IFileTasks&, const std::vector<domain::Path>&);
void editFile(QWidget*, app::IFileTasks&, const domain::Path&, bool create,
              std::function<void(const domain::Path&)> saved);
bool closeDocumentWindows(QWidget*);
} // namespace qdc::ui
