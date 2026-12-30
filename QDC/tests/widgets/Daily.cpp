// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#include <qdc/local/LocalDirectoryReader.hpp>
#include <qdc/platform/DriveMonitor.hpp>
#include <qdc/runtime/DirectoryWatch.hpp>
#include <qdc/runtime/QtExecutor.hpp>
#include <qdc/runtime/SessionStore.hpp>
#include <qdc/ui/MainWindow.hpp>
#include <QAction>
#include <QHeaderView>
#include <QInputDialog>
#include <QLabel>
#include <QLineEdit>
#include <QMenu>
#include <QMessageBox>
#include <QMouseEvent>
#include <QSplitter>
#include <QScrollBar>
#include <QTabBar>
#include <QTableView>
#include <QTemporaryDir>
#include <QToolButton>
#include <QtTest>

using std::size_t;

using namespace qdc;
using app::Side;
constexpr Side left = Side::Left, right = Side::Right;

namespace {
domain::Location folder(const QString& path) {
    return domain::localPath(QDir(path).filesystemAbsolutePath());
}

bool put(const QString& path, QByteArray bytes) {
    QFile file(path);
    return file.open(QIODevice::WriteOnly) && (file.write(bytes) == bytes.size());
}

struct Fixture {
    QTemporaryDir temp;
    domain::Location a = folder(temp.filePath("one"));
    domain::Location b = folder(temp.filePath("two"));
    domain::Location sub = folder(temp.filePath("one/sub"));
    local::LocalDirectoryReader reader;
    runtime::QtExecutor executor;
    app::Workspace state;
    app::Navigator nav{state, reader, executor};

    bool setup() {
        const QDir root(temp.path());
        return temp.isValid() && root.mkpath("one/sub") && root.mkpath("two")
            && put(temp.filePath("one/alpha.txt"), "1")
            && put(temp.filePath("one/Beta.TXT"), "123456")
            && put(temp.filePath("one/zeta.cpp"), "333");
    }
    bool ready() {
        return (state.tab(left).location == a) && (state.tab(right).location == b);
    }
};

#ifdef _WIN32
// Pretends that an unused drive letter is a drive that can be unplugged.
struct RemovableReader final : app::IDirectoryReader {
    local::LocalDirectoryReader disk;
    domain::Path drive;
    std::atomic<bool> plugged = true;
    app::ListResult list(const domain::Location& place, std::stop_token stop) const override {
        if (plugged && (place.path.root_path() == drive)) {
            return domain::Listing{};
        }

        return disk.list(place, stop);
    }
};
#endif

// The offscreen plugin has no window manager to reactivate the owner when
// a popup is dismissed. Native tests exercise the real focus hand-off.
void resumeWindow(QWidget* table) {
    if (QGuiApplication::platformName() == "offscreen") {
        table->window()->activateWindow();
        QCoreApplication::processEvents();
    }
}

void mask(QTableView* table, Qt::Key key, const QString& pattern) {
    QTimer::singleShot(0, table, [pattern] {
        auto* dialog = qobject_cast<QInputDialog*>(QApplication::activeModalWidget());
        if (dialog) {
            dialog->setTextValue(pattern);
            dialog->accept();
        }
    });

    QTest::keyClick(table, key, Qt::KeypadModifier);
    resumeWindow(table);
    QTRY_VERIFY(table->hasFocus());
}
}

class Daily : public QObject {
    Q_OBJECT
private slots:
    void initTestCase() {
        QStandardPaths::setTestModeEnabled(true);
    }

