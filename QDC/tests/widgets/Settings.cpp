// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#include <qdc/local/LocalDirectoryReader.hpp>
#include <qdc/runtime/QtExecutor.hpp>
#include <qdc/runtime/SessionStore.hpp>
#include <qdc/ui/MainWindow.hpp>
#include <QAction>
#include <QApplication>
#include <QCheckBox>
#include <QColorDialog>
#include <QComboBox>
#include <QDialog>
#include <QFile>
#include <QFontComboBox>
#include <QFontDatabase>
#include <QFontInfo>
#include <QHeaderView>
#include <QImage>
#include <QJsonDocument>
#include <QJsonObject>
#include <QKeySequenceEdit>
#include <QLabel>
#include <QLineEdit>
#include <QPainter>
#include <QPushButton>
#include <QScopeGuard>
#include <QSpinBox>
#include <QStyleOptionViewItem>
#include <QTabWidget>
#include <QTableView>
#include <QTemporaryDir>
#include <QtTest>
#include <algorithm>
#include <cmath>

using std::abs;
using std::size_t;
using std::string;

using namespace qdc;
using namespace qdc::app;

namespace {
domain::Path path(const QString& name) { return QFile(name).filesystemFileName().make_preferred(); }

bool put(const QString& name, const QByteArray& bytes) {
    QFile file(name);
    return file.open(QIODevice::WriteOnly) && (file.write(bytes) == bytes.size());
}

QByteArray contents(const QString& name) {
    QFile file(name);
    return file.open(QIODevice::ReadOnly) ? file.readAll() : QByteArray{};
}

QImage drawCell(QTableView& table) {
    QImage image(110, 40, QImage::Format_RGB32);
    image.fill(table.palette().color(QPalette::Base));
    QPainter painter(&image);
    QStyleOptionViewItem option;
    option.rect = image.rect();
    option.state = QStyle::State_Enabled;
    option.widget = &table;
    option.palette = table.palette();
    option.font = table.font();
    table.itemDelegate()->paint(&painter, option, table.model()->index(0, 0));
    painter.end();

    return image;
}
}

class Settings : public QObject {
    Q_OBJECT

private slots:
    void keepsAndReportsBadFiles_data() {
        QTest::addColumn<QString>("name");
        QTest::addColumn<QByteArray>("bad");
        QTest::addColumn<runtime::SettingsFault>("fault");
        using runtime::SettingsFault;

        for (const QString name : {"preferences", "session"}) {
            const auto row = [&](const char* title, const QByteArray& bad, SettingsFault fault) {
                QTest::addRow("%s, %s", qPrintable(name), title) << name << bad << fault;
            };
            row("missing brace", R"({"version":1,"hotlist":["C:/Windows"])", SettingsFault::Damaged);
            row("empty", "", SettingsFault::Damaged);
            row("not an object", "[1]", SettingsFault::Damaged);
            row("newer version", R"({"version":2,"hotlist":["C:/Windows"]})", SettingsFault::OtherVersion);
            row("no version", R"({"hotlist":["C:/Windows"]})", SettingsFault::OtherVersion);
            row("too large", QByteArray(4 * 1024 * 1024 + 1, ' '), SettingsFault::TooLarge);
        }
    }

    void keepsAndReportsBadFiles() {
        QFETCH(QString, name);
        QFETCH(QByteArray, bad);
        QFETCH(runtime::SettingsFault, fault);
        QTemporaryDir fixture;
        QVERIFY(fixture.isValid());
        const auto file = fixture.filePath(name + ".json");
        const auto firstKept = fixture.filePath(name + ".bad.json");
        const auto secondKept = fixture.filePath(name + ".bad-2.json");
        runtime::SessionStore store{QDir(fixture.path())};

        QVERIFY(put(file, bad));
        const auto loaded = store.load();
        QCOMPARE(loaded.problems.size(), size_t{1});
        QCOMPARE(loaded.problems[0].file, file);
        QCOMPARE(loaded.problems[0].kept, firstKept);
        QVERIFY(loaded.problems[0].fault == fault);
        QVERIFY(runtime::describe(loaded.problems).contains(QDir::toNativeSeparators(firstKept)));

        // Saving starts a new file and leaves the bad one alone.
        QVERIFY(store.save(loaded.session));
        QVERIFY(contents(firstKept) == bad);
        QVERIFY(store.load().problems.empty());

        // A second bad file must not replace the first.
        QVERIFY(put(file, "{again"));
        const auto again = store.load();
        QCOMPARE(again.problems.size(), size_t{1});
        QCOMPARE(again.problems[0].kept, secondKept);
        QVERIFY(contents(firstKept) == bad);
        QCOMPARE(contents(secondKept), QByteArray("{again"));
    }

