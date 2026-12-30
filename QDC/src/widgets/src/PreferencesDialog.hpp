// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#pragma once

#include <qdc/app/Workspace.hpp>
#include <QKeySequence>
#include <QString>
#include <QList>

class QWidget;

namespace qdc::ui {
// A command whose shortcut the user may change.
struct Shortcut {
    QString name; // Identifies the command in the settings file.
    QString title;
    QList<QKeySequence> defaults;
};

// The user's shortcut for the command, or else its default ones.
QList<QKeySequence> keysFor(const Shortcut&, const app::Preferences&);
bool validShortcuts(const std::vector<Shortcut>&, const app::Preferences&);

// Shows the Settings dialog. The apply callback puts one tab's changes into effect
// and saves them. If it returns false, the dialog says so and keeps the edits.
void editPreferences(QWidget*, const app::Preferences&, bool recycleByDefault, const std::vector<Shortcut>&,
                     std::function<bool(const app::Preferences&, bool recycleByDefault)> apply);
} // namespace qdc::ui

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