    void searchFilterAndMasks() {
        Fixture f;
        QVERIFY(f.setup());
        ui::MainWindow window(f.state, f.nav, f.a, f.b);
        window.show();
        window.activateWindow();
        auto* table = window.findChild<QTableView*>("leftTable");
        auto* search = window.findChild<QLineEdit*>("leftSearch");
        auto* filter = window.findChild<QLineEdit*>("leftFilter");
        auto* totals = window.findChild<QLabel*>("leftTotals");
        QTRY_VERIFY(f.ready() && table->hasFocus());
        const auto& tab = f.state.tab(left);
        QTest::keyClick(table, Qt::Key_B);
        QTRY_VERIFY(search->hasFocus());
        QTest::keyClicks(search, "eta.");
        QVERIFY(tab.selection.cursor == "Beta.TXT");
        QCOMPARE(table->model()->rowCount(), 5);
        QTest::keyClick(search, Qt::Key_Escape);
        QVERIFY(table->hasFocus());
        mask(table, Qt::Key_Plus, "*.txt");
        QCOMPARE(tab.selection.marks.size(), size_t{2});
        mask(table, Qt::Key_Minus, "a?pha.*");
        QVERIFY((tab.selection.marks.size() == 1) && tab.selection.marks.contains("Beta.TXT"));
        QTest::keyClick(table, Qt::Key_Asterisk, Qt::KeypadModifier);
        QCOMPARE(tab.selection.marks.size(), size_t{3});
        QVERIFY(!tab.selection.marks.contains(".."));
        QTest::keyClick(table, Qt::Key_Asterisk, Qt::KeypadModifier);
        QTest::keyClick(table, Qt::Key_F6, Qt::ControlModifier);
        QTest::keyClick(table, Qt::Key_F6, Qt::ControlModifier);
        QVERIFY(tab.view.descending && (tab.view.sortColumn == 2));
        QCOMPARE(table->currentIndex().row(), 2);
        QTest::keyClick(table, Qt::Key_F, Qt::ControlModifier);
        QVERIFY(filter->hasFocus());
        QTest::keyClicks(filter, "cpp");
        QCOMPARE(table->model()->rowCount(), 2);
        QVERIFY(tab.selection.cursor == "zeta.cpp");
        QVERIFY(totals->text().contains("1 hidden"));
        QVERIFY(std::get<app::Refusal>(f.state.proposeCopy()) == app::Refusal::HiddenMarks);
        QTest::keyClick(filter, Qt::Key_Return);
        QVERIFY(table->hasFocus());
        QTest::keyClick(table, Qt::Key_Escape);
        QVERIFY(tab.selection.cursor == "Beta.TXT");
        QVERIFY(std::holds_alternative<app::CopyPlan>(f.state.proposeCopy()));
        QCOMPARE(table->model()->rowCount(), 5);
    }

    void tabsAndPrompt() {
        Fixture f;
        QVERIFY(f.setup());
        ui::MainWindow window(f.state, f.nav, f.a, f.b);
        window.show();
        window.activateWindow();
        auto* table = window.findChild<QTableView*>("leftTable");
        auto* other = window.findChild<QTableView*>("rightTable");
        auto* tabs = window.findChild<QTabBar*>("leftTabs");
        auto* prompt = window.findChild<QLineEdit*>("activePrompt");
        QTRY_VERIFY(f.ready() && table->hasFocus());
        QTest::keyClick(table, Qt::Key_Down);
        QTest::keyClick(table, Qt::Key_Space);
        QTest::keyClick(table, Qt::Key_T, Qt::ControlModifier);
        QCOMPARE(tabs->count(), 2);
        QTRY_VERIFY(!f.state.tab(left).pending);
        QVERIFY(f.state.tab(left).selection.cursor == "sub");
        QTest::keyClick(table, Qt::Key_Return);
        QTRY_VERIFY(f.state.tab(left).location == f.sub);
        QTest::keyClick(table, Qt::Key_F4, Qt::ControlModifier);
        QTest::keyClick(table, Qt::Key_Tab, Qt::ControlModifier);
        QCOMPARE(tabs->currentIndex(), 0);
        QTRY_VERIFY(!f.state.tab(left).pending);
        QVERIFY(f.state.tab(left).selection.marks.contains("sub"));
        QVERIFY(f.state.tab(left).location == f.a);
        QCOMPARE(f.state.tab(left).view.sortColumn, 0);
        QTest::keyClick(table, Qt::Key_Tab, Qt::ControlModifier | Qt::ShiftModifier);
        QCOMPARE(tabs->currentIndex(), 1);
        QTRY_VERIFY(!f.state.tab(left).pending);
        QCOMPARE(f.state.tab(left).view.sortColumn, 1);
        QVERIFY(prompt->text().contains("sub"));
        QTest::keyClick(table, Qt::Key_Tab);
        QVERIFY(other->hasFocus() && prompt->text().contains("two"));
        QTest::keyClick(other, Qt::Key_U, Qt::ControlModifier);
        QVERIFY((f.state.tab(right).location == f.sub) && (f.state.tab(left).location == f.b));
        QVERIFY(prompt->text().contains("sub"));
        QTest::keyClick(other, Qt::Key_Z, Qt::AltModifier);
        QTRY_VERIFY(f.state.tab(left).location == f.sub);
        QCOMPARE(tabs->count(), 2);
        f.nav.open(right, f.b);
        QTRY_VERIFY(f.state.tab(right).location == f.b);
        QTest::mouseClick(window.findChild<QToolButton*>("leftEqual"), Qt::LeftButton);
        QTRY_VERIFY(f.state.tab(left).location == f.b);
        QTest::keyClick(table, Qt::Key_W, Qt::ControlModifier);
        QCOMPARE(tabs->count(), 1);
        QTRY_VERIFY((f.state.tab(left).location == f.a) && !f.state.tab(left).pending);
        QTest::keyClick(table, Qt::Key_W, Qt::ControlModifier);
        QCOMPARE(tabs->count(), 1);
    }

