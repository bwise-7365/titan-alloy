#include <qdc/runtime/SessionStore.hpp>
#include <QFile>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QSaveFile>
#include <algorithm>

namespace qdc::runtime {
namespace {
constexpr int version = 1;
constexpr int maxBytes = 4 * 1024 * 1024;

QJsonObject read(const QString& path) {
    QFile file(path);

    if (!file.open(QIODevice::ReadOnly) || (file.size() > maxBytes)) {
        return {};
    }

    auto object = QJsonDocument::fromJson(file.read(maxBytes)).object();
    return object["version"].toInt() == version ? object : QJsonObject{};
}

bool write(const QString& path, QJsonObject object) {
    object["version"] = version;
    const auto data = QJsonDocument(object).toJson(QJsonDocument::Indented);
    QSaveFile file(path);
    return (data.size() <= maxBytes) && file.open(QIODevice::WriteOnly)
        && (file.write(data) == data.size()) && file.commit();
}

std::optional<domain::Location> location(const QJsonValue& value) {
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

QString path(const domain::Location& value) {
    return QDir(value.path).path();
}

app::FilePanelPreferences readFilePanels(const QJsonObject& value) {
    using app::InactiveBackground;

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
            value["verticalLines"].toBool(), value["alternatingRows"].toBool(), background};
}

app::FileListFont readFileListFont(const QJsonObject& value) {
    using app::FileListFontStyle;
    app::FileListFont font;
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

    return font;
}

QJsonObject filePanelsJson(const app::FilePanelPreferences& panels) {
    using app::InactiveBackground;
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
            {"inactiveBackground", background}};
}

QJsonObject fileListFontJson(const app::FileListFont& font) {
    QString style = "normal";

    if (font.style == app::FileListFontStyle::Bold) {
        style = "bold";
    }
    else if (font.style == app::FileListFontStyle::Italic) {
        style = "italic";
    }

    return {{"family", QString::fromStdString(font.family)},
            {"pointSize", font.pointSize ? QJsonValue(*font.pointSize) : QJsonValue(QJsonValue::Null)},
            {"style", style}};
}

constexpr auto sides = std::array{"left", "right"};
}

app::Session SessionStore::load() const {
    app::Session session;
    const auto preferences = read(directory_.filePath("preferences.json"));
    auto& options = session.preferences;
    options.filePanels = readFilePanels(preferences["filePanels"].toObject());
    options.fileListFont = readFileListFont(preferences["fileListFont"].toObject());
    const auto saved = read(directory_.filePath("session.json"));
    session.active = saved["active"].toString() == "right" ? app::Side::Right : app::Side::Left;
    session.stacked = saved["stacked"].toBool();
    const auto split = saved["split"].toDouble(0.5);
    if ((split > 0) && (split < 1)) {
        session.split = split;
    }
    const auto geometry = saved["geometry"].toString().toLatin1();
    if (geometry.size() <= 4096) {
        session.geometry = QByteArray::fromBase64(geometry, QByteArray::AbortOnBase64DecodingErrors).toStdString();
    }

    for (std::size_t i = 0; i < sides.size(); ++i) {
        auto& pane = session.panes[i];
        const auto source = saved[sides[i]].toObject();
        const auto tabs = source["tabs"].toArray();
        const int selected = source["selected"].toInt();
        for (int j = 0; j < tabs.size(); ++j) {
            const auto tab = tabs[j].toObject();
            if (auto target = location(tab["path"])) {
                if (j == selected) {
                    pane.selected = pane.tabs.size();
                }
                const int column = tab["column"].toInt();
                pane.tabs.push_back({*target, {(column >= 0) && (column < 5) ? column : 0,
                                               tab["descending"].toBool(),
                                               tab["hidden"].toBool(options.filePanels.showHiddenByDefault)}});
            }
        }
        const auto widths = source["widths"].toArray();
        for (int j = 0; j < static_cast<int>(pane.widths.size()); ++j) {
            const int width = widths.at(j).toInt();
            if ((width >= 16) && (width <= 4096)) {
                pane.widths[j] = width;
            }
        }
    }
    session.recycleByDefault = preferences["recycleByDefault"].toBool(true);
    if (const auto configured = location(preferences["externalEditor"])) {
        options.externalEditor = configured->path;
    }
    options.preferExternalEditor = preferences["preferExternalEditor"].toBool();
    options.rememberCommands = preferences["rememberCommands"].toBool();
    if (options.rememberCommands) {
        for (const auto& item : preferences["commandHistory"].toArray()) {
            auto command = item.toString();
            if (!command.isEmpty() && (command.size() <= 8192) && (options.commandHistory.size() < 50)) {
                options.commandHistory.push_back(command.toStdString());
            }
        }
    }
    const auto shortcuts = preferences["shortcuts"].toObject();
    for (auto it = shortcuts.begin(); (it != shortcuts.end()) && (options.shortcuts.size() < 128); ++it) {
        if ((it.key().size() <= 128) && it->isString() && (it->toString().size() <= 128)) {
            options.shortcuts.emplace(it.key().toStdString(), it->toString().toStdString());
        }
    }
    for (const auto& value : preferences["hotlist"].toArray()) {
        if (auto target = location(value)) {
            session.hotlist.push_back(*target);
        }
    }
    return session;
}

bool SessionStore::save(const app::Session& session) const {
    if (!directory_.mkpath(".")) {
        return false;
    }

    QJsonObject saved;
    saved["active"] = session.active == app::Side::Right ? "right" : "left";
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

    return write(directory_.filePath("session.json"), saved) && savePreferences(session);
}

bool SessionStore::savePreferences(const app::Session& session) const {
    if (!directory_.mkpath(".")) {
        return false;
    }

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

    return write(directory_.filePath("preferences.json"), preferences);
}
} // namespace qdc::runtime