    void reportsNothingWithoutFiles() {
        QTemporaryDir fixture;
        QVERIFY(fixture.isValid());
        runtime::SessionStore store{QDir(fixture.path())};
        QVERIFY(store.load().problems.empty());
        QVERIFY(runtime::describe({}).isEmpty());
    }

    void neverOverwritesBadFileThatCannotBeRenamed() {
#ifndef Q_OS_WIN
        QSKIP("An open file can be renamed on this system");
#endif
        const QByteArray bad = R"({"version":1,"tabs":)";
        QTemporaryDir fixture;
        QVERIFY(fixture.isValid());
        const auto file = fixture.filePath("session.json");
        QVERIFY(put(file, bad));
        runtime::SessionStore store{QDir(fixture.path())};

        QFile open(file); // Windows does not rename a file that is open.
        QVERIFY(open.open(QIODevice::ReadOnly));
        auto loaded = store.load();
        QCOMPARE(loaded.problems.size(), size_t{1});
        QVERIFY(loaded.problems[0].kept.isEmpty());
        QVERIFY(runtime::describe(loaded.problems).contains("could not be renamed"));
        open.close();

        // The other file is saved all the same.
        loaded.session.hotlist = {{path(fixture.path())}};
        QVERIFY(!store.save(loaded.session));
        QCOMPARE(contents(file), bad);
        const auto next = store.load();
        QVERIFY(next.session.hotlist == loaded.session.hotlist);
        QCOMPARE(next.problems.size(), size_t{1});
        QCOMPARE(contents(next.problems[0].kept), bad);
    }

