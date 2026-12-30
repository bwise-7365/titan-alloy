// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#pragma once

#include <qdc/app/Workspace.hpp>
#include <QStringList>

namespace qdc::ui {
// Where a copy goes and what each item will be called, in the plan's order.
struct CopyNames {
    domain::Location destination;
    std::vector<domain::Path> targets;
};

struct BadFolder {};
struct BadName { std::size_t item; };
using CheckedNames = std::variant<CopyNames, BadFolder, BadName>;

// Checks what the user typed. There must be one name for each item of the plan.
// Text that was not edited stands for the original name, because the display
// cannot show every file name exactly.
CheckedNames checkNames(const app::CopyPlan&, const QString& folder, const QStringList& names);

// The rest are empty if the text cannot be used.
std::optional<domain::Path> archivePath(const QString& text);
std::optional<domain::Path> replacementName(const QString& text, const domain::Path& current);
} // namespace qdc::ui

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
