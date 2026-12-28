#pragma once

#include <qdc/app/Workspace.hpp>
#include <QDir>

namespace qdc::runtime {
class SessionStore {
public:
    explicit SessionStore(QDir directory) : directory_(std::move(directory)) {}
    app::Session load() const;
    [[nodiscard]] bool save(const app::Session&) const;
    [[nodiscard]] bool savePreferences(const app::Session&) const;
private:
    QDir directory_;
};
} // namespace qdc::runtime