    void breadcrumbHistoryDrivesAndHotlist() {
        Fixture f;
        QVERIFY(f.setup());
        ui::MainWindow window(f.state, f.nav, f.sub, f.b);
        window.show();
        window.activateWindow();
        auto* table = window.findChild<QTableView*>("leftTable");
        auto* crumbs = window.findChild<QLabel*>("leftCrumbs");
        QTRY_VERIFY((f.state.tab(left).location == f.sub) && table->hasFocus());
        QVERIFY(crumbs->text().contains("one"));
        emit crumbs->linkActivated("1");
        QTRY_VERIFY(f.state.tab(left).location == f.a);
        QVERIFY(f.state.tab(left).selection.cursor == "sub");
        QTest::keyClick(table, Qt::Key_D, Qt::ControlModifier);
        auto* hotlist = window.findChild<QMenu*>("leftFavorites");
        QVERIFY(hotlist && hotlist->isVisible());
        hotlist->actions().front()->trigger();
        hotlist->close();
        resumeWindow(table);
        QVERIFY((f.state.hotlist.size() == 1) && (f.state.hotlist.front() == f.a));
        QTRY_VERIFY(table->hasFocus());
        QTest::keyClick(table, Qt::Key_H, Qt::ControlModifier);
        auto* history = window.findChild<QMenu*>("leftHistory");
        QVERIFY(history && (history->actions().size() == 2));
        history->actions().last()->trigger();
        history->close();
        resumeWindow(table);
        QTRY_VERIFY(f.state.tab(left).location == f.sub);
        const auto missing = folder(f.temp.filePath("absent"));
        window.setDrives({{missing, {}}});
        QTRY_VERIFY(table->hasFocus());
        QTest::keyClick(table, Qt::Key_F2, Qt::AltModifier);
        auto* menu = window.findChild<QMenu*>("rightDriveMenu");
        QVERIFY(menu && menu->isVisible());
        menu->actions().front()->trigger();
        menu->close();
        resumeWindow(table);
        QTRY_VERIFY(f.state.tab(right).error.has_value());
        QVERIFY(f.state.tab(right).location == f.b);
        QVERIFY(QDir(f.temp.path()).mkdir("absent"));
        f.nav.retry(right);
        QTRY_VERIFY(f.state.tab(right).location == missing);
        bool discovered = false;
        platform::DriveMonitor drives([&](const auto& list) { discovered = !list.empty(); });
        QTRY_VERIFY(discovered);
    }