    void storesDisplayOptionsAndReadsOlderProfiles() {
        QTemporaryDir fixture;
        QVERIFY(fixture.isValid());
        const auto root = QDir(fixture.path());
        runtime::SessionStore store(root);
        Session session;
        session.preferences.filePanels = {true, true, false, true, InactiveBackground::Muted, 0x00afaf, 0x212020};
        session.preferences.fileListFont = {"Example Font", 18, FileListFontStyle::Italic, 0x163356};
        session.preferences.externalEditor = path(fixture.filePath("editor"));
        session.preferences.preferExternalEditor = true;
        session.preferences.rememberCommands = true;
        session.preferences.commandHistory = {"example command"};
        session.preferences.shortcuts["View"] = "F11";
        session.hotlist = {{path(fixture.path())}};
        session.recycleByDefault = false;
        session.setStart(Side::Left, {path(fixture.path())});
        session.panes[0].tabs[0].view.showHidden = false;
        QVERIFY(store.save(session));
        const auto restored = store.load().session;
        QVERIFY(restored.preferences.filePanels == session.preferences.filePanels);
        QVERIFY(restored.preferences.fileListFont == session.preferences.fileListFont);
        QVERIFY(!restored.panes[0].tabs[0].view.showHidden);
        QVERIFY(!restored.recycleByDefault);
        QVERIFY(restored.hotlist == session.hotlist);
        QVERIFY(restored.preferences.commandHistory == session.preferences.commandHistory);

        const auto config = fixture.filePath("preferences.json");
        auto json = QJsonDocument::fromJson(contents(config)).object();
        QCOMPARE(json["version"].toInt(), 1);
        QCOMPARE(json["filePanels"].toObject()["inactiveBackground"].toString(), QString("muted"));
        QCOMPARE(json["filePanels"].toObject()["activeColor"].toString(), QString("#00afaf"));
        QCOMPARE(json["filePanels"].toObject()["inactiveColor"].toString(), QString("#212020"));
        QCOMPARE(json["fileListFont"].toObject()["textColor"].toString(), QString("#163356"));
        QCOMPARE(json["fileListFont"].toObject()["style"].toString(), QString("italic"));
        QCOMPARE(json["fileListFont"].toObject()["pointSize"].toInt(), 18);

        json.remove("filePanels");
        json.remove("fileListFont");
        QVERIFY(put(config, QJsonDocument(json).toJson()));
        auto legacy = store.load().session;
        QVERIFY(legacy.preferences.filePanels == FilePanelPreferences{});
        QVERIFY(legacy.preferences.fileListFont == FileListFont{});
        QCOMPARE(legacy.preferences.externalEditor, session.preferences.externalEditor);
        QVERIFY(legacy.preferences.preferExternalEditor);
        QCOMPARE(legacy.preferences.shortcuts.at("View"), string("F11"));

        json["filePanels"] = QJsonObject{{"horizontalLines", true}, {"verticalLines", "yes"},
                                        {"inactiveBackground", "invalid"}, {"activeColor", "#zzzzzz"},
                                        {"inactiveColor", "#abcd"}};
        json["fileListFont"] = QJsonObject{{"family", 123}, {"pointSize", 9999}, {"style", "invalid"},
                                          {"textColor", "#12345678"}};
        QVERIFY(put(config, QJsonDocument(json).toJson()));
        const auto validated = store.load().session.preferences;
        QVERIFY(validated.filePanels.horizontalLines);
        QVERIFY(!validated.filePanels.verticalLines);
        QCOMPARE(validated.filePanels.inactiveBackground, InactiveBackground::PaleOrange);
        QVERIFY(!validated.filePanels.activeColor && !validated.filePanels.inactiveColor);
        QVERIFY(validated.fileListFont == FileListFont{});

        json["filePanels"] = QJsonObject{{"inactiveBackground", "theme"}};
        QVERIFY(put(config, QJsonDocument(json).toJson()));
        auto oldDefault = store.load().session;
        QCOMPARE(oldDefault.preferences.filePanels.inactiveBackground, InactiveBackground::PaleOrange);
        QVERIFY(store.savePreferences(oldDefault));
        auto saved = QJsonDocument::fromJson(contents(config)).object();
        QCOMPARE(saved["filePanels"].toObject()["inactiveBackground"].toString(), QString("paleOrange"));
        oldDefault.preferences.filePanels.inactiveBackground = InactiveBackground::MatchActive;
        QVERIFY(store.savePreferences(oldDefault));
        QCOMPARE(store.load().session.preferences.filePanels.inactiveBackground, InactiveBackground::MatchActive);

        Session defaults;
        defaults.preferences.filePanels.showHiddenByDefault = true;
        defaults.setStart(Side::Left, {path(fixture.path())});
        Workspace workspace(defaults);
        QVERIFY(workspace.tab(Side::Left).view.showHidden);
        QVERIFY(workspace.tab(Side::Right).view.showHidden);
    }

    void paneColorsFollowFocus_data() {
        QTest::addColumn<bool>("dark");
        QTest::newRow("light") << false;
        QTest::newRow("dark") << true;
    }

