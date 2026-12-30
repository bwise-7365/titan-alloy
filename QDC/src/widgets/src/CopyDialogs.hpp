// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#pragma once

#include <qdc/app/Copy.hpp>

class QWidget;
class QDialog;

namespace qdc::ui {
// These two ask for the details of a job and put them into the plan. False means
// that the user cancelled, and the plan is then of no use.
bool confirmCopy(QWidget*, app::CopyPlan&, bool within);
bool confirmArchive(QWidget*, app::CopyPlan&);

// Asks without waiting. The callback gets one answer, also if the dialog is closed.
QDialog* askConflict(QWidget*, const app::Conflict&, std::function<void(app::Answer)>);
} // namespace qdc::ui

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