    void scrollAndFiltersBelongToTabs() {
        Fixture f;
        QVERIFY(f.setup());

        for (int i = 0; i < 100; ++i) {
            QVERIFY(put(f.temp.filePath(QString("one/sample%1").arg(i)), "x"));
        }

        ui::MainWindow window(f.state, f.nav, f.a, f.b);
        window.show();
        window.activateWindow();
        auto* table = window.findChild<QTableView*>("leftTable");
        auto* filter = window.findChild<QLineEdit*>("leftFilter");
        QTRY_VERIFY(f.ready() && table->hasFocus());
        QTRY_VERIFY(table->verticalScrollBar()->maximum() > 40);
        QTest::keyClick(table, Qt::Key_End);

        // Keep the cursor at the end but scroll the viewport independently.
        table->verticalScrollBar()->setValue(35);
        QTRY_COMPARE(table->rowAt(0), 35);
        auto cursor = f.state.tab(left).selection.cursor;
        const auto offset = table->verticalScrollBar()->value();
        f.nav.cloneTab(left);
        QTRY_VERIFY(!f.state.tab(left).pending);
        QTest::keyClick(table, Qt::Key_Home);
        QTest::keyClick(table, Qt::Key_F, Qt::ControlModifier);
        QTest::keyClicks(filter, "alpha");
        QTest::keyClick(filter, Qt::Key_Return);
        QCOMPARE(table->model()->rowCount(), 2);
        f.nav.selectTab(left, 0);
        QTRY_VERIFY(!f.state.tab(left).pending);
        QVERIFY(!filter->isVisible() && (f.state.tab(left).selection.cursor == cursor));
        QTRY_COMPARE_WITH_TIMEOUT(table->verticalScrollBar()->value(), offset, 2000);
        QCOMPARE(table->rowAt(0), 35);
        f.nav.selectTab(left, 1);
        QTRY_VERIFY(!f.state.tab(left).pending);
        QCOMPARE(filter->text(), "alpha");
        QCOMPARE(table->model()->rowCount(), 2);
        const auto id = f.state.tab(left).id;
        f.nav.closeTab(left, 0);
        QVERIFY((f.state.tab(left).id == id) && filter->isVisible());
    }

    void watcher() {
        Fixture f;
        QVERIFY(f.setup());
        runtime::DirectoryWatch monitor(f.state, f.nav);
        f.nav.open(left, f.a);
        f.nav.open(right, f.a);
        QTRY_VERIFY(f.state.tab(left).listing && f.state.tab(right).listing);
        const auto& tab = f.state.tab(left);
        f.state.tab(left).selection.toggle("alpha.txt");

        for (int i = 0; i < 4; ++i) {
            QVERIFY(put(f.temp.filePath(QString("one/file%1").arg(i)), "test"));
        }

        QTRY_VERIFY((tab.listing->size() == 9) && (f.state.tab(right).listing->size() == 9));
        QVERIFY(tab.selection.marks.contains("alpha.txt"));
        f.nav.open(left, f.b);
        QTRY_VERIFY(tab.location == f.b);
        const auto generation = tab.generation;
        QVERIFY(put(f.temp.filePath("one/last"), "test"));
        QTRY_VERIFY(f.state.tab(right).listing->size() == 10);
        QCOMPARE(tab.generation, generation);
        QVERIFY(QDir(f.temp.path()).rmdir("two"));
        QTRY_VERIFY_WITH_TIMEOUT(tab.location == folder(f.temp.path()), 6000);
        QVERIFY(!tab.error);
        const auto entries = tab.listing->size();
        QVERIFY(put(f.temp.filePath("after-deletion"), "ok"));
        QTRY_VERIFY(tab.listing->size() == entries + 1);
    }

    void watchedFolderIsDeleted() {
        Fixture f;
        QVERIFY(f.setup());
        const QDir root(f.temp.path());
        const auto b = folder(f.temp.filePath("a/b"));
        const auto c = folder(f.temp.filePath("a/b/c"));
        const auto d = folder(f.temp.filePath("a/b/c/d"));
        const auto& tab = f.state.tab(left);
        runtime::DirectoryWatch monitor(f.state, f.nav);

        // Only the open folder is deleted.
        QVERIFY(root.mkpath("a/b/c/d"));
        f.nav.open(left, d);
        QTRY_VERIFY(tab.location == d);
        QVERIFY(root.rmdir("a/b/c/d"));
        QTRY_VERIFY_WITH_TIMEOUT(tab.location == c, 6000);
        QVERIFY(!tab.error && !tab.pending);

        // Its parent is deleted too.
        QVERIFY(root.mkpath("a/b/c/d"));
        f.nav.open(left, d);
        QTRY_VERIFY(tab.location == d);
        QVERIFY(QDir(root.filePath("a/b/c")).removeRecursively());
        QTRY_VERIFY_WITH_TIMEOUT(tab.location == b, 6000);
        QVERIFY(!tab.error && !tab.pending);
    }

