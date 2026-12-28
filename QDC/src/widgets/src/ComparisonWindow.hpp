#pragma once

#include <qdc/app/FileTools.hpp>
#include <qdc/app/Workspace.hpp>

class QWidget;

namespace qdc::ui {
void showComparison(QWidget*, app::IFileTasks&, app::CompareDirectories,
                    std::function<void(app::Side, const domain::Path&, bool hidden)> jump);
}
