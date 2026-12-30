// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#pragma once

#include <qdc/app/Workspace.hpp>
#include <QDir>
#include <QJsonObject>
#include <set>

namespace qdc::runtime {
enum class SettingsFault { Unreadable, TooLarge, Damaged, OtherVersion };

// A settings file that could not be used, and so was set aside.
struct SettingsProblem {
    QString file;
    QString kept; // Where the file is now. Empty if it could not be renamed.
    SettingsFault fault;
};

struct LoadedSession {
    app::Session session;
    std::vector<SettingsProblem> problems;
};

// Explains the problems to the user. Empty if there are none.
QString describe(const std::vector<SettingsProblem>&);

class SessionStore {
public:
    explicit SessionStore(QDir directory) : directory_(std::move(directory)) {}

    // A file that cannot be used is renamed, never overwritten. If the renaming
    // fails, this store refuses to save that file.
    [[nodiscard]] LoadedSession load();
    [[nodiscard]] bool save(const app::Session&) const;
    [[nodiscard]] bool savePreferences(const app::Session&) const;
private:
    QJsonObject readOrSetAside(const QString& name, std::vector<SettingsProblem>& problems);
    [[nodiscard]] bool write(const QString& name, QJsonObject) const;

    QDir directory_;
    std::set<QString> protected_; // Names of bad files that are still in place.
};
} // namespace qdc::runtime

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
