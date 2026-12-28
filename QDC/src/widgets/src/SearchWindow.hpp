#pragma once
#include <qdc/app/FileTools.hpp>

class QWidget;

namespace qdc::ui {
void searchFiles(QWidget*, app::IFileTasks&, const domain::Location&, bool hidden,
                 std::function<void(domain::Path)> open);
} // namespace qdc::ui