    void upFromDeletedFolder() {
        Fixture f;
        QVERIFY(f.setup());
        const QDir root(f.temp.path());
        const auto b = folder(f.temp.filePath("a/b"));
        const auto d = folder(f.temp.filePath("a/b/c/d"));
        const auto& tab = f.state.tab(left);
        QVERIFY(root.mkpath("a/b/c/d"));
        f.nav.open(left, d);
        QTRY_VERIFY(tab.location == d);
        QVERIFY(QDir(root.filePath("a/b/c")).removeRecursively());
        f.nav.up(left);
        QTRY_VERIFY(!tab.pending);
        QVERIFY((tab.location == b) && !tab.error);

        // A saved tab may name a folder that was deleted while QDC was closed.
        app::Session session;
        session.setStart(left, d);
        app::Workspace restored(session);
        app::Navigator nav(restored, f.reader, f.executor);
        nav.selectTab(left, 0);
        QTRY_VERIFY(!restored.tab(left).pending);
        QVERIFY((restored.tab(left).location == b) && !restored.tab(left).error);
    }

#ifdef _WIN32
    void unpluggedDriveClosesItsTabs() {
        RemovableReader reader;

        for (char letter = 'D'; (letter <= 'Z') && reader.drive.empty(); ++letter) {
            const auto root = QString(letter) + ":/";
            if (!QDir(root).exists()) {
                reader.drive = domain::Path(root.toStdWString()).make_preferred();
            }
        }

        if (reader.drive.empty()) {
            QSKIP("Every drive letter is in use");
        }

        QTemporaryDir temp;
        const auto safe = folder(temp.path());
        const auto photos = domain::localPath(reader.drive / "photos/2025");
        const auto music = domain::localPath(reader.drive / "music");
        const auto home = domain::localPath(QDir::home().filesystemPath());
        runtime::QtExecutor executor;
        app::Workspace state;
        app::Navigator nav(state, reader, executor);
        ui::MainWindow window(state, nav, safe, photos);
        window.show();
        QTRY_VERIFY((state.tab(left).location == safe) && (state.tab(right).location == photos));

        // The left pane has other tabs. The right pane has only this one.
        nav.cloneTab(left);
        nav.open(left, music);
        QTRY_VERIFY(state.tab(left).location == music);
        reader.plugged = false;
        nav.refresh(left);
        nav.refresh(right);
        QTRY_COMPARE(state.pane(left).tabs.size(), size_t{1});
        QTRY_VERIFY((state.tab(left).location == safe) && !state.tab(left).pending);
        QTRY_VERIFY((state.tab(right).location == home) && !state.tab(right).error);

        const auto warnings = window.findChildren<QMessageBox*>();
        QCOMPARE(warnings.size(), 1);
        QVERIFY(warnings.front()->isVisible());
        QVERIFY(warnings.front()->text().contains("music") && warnings.front()->text().contains("2025"));
        warnings.front()->accept();
        QTRY_VERIFY(window.findChildren<QMessageBox*>().isEmpty());
    }
#endif

