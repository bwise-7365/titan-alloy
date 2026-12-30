#pragma once

#include <QByteArray>
#include <QSettings>
#include <QString>
#include <QStringList>

namespace qxe::gui {
enum class Theme { System, Light, Dark };

// How much of the markup is in view.
enum class TagView { Everything, NoAttributes, NoTags };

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

    [[nodiscard]] TagView tagView() const;
    void setTagView(TagView view);
    [[nodiscard]] bool tagsLocked() const;
    void setTagsLocked(bool locked);

    // The latest first.
    [[nodiscard]] QStringList recentFiles() const;
    void addRecentFile(const QString& name);
    void forgetRecentFiles();

    // The rule file and the name of the dictionary that were used last.
    [[nodiscard]] QString rules() const;
    void setRules(const QString& name);
    [[nodiscard]] QString dictionary() const;
    void setDictionary(const QString& name);
    // Words that the user has added to the dictionary.
    [[nodiscard]] QStringList words() const;
    void addWord(const QString& word);

    // Where the file is.
    [[nodiscard]] QString folder() const;

    [[nodiscard]] QByteArray geometry() const;
    [[nodiscard]] QByteArray layout() const;
    void setWindow(const QByteArray& geometry, const QByteArray& layout);

private:
    QSettings stored_;
};
} // namespace qxe::gui
