#include <qxe/gui/Settings.hpp>
#include <QFileInfo>
#include <algorithm>

namespace qxe::gui {
namespace {
constexpr qsizetype mostRecent = 10;

const QString themeKey = QStringLiteral("editor/theme");
const QString fontKey = QStringLiteral("editor/font");
const QString sizeKey = QStringLiteral("editor/fontSize");
const QString indentKey = QStringLiteral("editor/indent");
const QString wrapKey = QStringLiteral("editor/wrapLines");
const QString completeKey = QStringLiteral("editor/complete");
const QString closeKey = QStringLiteral("editor/closeTags");
const QString tagsKey = QStringLiteral("view/tags");
const QString lockKey = QStringLiteral("view/lockTags");
const QString recentKey = QStringLiteral("files/recent");
const QString rulesKey = QStringLiteral("review/rules");
const QString dictionaryKey = QStringLiteral("review/dictionary");
const QString wordsKey = QStringLiteral("review/words");
const QString geometryKey = QStringLiteral("window/geometry");
const QString layoutKey = QStringLiteral("window/layout");
const QStringList tagViews{QStringLiteral("all"), QStringLiteral("noAttributes"), QStringLiteral("none")};
const QStringList themes{QStringLiteral("system"), QStringLiteral("light"), QStringLiteral("dark")};
}

Settings::Settings() : stored_(QSettings::IniFormat, QSettings::UserScope, QStringLiteral("QXE"), QStringLiteral("QXE")) {}

Settings::Settings(const QString& file) : stored_(file, QSettings::IniFormat) {}

Preferences Settings::preferences() const {
    // Someone may have edited the file, so take nothing on trust.
    const Preferences standard;
    auto number = [this](const QString& key, int fallback, int least, int most) {
        bool good = false;
        const int value = stored_.value(key, fallback).toInt(&good);
        return good ? std::clamp(value, least, most) : fallback;
    };

    Preferences result;
    result.theme = Theme(std::max<qsizetype>(themes.indexOf(stored_.value(themeKey).toString()), 0));
    result.font = stored_.value(fontKey).toString();
    result.fontSize = number(sizeKey, standard.fontSize, 6, 48);
    result.indent = number(indentKey, standard.indent, 0, 8);
    result.wrapLines = stored_.value(wrapKey, standard.wrapLines).toBool();
    result.complete = stored_.value(completeKey, standard.complete).toBool();
    result.closeTags = stored_.value(closeKey, standard.closeTags).toBool();
    return result;
}

void Settings::setPreferences(const Preferences& preferences) {
    stored_.setValue(themeKey, themes.at(qsizetype(preferences.theme)));
    stored_.setValue(fontKey, preferences.font);
    stored_.setValue(sizeKey, preferences.fontSize);
    stored_.setValue(indentKey, preferences.indent);
    stored_.setValue(wrapKey, preferences.wrapLines);
    stored_.setValue(completeKey, preferences.complete);
    stored_.setValue(closeKey, preferences.closeTags);
}

TagView Settings::tagView() const {
    return TagView(std::max<qsizetype>(tagViews.indexOf(stored_.value(tagsKey).toString()), 0));
}

void Settings::setTagView(TagView view) {
    stored_.setValue(tagsKey, tagViews.at(qsizetype(view)));
}

bool Settings::tagsLocked() const {
    return stored_.value(lockKey, false).toBool();
}

void Settings::setTagsLocked(bool locked) {
    stored_.setValue(lockKey, locked);
}

QStringList Settings::recentFiles() const {
    return stored_.value(recentKey).toStringList();
}

void Settings::addRecentFile(const QString& name) {
    auto names = recentFiles();
    names.removeAll(name);
    names.prepend(name);
    stored_.setValue(recentKey, names.mid(0, mostRecent));
}

void Settings::forgetRecentFiles() {
    stored_.remove(recentKey);
}

QString Settings::rules() const {
    return stored_.value(rulesKey).toString();
}

void Settings::setRules(const QString& name) {
    stored_.setValue(rulesKey, name);
}

QString Settings::dictionary() const {
    return stored_.value(dictionaryKey).toString();
}

void Settings::setDictionary(const QString& name) {
    stored_.setValue(dictionaryKey, name);
}

QStringList Settings::words() const {
    return stored_.value(wordsKey).toStringList();
}

void Settings::addWord(const QString& word) {
    auto all = words();

    if (!all.contains(word)) {
        all << word;
        stored_.setValue(wordsKey, all);
    }
}

QString Settings::folder() const {
    return QFileInfo(stored_.fileName()).absolutePath();
}

QByteArray Settings::geometry() const {
    return stored_.value(geometryKey).toByteArray();
}

QByteArray Settings::layout() const {
    return stored_.value(layoutKey).toByteArray();
}

void Settings::setWindow(const QByteArray& geometry, const QByteArray& layout) {
    stored_.setValue(geometryKey, geometry);
    stored_.setValue(layoutKey, layout);
}
} // namespace qxe::gui