    void persistence() {
        Fixture f;
        QVERIFY(f.setup());
        runtime::SessionStore store(QDir(f.temp.filePath("settings")));
        int nameWidth = 0;
        {
            ui::MainWindow window(f.state, f.nav, f.a, f.b);
            window.show();
            QTRY_VERIFY(f.ready());
            f.nav.cloneTab(left);
            f.nav.open(left, f.sub);
            QTRY_VERIFY(f.state.tab(left).location == f.sub);
            f.state.hotlist.push_back(f.a);
            f.state.tab(left).view = {2, true, true};
            f.state.tab(right).selection.toggle("temporary");
            auto* table = window.findChild<QTableView*>("leftTable");
            auto* header = table->horizontalHeader();
            for (int section = 0; section < header->count(); ++section) {
                QCOMPARE(header->sectionResizeMode(section), QHeaderView::Interactive);
            }
            const auto dragHeader = [header](int column, int width) {
                auto* viewport = header->viewport();
                const int current = header->sectionSize(column);
                const QPoint divider(header->sectionViewportPosition(column) + current - 1, header->height() / 2);
                const QPoint destination = divider + QPoint(width - current, 0);
                QTest::mousePress(viewport, Qt::LeftButton, Qt::NoModifier, divider);
                QMouseEvent move(QEvent::MouseMove, destination, viewport->mapToGlobal(destination),
                                 Qt::NoButton, Qt::LeftButton, Qt::NoModifier);
                QApplication::sendEvent(viewport, &move);
                QTest::mouseRelease(viewport, Qt::LeftButton, Qt::NoModifier, destination);
            };
            nameWidth = table->columnWidth(0) - 24;
            dragHeader(0, nameWidth);
            QCOMPARE(table->columnWidth(0), nameWidth);
            dragHeader(2, 123);
            QCOMPARE(table->columnWidth(2), 123);
            window.findChild<QAction*>("Stack panes")->trigger();
            window.findChild<QSplitter*>()->setSizes({300, 500});
            QCOMPARE(table->columnWidth(0), nameWidth);
            QCOMPARE(table->columnWidth(2), 123);
            f.state.activate(right);
            QVERIFY(store.save(window.session()));
        }

        auto saved = store.load().session;
        QVERIFY(saved.recycleByDefault);
        saved.recycleByDefault = false;
        QVERIFY(store.save(saved));
        QVERIFY(!store.load().session.recycleByDefault);
        QCOMPARE(saved.panes[0].selected, size_t{1});
        QCOMPARE(saved.panes[0].tabs.size(), size_t{2});
        QVERIFY(saved.stacked && !saved.geometry.empty() && (saved.split < 0.49));
        QCOMPARE(saved.panes[0].widths[1], 123);
        QVERIFY((saved.hotlist.size() == 1) && (saved.hotlist[0] == f.a));
        saved.setStart(right, f.a);
        QVERIFY(saved.panes[1].tabs[0].location == f.b);
        saved.setStart(right, f.b, f.a);
        app::Workspace restored(saved);
        app::Navigator nav(restored, f.reader, f.executor);
        ui::MainWindow window(restored, nav, saved);
        window.show();
        QTRY_VERIFY((restored.tab(left).location == f.sub) && (restored.tab(right).location == f.a));
        QVERIFY(!restored.pane(left).tabs.front().listing);
        QCOMPARE(restored.active(), right);
        QVERIFY(restored.tab(right).selection.marks.empty());
        QVERIFY(restored.tab(left).view.showHidden && restored.tab(left).view.descending);
        const auto* table = window.findChild<QTableView*>("leftTable");
        QCOMPARE(table->horizontalHeader()->sortIndicatorSection(), 2);
        QCOMPARE(table->columnWidth(0), nameWidth);
        QCOMPARE(table->columnWidth(2), 123);
        QVERIFY(put(f.temp.filePath("settings/session.json"),
                    R"({"version":1,"left":{"widths":[40,123,160,60]}})"));
        const auto legacy = store.load().session;
        QCOMPARE(legacy.panes[0].widths[1], 123);
        QCOMPARE(legacy.panes[0].widths.back(), 0);

        QVERIFY(put(f.temp.filePath("settings/session.json"), "{broken"));
        auto clean = store.load().session;
        QVERIFY(clean.panes[0].tabs.empty() && (clean.hotlist.size() == 1));
        clean.setStart(left, f.b);
        QVERIFY(clean.panes[0].tabs[0].location == f.b);
        QVERIFY(put(f.temp.filePath("settings/session.json"),
                    R"({"version":1,"left":{"selected":10,"tabs":[{"path":"relative"}]}})"));
        QVERIFY(store.load().session.panes[0].tabs.empty());
    }
};

QTEST_MAIN(Daily)
#include "Daily.moc"

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