    void paneColorsFollowFocus() {
        QFETCH(bool, dark);
        QTemporaryDir fixture;
        QVERIFY(fixture.isValid());
        const auto systemPalette = QApplication::palette();
        const auto restore = qScopeGuard([&] { QApplication::setPalette(systemPalette); });
        const QColor base(dark ? "#202224" : "#ffffff");
        auto palette = systemPalette;
        palette.setColor(QPalette::Base, base);
        palette.setColor(QPalette::AlternateBase, dark ? QColor("#eeeeee") : QColor("#0a0a0a"));
        palette.setColor(QPalette::Text, dark ? Qt::white : Qt::black);
        QApplication::setPalette(palette);

        Session session;
        session.setStart(Side::Left, {path(fixture.path())});
        session.setStart(Side::Right, {path(fixture.path())});
        session.preferences.filePanels.alternatingRows = true;
        Workspace workspace(session);
        local::LocalDirectoryReader reader;
        runtime::QtExecutor executor;
        Navigator navigator(workspace, reader, executor);
        runtime::SessionStore store{QDir(fixture.path())};
        ui::MainWindow window(workspace, navigator, session, nullptr, nullptr, nullptr,
                              [&](const auto& saved) { return store.savePreferences(saved); });
        window.show();
        window.activateWindow();
        auto* left = window.findChild<QTableView*>("leftTable");
        auto* right = window.findChild<QTableView*>("rightTable");
        QVERIFY(left && right);
        QTRY_VERIFY(left->hasFocus());
        const auto teal = left->palette().color(QPalette::Base);
        const auto orange = right->palette().color(QPalette::Base);
        QVERIFY(teal.green() - teal.red() > base.green() - base.red());
        QVERIFY(orange.red() - orange.blue() > base.red() - base.blue());
        QVERIFY(abs(teal.lightness() - base.lightness()) <= 30);
        QVERIFY(abs(orange.lightness() - base.lightness()) <= 30);

        const auto contrast = [](const QColor& a, const QColor& b) {
            const auto luminance = [](const QColor& color) {
                const auto linear = [](double value) {
                    return value <= 0.04045 ? value / 12.92 : std::pow((value + 0.055) / 1.055, 2.4);
                };
                return 0.2126 * linear(color.redF()) + 0.7152 * linear(color.greenF()) + 0.0722 * linear(color.blueF());
            };
            const auto first = luminance(a);
            const auto second = luminance(b);
            return (std::max(first, second) + 0.05) / (std::min(first, second) + 0.05);
        };
        for (auto* pane : {left, right}) {
            const auto colors = pane->palette();
            QVERIFY(pane->alternatingRowColors());
            QVERIFY(colors.color(QPalette::AlternateBase) != colors.color(QPalette::Base));
            QVERIFY(abs(colors.color(QPalette::AlternateBase).lightness() -
                             colors.color(QPalette::Base).lightness()) <= 16);
            QVERIFY(colors.color(QPalette::Highlight) != colors.color(QPalette::Base));
            QVERIFY(colors.color(QPalette::Highlight) != colors.color(QPalette::AlternateBase));
            for (auto background : {QPalette::Base, QPalette::AlternateBase}) {
                QVERIFY(contrast(colors.color(background), colors.color(QPalette::Text)) >= 4.5);
            }
            QVERIFY(contrast(colors.color(QPalette::Highlight), colors.color(QPalette::HighlightedText)) >= 4.5);
        }

        QTest::keyClick(left, Qt::Key_Tab);
        QTRY_VERIFY(workspace.active() == Side::Right);
        QCOMPARE(left->palette().color(QPalette::Base), orange);
        QCOMPARE(right->palette().color(QPalette::Base), teal);

        const auto active = QColor::fromRgb(dark ? 0xffffff : 0xd5eee7);
        const QColor inactive("#322414");
        const auto text = QColor::fromRgb(dark ? 0x707070 : 0x163356);
        auto* settings = window.findChild<QAction*>("Settings");
        QVERIFY(settings && settings->isEnabled());
        bool saved = false;
        QTimer::singleShot(0, &window, [&] {
            auto* dialog = qobject_cast<QDialog*>(QApplication::activeModalWidget());
            QVERIFY(dialog);
            const auto close = qScopeGuard([&] { if (dialog->isVisible()) { dialog->reject(); } });
            auto* tabs = dialog->findChild<QTabWidget*>("settingsTabs");
            auto* apply = dialog->findChild<QPushButton*>("settingsApply");
            auto* dismiss = dialog->findChild<QPushButton*>("settingsDismiss");
            QVERIFY(tabs && apply && dismiss);
            const auto choose = [&](const char* name, const QColor& color) {
                auto* button = dialog->findChild<QPushButton*>(name);
                QVERIFY(button);
                QTimer::singleShot(0, button, [&] {
                    auto* picker = qobject_cast<QColorDialog*>(QApplication::activeModalWidget());
                    QVERIFY(picker);
                    picker->setCurrentColor(color);
                    picker->accept();
                });
                button->click();
                QCOMPARE(button->text(), color.name());
            };
            choose("activePaneColor", active);
            choose("inactivePaneColor", inactive);
            tabs->setCurrentIndex(1);
            choose("fileListTextColor", text);
            apply->click();
            QVERIFY(!store.load().session.preferences.filePanels.activeColor);
            QVERIFY(store.load().session.preferences.fileListFont.textColor == (text.rgb() & 0x00ffffffu));
            tabs->setCurrentIndex(0);
            apply->click();
            dismiss->click();
            saved = !dialog->isVisible();
        });
        settings->trigger();
        QVERIFY(saved);

        const auto verifyColors = [&](QTableView* activePane, QTableView* inactivePane) {
            QCOMPARE(activePane->palette().color(QPalette::Base), active);
            QCOMPARE(inactivePane->palette().color(QPalette::Base), inactive);
            QCOMPARE(activePane->palette().color(QPalette::Text), dark ? QColor(Qt::black) : text);
            QCOMPARE(inactivePane->palette().color(QPalette::Text), QColor(Qt::white));
            for (auto* pane : {activePane, inactivePane}) {
                const auto colors = pane->palette();
                const auto stripe = colors.color(QPalette::AlternateBase);
                QVERIFY(stripe != colors.color(QPalette::Base));
                QVERIFY(contrast(stripe, colors.color(QPalette::Text)) >= 4.5);
            }
        };
        verifyColors(right, left);
        window.activateWindow();
        right->setFocus();
        QTRY_VERIFY(right->hasFocus());
        QTest::keyClick(right, Qt::Key_Tab);
        QTRY_VERIFY(workspace.active() == Side::Left);
        verifyColors(left, right);

        const auto persisted = store.load().session.preferences;
        QVERIFY(persisted.filePanels.activeColor == (active.rgb() & 0x00ffffffu));
        QVERIFY(persisted.filePanels.inactiveColor == (inactive.rgb() & 0x00ffffffu));
        QVERIFY(persisted.fileListFont.textColor == (text.rgb() & 0x00ffffffu));
    }

