#pragma once

#include <QByteArray>
#include <QSettings>
#include <QString>
#include <QStringList>

namespace qxe::gui {
enum class Theme { System, Light, Dark };

// What the settings dialog offers.
struct Preferences {
    Theme theme = Theme::System;
    // Empty for the system's fixed-width font.
    QString font;
    int fontSize = 10;
    // Spaces for each level, both while typing and in Format Document.
    int indent = 2;
    bool wrapLines = false;
    // Suggest names while typing.
    bool complete = true;
    // Add end tags while typing.
    bool closeTags = true;
    bool operator==(const Preferences&) const = default;
};

// Everything that QXE remembers from one run to the next, in one INI file.
class Settings {
public:
    // The usual place for this user.
    Settings();
    explicit Settings(const QString& file);

    [[nodiscard]] Preferences preferences() const;
    void setPreferences(const Preferences& preferences);

    // The latest first.
    [[nodiscard]] QStringList recentFiles() const;
    void addRecentFile(const QString& name);
    void forgetRecentFiles();

    [[nodiscard]] QByteArray geometry() const;
    [[nodiscard]] QByteArray layout() const;
    void setWindow(const QByteArray& geometry, const QByteArray& layout);

private:
    QSettings stored_;
};
} // namespace qxe::gui
