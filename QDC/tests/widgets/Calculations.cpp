// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#include "CopyNames.hpp"
#include "PaneColors.hpp"
#include "PathText.hpp"
#include <QtTest>

using std::get;

using namespace qdc;
using namespace qdc::ui;
using app::InactiveBackground;

// These calculations need no window, so neither do their tests.
class Calculations : public QObject {
    Q_OBJECT

private:
    static constexpr std::array groups{QPalette::Active, QPalette::Inactive, QPalette::Disabled};

    static QPalette systemColors(bool dark) {
        const QColor base(dark ? "#202224" : "#ffffff");
        const QColor text(dark ? Qt::white : Qt::black);
        QPalette result(text, base, base, base, base, text, text, base, base);
        result.setColor(QPalette::Disabled, QPalette::Text, QColor("#808080"));
        return result;
    }

    static domain::Location folder(const char* name) {
#ifdef _WIN32
        return domain::localPath(domain::Path("C:/") / name);
#else
        return domain::localPath(domain::Path("/") / name);
#endif
    }

    static app::CopyPlan plan() {
        return {{}, folder("from"), folder("to"), {{"a.txt", "a.txt", {}}, {"b.txt", "b.txt", {}}}};
    }

    static QString shown(const domain::Location& location) { return displayPath(location.path); }

private slots:
    void contrastRatio() {
        QCOMPARE(contrast(Qt::black, Qt::white), 21.0);
        QCOMPARE(contrast(Qt::white, Qt::black), 21.0);
        QCOMPARE(contrast(Qt::red, Qt::red), 1.0);
        QCOMPARE(blend(Qt::black, Qt::white, 0), QColor(0, 0, 0));
        QCOMPARE(blend(Qt::black, Qt::white, 100), QColor(255, 255, 255));
    }

    void automaticColors_data() {
        QTest::addColumn<bool>("dark");
        QTest::addColumn<bool>("active");
        QTest::addColumn<InactiveBackground>("style");
        QTest::addColumn<QColor>("background");
        QTest::addColumn<QColor>("highlight");
        const QColor lightTeal("#edf8f7"), darkTeal("#213131");
        QTest::newRow("light active") << false << true << InactiveBackground::Muted << lightTeal << QColor("#cde4ff");
        QTest::newRow("light orange") << false << false << InactiveBackground::PaleOrange << QColor("#fff5eb") << QColor("#e1e7ef");
        QTest::newRow("light match") << false << false << InactiveBackground::MatchActive << lightTeal << QColor("#e1e7ef");
        QTest::newRow("light muted") << false << false << InactiveBackground::Muted << QColor("#e5e5e5") << QColor("#e1e7ef");
        QTest::newRow("dark active") << true << true << InactiveBackground::PaleOrange << darkTeal << QColor("#164d80");
        QTest::newRow("dark orange") << true << false << InactiveBackground::PaleOrange << QColor("#372d27") << QColor("#38414c");
        QTest::newRow("dark match") << true << false << InactiveBackground::MatchActive << darkTeal << QColor("#38414c");
        QTest::newRow("dark muted") << true << false << InactiveBackground::Muted << QColor("#363839") << QColor("#38414c");
    }

    void automaticColors() {
        QFETCH(bool, dark);
        QFETCH(bool, active);
        QFETCH(InactiveBackground, style);
        QFETCH(QColor, background);
        QFETCH(QColor, highlight);
        const auto system = systemColors(dark);
        app::FilePanelPreferences panels;
        panels.inactiveBackground = style;
        const auto colors = paneColors(system, panels, {}, active);
        QCOMPARE(colors.color(QPalette::Base), background);
        QCOMPARE(colors.color(QPalette::Highlight), highlight);

        // The system's text color is kept, even where its contrast is low.
        for (auto group : groups) {
            QCOMPARE(colors.color(group, QPalette::Text), system.color(group, QPalette::Text));
        }
    }

    void chosenColors() {
        app::FilePanelPreferences panels;
        panels.activeColor = 0x102030;
        const auto base = [&](bool active) {
            return paneColors(systemColors(false), panels, {}, active).color(QPalette::Base);
        };

        QCOMPARE(base(true), QColor("#102030"));
        QVERIFY(base(false) != QColor("#102030"));
        panels.inactiveBackground = InactiveBackground::MatchActive;
        QCOMPARE(base(false), QColor("#102030"));
        panels.inactiveColor = 0x405060;
        QCOMPARE(base(false), QColor("#405060")); // A color of its own comes first.
        QCOMPARE(base(true), QColor("#102030"));
    }

    void keepsReadableText() {
        app::FilePanelPreferences panels;
        panels.activeColor = 0xffffff;
        const auto text = [&](std::uint32_t color) {
            return paneColors(systemColors(false), panels, color, true).color(QPalette::Text);
        };

        QCOMPARE(text(0x000080), QColor("#000080"));
        QCOMPARE(text(0xeeeeee), QColor(Qt::black));
        panels.activeColor = 0x000000;
        QCOMPARE(text(0x000080), QColor(Qt::white));
    }