    void appliesAndRestoresTabs() {
        QTemporaryDir fixture;
        QVERIFY(fixture.isValid());
        const auto leftPath = fixture.filePath("left");
        const auto rightPath = fixture.filePath("right");
        QVERIFY(QDir().mkdir(leftPath));
        QVERIFY(QDir().mkdir(rightPath));
        QVERIFY(put(leftPath + "/normal", "one"));
        QVERIFY(put(leftPath + "/.hidden", "two"));
        QVERIFY(QDir().mkdir(leftPath + "/.folder"));
        QVERIFY(put(rightPath + "/normal", "three"));
        const auto config = fixture.filePath("config");
        runtime::SessionStore store{QDir(config)};
        Session initial;
        initial.setStart(Side::Left, {path(leftPath)});
        initial.setStart(Side::Right, {path(rightPath)});
        initial.panes[0].tabs.push_back({{path(leftPath)}, {}});
        initial.panes[1].tabs[0].view.showHidden = true;
        initial.preferences.fileListFont.family = "QDC Missing Font 73A43";
        initial.preferences.externalEditor = path(fixture.filePath("editor.exe"));
        initial.preferences.shortcuts["View"] = "F11";
        QVERIFY(store.save(initial));
        const auto oldSession = contents(config + "/session.json");

        Workspace workspace(initial);
        local::LocalDirectoryReader reader;
        runtime::QtExecutor executor;
        Navigator navigator(workspace, reader, executor);
        bool rejectSave = false;
        ui::MainWindow window(workspace, navigator, initial, nullptr, nullptr, nullptr,
                              [&](const auto& saved) { return !rejectSave && store.savePreferences(saved); });
        window.show();
        window.activateWindow();
        auto* left = window.findChild<QTableView*>("leftTable");
        auto* right = window.findChild<QTableView*>("rightTable");
        QTRY_VERIFY(left && right && left->hasFocus() && workspace.tab(Side::Left).listing && workspace.tab(Side::Right).listing);
        const auto family = QFontInfo(left->font()).family();
        QCOMPARE(family, QFontInfo(QApplication::font("QTableView")).family());
        QTest::keyClick(left, Qt::Key_End);
        QTest::keyClick(left, Qt::Key_Space);
        QVERIFY(workspace.tab(Side::Left).selection.marks.contains("normal"));
        QCOMPARE(left->model()->rowCount(), 2);
        const auto plain = drawCell(*left);
        const QPoint bottom(80, plain.height() - 1);
        const QPoint edge(plain.width() - 1, 2);

        auto* action = window.findChild<QAction*>("Settings");
        QVERIFY(action && action->isEnabled());
        QString chosenFamily;
        bool finished = false;
        QTimer::singleShot(0, &window, [&] {
            auto* dialog = qobject_cast<QDialog*>(QApplication::activeModalWidget());
            QVERIFY(dialog);
            const auto close = qScopeGuard([&] { if (dialog->isVisible()) { dialog->reject(); } });
            auto* tabs = dialog->findChild<QTabWidget*>("settingsTabs");
            auto* apply = dialog->findChild<QPushButton*>("settingsApply");
            auto* dismiss = dialog->findChild<QPushButton*>("settingsDismiss");
            QVERIFY(tabs && apply && dismiss);
            QCOMPARE(tabs->count(), 4);
            QCOMPARE(tabs->tabText(0), QString("File Panels"));
            QCOMPARE(tabs->tabText(1), QString("Fonts"));
            QCOMPARE(tabs->tabText(2), QString("Behavior"));
            QCOMPARE(tabs->tabText(3), QString("Shortcuts"));
            auto* rows = dialog->findChild<QCheckBox*>("horizontalLines");
            auto* columns = dialog->findChild<QCheckBox*>("verticalLines");
            auto* hidden = dialog->findChild<QCheckBox*>("showHiddenByDefault");
            auto* stripe = dialog->findChild<QCheckBox*>("alternatingRows");
            auto* inactive = dialog->findChild<QComboBox*>("inactiveBackground");
            QVERIFY(rows && columns && hidden && stripe && inactive);
            QCOMPARE(inactive->currentData().toInt(), static_cast<int>(InactiveBackground::PaleOrange));

            rows->setChecked(true);
            rejectSave = true;
            apply->click();
            QCOMPARE(drawCell(*left), plain);
            QVERIFY(dialog->findChild<QLabel*>("settingsStatus")->text().contains("Could not save"));
            QVERIFY(!store.load().session.preferences.filePanels.horizontalLines);
            QVERIFY(rows->isChecked());
            rejectSave = false;
            apply->click();
            auto horizontal = drawCell(*left);
            QVERIFY(horizontal.pixelColor(bottom) != plain.pixelColor(bottom));
            QCOMPARE(horizontal.pixelColor(edge), plain.pixelColor(edge));
            QVERIFY(workspace.tab(Side::Right).view.showHidden);
            QVERIFY(!workspace.tab(Side::Left).view.showHidden);

            rows->setChecked(false);
            columns->setChecked(true);
            inactive->setCurrentIndex(inactive->findData(static_cast<int>(InactiveBackground::MatchActive)));
            apply->click();
            QCOMPARE(right->palette().color(QPalette::Base), left->palette().color(QPalette::Base));
            auto vertical = drawCell(*left);
            QCOMPARE(vertical.pixelColor(bottom), plain.pixelColor(bottom));
            QVERIFY(vertical.pixelColor(edge) != plain.pixelColor(edge));

            rows->setChecked(true);
            hidden->setChecked(true);
            stripe->setChecked(true);
            inactive->setCurrentIndex(inactive->findData(static_cast<int>(InactiveBackground::Muted)));
            apply->click();
            QVERIFY(left->alternatingRowColors() && right->alternatingRowColors());
            const auto both = drawCell(*left);
            QVERIFY(both.pixelColor(bottom) != plain.pixelColor(bottom));
            QVERIFY(both.pixelColor(edge) != plain.pixelColor(edge));
            QVERIFY(right->palette().color(QPalette::Base) != left->palette().color(QPalette::Base));
            QVERIFY(right->palette().color(QPalette::Highlight) != right->palette().color(QPalette::Base));
            QCOMPARE(left->model()->rowCount(), 4);
            QVERIFY(workspace.pane(Side::Left).tabs[1].view.showHidden);
            QVERIFY(workspace.tab(Side::Left).selection.cursor == "normal");
            QVERIFY(workspace.tab(Side::Left).selection.marks.contains("normal"));

            tabs->setCurrentIndex(1);
            auto* system = dialog->findChild<QCheckBox*>("systemFileListFont");
            auto* fonts = dialog->findChild<QFontComboBox*>("fileListFontFamily");
            auto* size = dialog->findChild<QSpinBox*>("fileListFontSize");
            auto* style = dialog->findChild<QComboBox*>("fileListFontStyle");
            QVERIFY(system && fonts && size && style);
            QVERIFY(system->isChecked());
            QVERIFY(!fonts->isEnabled());
            const auto originalHeight = left->verticalHeader()->defaultSectionSize();
            const auto families = QFontDatabase::families();
            const auto custom = std::find_if(families.begin(), families.end(), [&](const auto& name) {
                return (name != family) && QFontDatabase::isScalable(name);
            });
            if (custom != families.end()) {
                system->setChecked(false);
                fonts->setCurrentFont(QFont(*custom));
                chosenFamily = fonts->currentFont().family();
            }
            size->setValue(22);
            style->setCurrentIndex(style->findData(static_cast<int>(FileListFontStyle::Bold)));
            apply->click();
            QCOMPARE(left->font().pointSize(), 22);
            if (!chosenFamily.isEmpty()) {
                QCOMPARE(right->font().family(), chosenFamily);
            }
            QVERIFY(left->font().bold() && right->font().bold());
            if (!families.empty()) {
                QVERIFY(left->verticalHeader()->defaultSectionSize() > originalHeight);
            }

            style->setCurrentIndex(style->findData(static_cast<int>(FileListFontStyle::Italic)));
            apply->click();
            QVERIFY(left->font().italic() && !left->font().bold());
            size->setValue(26);
            rows->setChecked(false);
            dismiss->click();
            finished = !dialog->isVisible();
        });
        action->trigger();
        QVERIFY(finished);

        const auto applied = store.load().session.preferences;
        QCOMPARE(applied.fileListFont.family, chosenFamily.toStdString());
        QVERIFY(applied.fileListFont.pointSize == 22);
        QCOMPARE(applied.fileListFont.style, FileListFontStyle::Italic);
        QVERIFY(applied.filePanels == (FilePanelPreferences{true, true, true, true, InactiveBackground::Muted}));
        QCOMPARE(applied.externalEditor, initial.preferences.externalEditor);
        QCOMPARE(applied.shortcuts.at("View"), string("F11"));
        QCOMPARE(contents(config + "/session.json"), oldSession);

        window.activateWindow();
        left->setFocus();
        QTRY_VERIFY(left->hasFocus());
        const auto activeBackground = left->palette().color(QPalette::Base);
        const auto mutedBackground = right->palette().color(QPalette::Base);
        QTest::keyClick(left, Qt::Key_Tab);
        QTRY_VERIFY(workspace.active() == Side::Right);
        QCOMPARE(left->palette().color(QPalette::Base), mutedBackground);
        QCOMPARE(right->palette().color(QPalette::Base), activeBackground);
        {
            const auto systemPalette = QApplication::palette();
            const auto restore = qScopeGuard([&] { QApplication::setPalette(systemPalette); });
            auto dark = systemPalette;
            const QColor base("#202224");
            dark.setColor(QPalette::Base, base);
            dark.setColor(QPalette::AlternateBase, QColor("#292b2d"));
            dark.setColor(QPalette::Text, Qt::white);
            QApplication::setPalette(dark);
            QTRY_VERIFY(right->palette().color(QPalette::Base).lightness() < 70);
            QVERIFY(right->palette().color(QPalette::Base).green() - base.green() >
                    right->palette().color(QPalette::Base).red() - base.red());
            QVERIFY(left->palette().color(QPalette::Base).lightness() > base.lightness());
            QVERIFY(left->palette().color(QPalette::Highlight) != left->palette().color(QPalette::Base));
        }
        QTest::keyClick(right, Qt::Key_Period, Qt::ControlModifier);
        QVERIFY(!workspace.tab(Side::Right).view.showHidden);
        QTest::keyClick(right, Qt::Key_T, Qt::ControlModifier);
        QTRY_COMPARE(workspace.pane(Side::Right).tabs.size(), size_t{2});
        QVERIFY(!workspace.tab(Side::Right).view.showHidden);

        bool dismissed = false;
        QTimer::singleShot(0, &window, [&] {
            auto* dialog = qobject_cast<QDialog*>(QApplication::activeModalWidget());
            QVERIFY(dialog);
            const auto close = qScopeGuard([&] { if (dialog->isVisible()) { dialog->reject(); } });
            auto* tabs = dialog->findChild<QTabWidget*>("settingsTabs");
            auto* editor = dialog->findChild<QLineEdit*>("externalEditor");
            auto* recycle = dialog->findChild<QCheckBox*>("recycleByDefault");
            auto* stripe = dialog->findChild<QCheckBox*>("alternatingRows");
            auto* status = dialog->findChild<QLabel*>("settingsStatus");
            QVERIFY(tabs && editor && recycle && stripe && status);
            auto* defaults = dialog->findChild<QPushButton*>("settingsDefault");
            auto* cancel = dialog->findChild<QPushButton*>("settingsCancel");
            auto* apply = dialog->findChild<QPushButton*>("settingsApply");
            auto* dismiss = dialog->findChild<QPushButton*>("settingsDismiss");
            QVERIFY(defaults && cancel && apply && dismiss);
            QVERIFY((defaults->x() < cancel->x()) && (cancel->x() < apply->x()) && (apply->x() < dismiss->x()));

            tabs->setCurrentIndex(2);
            editor->setText("relative-editor");
            recycle->setChecked(false);
            tabs->setCurrentIndex(1);
            defaults->click();
            QVERIFY(dialog->isVisible());
            QVERIFY(store.load().session.preferences.fileListFont == FileListFont{});
            QVERIFY(store.load().session.recycleByDefault);
            QCOMPARE(editor->text(), QString("relative-editor"));

            tabs->setCurrentIndex(2);
            apply->click();
            QVERIFY(status->text().contains("absolute path"));
            QVERIFY(store.load().session.recycleByDefault);
            editor->clear();
            apply->click();
            QVERIFY(!store.load().session.recycleByDefault);

            tabs->setCurrentIndex(3);
            const auto keys = dialog->findChildren<QKeySequenceEdit*>();
            const auto viewKey = std::ranges::find(keys, QKeySequence(Qt::Key_F11), &QKeySequenceEdit::keySequence);
            QVERIFY(viewKey != keys.end());
            auto* view = window.findChild<QAction*>("View");
            QVERIFY(view);
            (*viewKey)->setKeySequence(QKeySequence(Qt::Key_F12));
            apply->click();
            QCOMPARE(view->shortcut(), QKeySequence(Qt::Key_F12));
            defaults->click();
            QCOMPARE(view->shortcut(), QKeySequence(Qt::Key_F3));
            QVERIFY(store.load().session.preferences.shortcuts.empty());
            cancel->click();
            QCOMPARE((*viewKey)->keySequence(), QKeySequence(Qt::Key_F11));
            QCOMPARE(view->shortcut(), QKeySequence(Qt::Key_F11));
            QCOMPARE(store.load().session.preferences.shortcuts.at("View"), string("F11"));
            QVERIFY(!store.load().session.recycleByDefault);

            tabs->setCurrentIndex(0);
            stripe->setChecked(false);
            apply->click();
            QVERIFY(!left->alternatingRowColors());
            rejectSave = true;
            cancel->click();
            QVERIFY(status->text().contains("Could not save"));
            QVERIFY(!stripe->isChecked() && !left->alternatingRowColors());
            QVERIFY(!store.load().session.preferences.filePanels.alternatingRows);
            rejectSave = false;
            cancel->click();
            QVERIFY(dialog->isVisible());
            QVERIFY(stripe->isChecked() && left->alternatingRowColors());
            QCOMPARE(contents(config + "/session.json"), oldSession);

            tabs->setCurrentIndex(2);
            recycle->setChecked(true);
            QTest::keyClick(dialog, Qt::Key_Escape);
            dismissed = !dialog->isVisible();
        });
        action->trigger();
        QVERIFY(dismissed);
        QVERIFY(!left->font().bold() && !left->font().italic());
        QVERIFY(left->alternatingRowColors());
        QVERIFY(!workspace.tab(Side::Right).view.showHidden);
        const auto final = store.load().session;
        QVERIFY(final.preferences.fileListFont == FileListFont{});
        QVERIFY(!final.recycleByDefault);
        QVERIFY(final.preferences.filePanels == applied.filePanels);
        QVERIFY(store.save(window.session()));
        QVERIFY(!store.load().session.panes[1].tabs[1].view.showHidden);
    }
};

QTEST_MAIN(Settings)
#include "Settings.moc"

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
