#pragma once

#include <qdc/app/Workspace.hpp>
#include <QKeySequence>
#include <QString>
#include <QList>

class QWidget;

namespace qdc::ui {
struct Shortcut {
    QString name;
    QString title;
    QList<QKeySequence> defaults;
};

QList<QKeySequence> keysFor(const Shortcut&, const app::Preferences&);
bool validShortcuts(const std::vector<Shortcut>&, const app::Preferences&);
void editPreferences(QWidget*, const app::Preferences&, bool recycleByDefault, const std::vector<Shortcut>&,
                     std::function<bool(const app::Preferences&, bool recycleByDefault)> apply);
} // namespace qdc::ui
