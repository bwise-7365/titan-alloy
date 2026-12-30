// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#include <qdc/runtime/SessionStore.hpp>
#include <QCoreApplication>
#include <QFile>
#include <QFileInfo>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QSaveFile>
#include <algorithm>
#include <charconv>
#include <variant>

using std::optional;
using std::string;
using std::uint32_t;
using std::vector;

namespace qdc::runtime {
using app::FileListFont;
using app::FileListFontStyle;
using app::InactiveBackground;
using app::Side;
using domain::Location;

namespace {
constexpr int version = 1;
constexpr int maxBytes = 4 * 1024 * 1024;

std::variant<QJsonObject, SettingsFault> read(const QString& path) {
    QFile file(path);

    // There is no file before the first save. That is not a fault.
    if (!file.exists()) {
        return QJsonObject{};
    }

    if (!file.open(QIODevice::ReadOnly)) {
        return SettingsFault::Unreadable;
    }

    if (file.size() > maxBytes) {
        return SettingsFault::TooLarge;
    }

    const auto data = file.readAll();

    if (file.error() != QFileDevice::NoError) {
        return SettingsFault::Unreadable;
    }

    const auto document = QJsonDocument::fromJson(data);

    if (!document.isObject()) {
        return SettingsFault::Damaged;
    }

    if (document["version"].toInt() != version) {
        return SettingsFault::OtherVersion;
    }

    return document.object();
}

// Rename a bad file, without replacing one that was set aside earlier. The
// result is the new path, or empty if the file could not be renamed.
QString setAside(const QString& path) {
    const QFileInfo info(path);
    const auto stem = info.dir().filePath(info.completeBaseName() + ".bad");
    auto kept = stem + ".json";

    for (int number = 2; QFileInfo::exists(kept); ++number) {
        kept = QStringLiteral("%1-%2.json").arg(stem).arg(number);
    }

    if (!QFile::rename(path, kept)) {
        return {};
    }

    return kept;
}

QString translated(const char* source) {
    return QCoreApplication::translate("SessionStore", source);
}

QString faultText(SettingsFault fault) {
    switch (fault) {
    case SettingsFault::Unreadable: return translated("The file could not be read.");
    case SettingsFault::TooLarge: return translated("The file is too large.");
    case SettingsFault::Damaged: return translated("The file is damaged.");
    case SettingsFault::OtherVersion: return translated("The file is not from this version of QDC.");
    }

    return {};
}

// Accepts only an absolute path to a place on disk. A path that starts with a
// colon would be one of Qt's built-in resources.
optional<Location> location(const QJsonValue& value) {
    const auto text = value.toString();

    if (text.isEmpty() || (text.size() > 32767) || text.contains(QChar::Null) ||
        !QDir::isAbsolutePath(text) || text.startsWith(':')) {
        return {};
    }
#ifdef _WIN32

    if (!text.startsWith("//") && ((text.size() < 3) || (text[1] != ':') || (text[2] != '/'))) {
        return {};
    }

    if (text.startsWith("//") && (text.count('/') < 3)) {
        return {};
    }
#endif

    return domain::localPath(QDir(QDir::cleanPath(text)).filesystemPath());
}

QString path(const Location& value) {
    return QDir(value.path).path();
}

// Colors are written as #rrggbb.
optional<uint32_t> readColor(const QJsonValue& value) {
    const auto hex = value.toString();
    if ((hex.size() != 7) || !hex.startsWith('#')) {
        return {};
    }

    const auto digits = hex.mid(1).toLatin1();
    uint32_t rgb = 0;
    const auto [end, error] = std::from_chars(digits.begin(), digits.end(), rgb, 16);
    if ((error != std::errc{}) || (end != digits.end())) {
        return {};
    }
    return rgb;
}

QJsonValue colorJson(optional<uint32_t> color) {
    if (!color) {
        return QJsonValue::Null;
    }
    return QStringLiteral("#%1").arg(*color, 6, 16, QLatin1Char('0'));
}

app::FilePanelPreferences readFilePanels(const QJsonObject& value) {
    // Legacy profiles saved "theme" for the previous default.
    auto background = InactiveBackground::PaleOrange;
    const auto name = value["inactiveBackground"].toString();

    if (name == "matchActive") {
        background = InactiveBackground::MatchActive;
    }
    else if (name == "muted") {
        background = InactiveBackground::Muted;
    }

    return {value["showHiddenByDefault"].toBool(), value["horizontalLines"].toBool(),
            value["verticalLines"].toBool(), value["alternatingRows"].toBool(), background,
            readColor(value["activeColor"]), readColor(value["inactiveColor"])};
}

FileListFont readFileListFont(const QJsonObject& value) {
    FileListFont font;
    const auto family = value["family"].toString().trimmed();

    if ((family.size() <= 256) && !family.contains(QChar::Null)) {
        font.family = family.toStdString();
    }

    const auto size = value["pointSize"].toInt();

    if ((size >= app::fileListFontMinPoints) && (size <= app::fileListFontMaxPoints)) {
        font.pointSize = size;
    }

    const auto style = value["style"].toString();

    if (style == "bold") {
        font.style = FileListFontStyle::Bold;
    }
    else if (style == "italic") {
        font.style = FileListFontStyle::Italic;
    }

    font.textColor = readColor(value["textColor"]);
    return font;
}

vector<string> readCommands(const QJsonArray& values) {
    vector<string> commands;

    for (const auto& value : values) {
        const auto command = value.toString();

        if (!command.isEmpty() && (command.size() <= 8192) && (commands.size() < 50)) {
            commands.push_back(command.toStdString());
        }
    }

    return commands;
}

std::map<string, string> readShortcuts(const QJsonObject& values) {
    std::map<string, string> shortcuts;

    for (auto it = values.begin(); (it != values.end()) && (shortcuts.size() < 128); ++it) {
        const auto keys = it->toString();

        // An empty string is kept, since it means no shortcut. Other types are not.
        if (it->isString() && (it.key().size() <= 128) && (keys.size() <= 128)) {
            shortcuts.emplace(it.key().toStdString(), keys.toStdString());
        }
    }

    return shortcuts;
}

app::Preferences readOptions(const QJsonObject& value) {
    app::Preferences options;
    options.filePanels = readFilePanels(value["filePanels"].toObject());
    options.fileListFont = readFileListFont(value["fileListFont"].toObject());
    options.preferExternalEditor = value["preferExternalEditor"].toBool();
    options.rememberCommands = value["rememberCommands"].toBool();
    options.shortcuts = readShortcuts(value["shortcuts"].toObject());

    if (const auto editor = location(value["externalEditor"])) {
        options.externalEditor = editor->path;
    }

    // Someone who turned this off should not see old commands come back.
    if (options.rememberCommands) {
        options.commandHistory = readCommands(value["commandHistory"].toArray());
    }

    return options;
}

vector<Location> readHotlist(const QJsonArray& values) {
    vector<Location> hotlist;

    for (const auto& value : values) {
        if (auto target = location(value)) {
            hotlist.push_back(std::move(*target));
        }
    }

    return hotlist;
}

double readSplit(const QJsonValue& value) {
    constexpr double even = 0.5;
    const auto split = value.toDouble(even);

    // At 0 or 1, one of the panes would have no room.
    if ((split > 0) && (split < 1)) {
        return split;
    }

    return even;
}

string readGeometry(const QJsonValue& value) {
    const auto text = value.toString().toLatin1();

    if (text.size() > 4096) {
        return {};
    }

    return QByteArray::fromBase64(text, QByteArray::AbortOnBase64DecodingErrors).toStdString();
}

app::ViewOptions readView(const QJsonObject& value, bool showHidden) {
    int column = value["column"].toInt();

    if ((column < 0) || (column >= 5)) {
        column = 0;
    }

    return {column, value["descending"].toBool(), value["hidden"].toBool(showHidden)};
}

app::SavedPane readPane(const QJsonObject& value, bool showHidden) {
    app::SavedPane pane;
    const auto tabs = value["tabs"].toArray();
    const int selected = value["selected"].toInt();

    for (int i = 0; i < tabs.size(); ++i) {
        const auto tab = tabs[i].toObject();
        const auto target = location(tab["path"]);

        if (!target) {
            continue;
        }

        // Tabs with a bad path are dropped, which moves the later ones down.
        if (i == selected) {
            pane.selected = pane.tabs.size();
        }

        pane.tabs.push_back({*target, readView(tab, showHidden)});
    }

    const auto widths = value["widths"].toArray();

    for (int i = 0; i < static_cast<int>(pane.widths.size()); ++i) {
        const int width = widths.at(i).toInt();

        if ((width >= 16) && (width <= 4096)) {
            pane.widths[i] = width;
        }
    }

    return pane;
}

QJsonObject filePanelsJson(const app::FilePanelPreferences& panels) {
    QString background = "paleOrange";

    if (panels.inactiveBackground == InactiveBackground::MatchActive) {
        background = "matchActive";
    }
    else if (panels.inactiveBackground == InactiveBackground::Muted) {
        background = "muted";
    }

    return {{"showHiddenByDefault", panels.showHiddenByDefault},
            {"horizontalLines", panels.horizontalLines}, {"verticalLines", panels.verticalLines},
            {"alternatingRows", panels.alternatingRows},
            {"inactiveBackground", background},
            {"activeColor", colorJson(panels.activeColor)},
            {"inactiveColor", colorJson(panels.inactiveColor)}};
}

QJsonObject fileListFontJson(const FileListFont& font) {
    QString style = "normal";

    if (font.style == FileListFontStyle::Bold) {
        style = "bold";
    }
    else if (font.style == FileListFontStyle::Italic) {
        style = "italic";
    }

    QJsonValue pointSize(QJsonValue::Null);

    if (font.pointSize) {
        pointSize = *font.pointSize;
    }

    return {{"family", QString::fromStdString(font.family)},
            {"pointSize", pointSize},
            {"style", style},
            {"textColor", colorJson(font.textColor)}};
}

constexpr auto sides = std::array{"left", "right"}; // In the order of app::Side.
}

QString describe(const vector<SettingsProblem>& problems) {
    QStringList parts;

    for (const auto& problem : problems) {
        auto part = QDir::toNativeSeparators(problem.file) + "\n" + faultText(problem.fault) + "\n";

        if (problem.kept.isEmpty()) {
            part += translated("It could not be renamed, so it was left as it is. "
                               "QDC will not save these settings until it is restarted.");
        }
        else {
            part += translated("Defaults are used instead. The file was kept as %1.")
                .arg(QDir::toNativeSeparators(problem.kept));
        }

        parts.append(part);
    }

    return parts.join("\n\n");
}

QJsonObject SessionStore::readOrSetAside(const QString& name, vector<SettingsProblem>& problems) {
    const auto path = directory_.filePath(name);
    const auto result = read(path);

    if (const auto* object = std::get_if<QJsonObject>(&result)) {
        return *object;
    }

    const auto kept = setAside(path);

    if (kept.isEmpty()) {
        protected_.insert(name);
    }

    problems.push_back({path, kept, std::get<SettingsFault>(result)});
    return {};
}

bool SessionStore::write(const QString& name, QJsonObject object) const {
    if (protected_.contains(name) || !directory_.mkpath(".")) {
        return false;
    }

    object["version"] = version;
    const auto data = QJsonDocument(object).toJson(QJsonDocument::Indented);

    // QSaveFile replaces the old file only at the end, and only if all went well.
    QSaveFile file(directory_.filePath(name));
    return (data.size() <= maxBytes) && file.open(QIODevice::WriteOnly)
        && (file.write(data) == data.size()) && file.commit();
}

// The files may be edited by hand. In a file that can be used, each bad value
// falls back to its default, so that one mistake does not lose the rest.
LoadedSession SessionStore::load() {
    LoadedSession loaded;
    auto& session = loaded.session;
    protected_.clear();

    const auto preferences = readOrSetAside("preferences.json", loaded.problems);
    session.preferences = readOptions(preferences);
    session.recycleByDefault = preferences["recycleByDefault"].toBool(true);
    session.hotlist = readHotlist(preferences["hotlist"].toArray());

    const auto saved = readOrSetAside("session.json", loaded.problems);
    session.active = Side::Left;

    if (saved["active"].toString() == "right") {
        session.active = Side::Right;
    }

    session.stacked = saved["stacked"].toBool();
    session.split = readSplit(saved["split"]);
    session.geometry = readGeometry(saved["geometry"]);

    // Tabs that did not save their own setting follow the preference.
    const bool showHidden = session.preferences.filePanels.showHiddenByDefault;

    for (std::size_t i = 0; i < sides.size(); ++i) {
        session.panes[i] = readPane(saved[sides[i]].toObject(), showHidden);
    }

    return loaded;
}

bool SessionStore::save(const app::Session& session) const {
    QJsonObject saved;
    saved["active"] = sides.at(static_cast<std::size_t>(session.active));
    saved["geometry"] = QString::fromLatin1(QByteArray::fromStdString(session.geometry).toBase64());
    saved["stacked"] = session.stacked;
    saved["split"] = session.split;

    for (std::size_t i = 0; i < sides.size(); ++i) {
        const auto& pane = session.panes[i];
        QJsonArray tabs, widths;
        for (const auto& tab : pane.tabs) {
            tabs.append(QJsonObject{{"path", path(tab.location)}, {"column", tab.view.sortColumn},
                                    {"descending", tab.view.descending}, {"hidden", tab.view.showHidden}});
        }
        for (int width : pane.widths) {
            widths.append(width);
        }
        saved[sides[i]] = QJsonObject{{"selected", int(pane.selected)}, {"tabs", tabs}, {"widths", widths}};
    }

    // Try both, so that a problem with one file does not lose the other.
    const bool sessionSaved = write("session.json", saved);
    const bool preferencesSaved = savePreferences(session);
    return sessionSaved && preferencesSaved;
}

bool SessionStore::savePreferences(const app::Session& session) const {
    QJsonArray hotlist;

    for (const auto& item : session.hotlist) {
        hotlist.append(path(item));
    }

    const auto& options = session.preferences;
    QJsonObject shortcuts;

    for (const auto& [command, key] : options.shortcuts) {
        shortcuts[QString::fromStdString(command)] = QString::fromStdString(key);
    }

    QJsonArray history;

    if (options.rememberCommands) {
        for (const auto& command : options.commandHistory) {
            history.append(QString::fromStdString(command));
        }
    }

    QJsonObject preferences{{"hotlist", hotlist}, {"recycleByDefault", session.recycleByDefault},
                            {"preferExternalEditor", options.preferExternalEditor},
                            {"rememberCommands", options.rememberCommands},
                            {"commandHistory", history}, {"shortcuts", shortcuts},
                            {"filePanels", filePanelsJson(options.filePanels)},
                            {"fileListFont", fileListFontJson(options.fileListFont)}};

    if (!options.externalEditor.empty()) {
        preferences["externalEditor"] = QDir(options.externalEditor).path();
    }

    return write("preferences.json", preferences);
}
} // namespace qdc::runtime

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