    // Includes the middle grays, where neither black nor white suits both rows
    // until the stripe is moved.
    void everyBackgroundIsReadable() {
        for (int gray = 0; gray < 256; ++gray) {
            app::FilePanelPreferences panels;
            panels.activeColor = QColor(gray, gray, gray).rgb();
            const auto colors = paneColors(systemColors(false), panels, 0x777777, true);

            for (auto group : groups) {
                const auto text = colors.color(group, QPalette::Text);
                QVERIFY2(contrast(colors.color(group, QPalette::Base), text) >= 4.5, qPrintable(QString::number(gray)));
                QVERIFY2(contrast(colors.color(group, QPalette::AlternateBase), text) >= 4.5,
                         qPrintable(QString::number(gray)));
            }
        }
    }

    void acceptsNames() {
        const auto unchanged = get<CopyNames>(checkNames(plan(), shown(folder("to")), {"a.txt", "b.txt"}));
        QVERIFY(unchanged.destination == folder("to"));
        QVERIFY((unchanged.targets == std::vector<domain::Path>{"a.txt", "b.txt"}));

        const auto changed = get<CopyNames>(checkNames(plan(), shown(folder("other")), {"b.txt", "c.txt"}));
        QVERIFY(changed.destination == folder("other"));
        QVERIFY((changed.targets == std::vector<domain::Path>{"b.txt", "c.txt"}));

        // Within one folder, every item needs a new name.
        QVERIFY(std::holds_alternative<CopyNames>(checkNames(plan(), shown(folder("from")), {"c.txt", "d.txt"})));
    }

    void rejectsNames_data() {
        QTest::addColumn<QString>("folder");
        QTest::addColumn<QStringList>("names");
        QTest::addColumn<int>("item");
        const auto to = shown(folder("to"));
        QTest::newRow("empty") << to << QStringList{"", "b.txt"} << 0;
        QTest::newRow("dot") << to << QStringList{"a.txt", "."} << 1;
        QTest::newRow("parent") << to << QStringList{"a.txt", ".."} << 1;
        QTest::newRow("directory") << to << QStringList{"a.txt", "sub/b.txt"} << 1;
        QTest::newRow("absolute") << to << QStringList{shown(folder("a.txt")), "b.txt"} << 0;
        QTest::newRow("repeated") << to << QStringList{"same", "same"} << 1;
        QTest::newRow("onto itself") << shown(folder("from")) << QStringList{"c.txt", "b.txt"} << 1;
    }

    void rejectsNames() {
        QFETCH(QString, folder);
        QFETCH(QStringList, names);
        QFETCH(int, item);
        const auto checked = checkNames(plan(), folder, names);
        const auto* bad = std::get_if<BadName>(&checked);
        QVERIFY(bad);
        QCOMPARE(bad->item, static_cast<std::size_t>(item));
    }

    void rejectsFolder() {
        for (const auto* text : {"", "relative", "../up"}) {
            QVERIFY(std::holds_alternative<BadFolder>(checkNames(plan(), text, {"a.txt", "b.txt"})));
        }

        QVERIFY_THROWS_EXCEPTION(std::invalid_argument, checkNames(plan(), "", {"a.txt"}));
    }

    // On Debian a name may hold bytes that are not text, so typing back what is
    // shown would give another file.
    void keepsNameThatCannotBeShown() {
#ifdef _WIN32
        QSKIP("Windows names convert to text and back exactly");
#else
        const domain::Path name("x\xff");
        const app::CopyPlan odd{{}, folder("from"), folder("to"), {{name, name, {}}}};
        const auto checked = checkNames(odd, shown(folder("to")), {displayPath(name)});
        QVERIFY(get<CopyNames>(checked).targets.front() == name);
#endif
    }

    void archiveAndReplacementNames() {
        const auto zip = folder("x.zip").path;
        QVERIFY(archivePath(displayPath(zip)) == zip);

        for (const auto& text : {QString("x.zip"), shown(folder("x.txt")), shown(folder("")), QString()}) {
            QVERIFY(!archivePath(text));
        }

        QVERIFY(replacementName("new", "old") == domain::Path("new"));

        for (const auto* text : {"old", "", "..", "a/b"}) {
            QVERIFY(!replacementName(text, "old"));
        }
    }

    void pathTextRoundTrip() {
        const auto text = QString::fromUtf8("d\xc3\xa9j\xc3\xa0 \xe6\x97\xa5\xe6\x9c\xac.txt");
        QCOMPARE(displayPath(inputPath(text)), text);
    }
};

QTEST_GUILESS_MAIN(Calculations)
#include "Calculations.moc"

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
