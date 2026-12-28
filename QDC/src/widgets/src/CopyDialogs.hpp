#pragma once

#include <qdc/app/Copy.hpp>

class QWidget;
class QDialog;

namespace qdc::ui {
bool confirmCopy(QWidget*, app::CopyPlan&, bool within);
bool confirmArchive(QWidget*, app::CopyPlan&);
QDialog* askConflict(QWidget*, const app::Conflict&, std::function<void(app::Answer)>);
} // namespace qdc::ui
