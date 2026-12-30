// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#include <qdc/app/Navigator.hpp>
#include <qdc/local/LocalDirectoryReader.hpp>
#include <qdc/runtime/QtExecutor.hpp>
#include <qdc/ui/MainWindow.hpp>
#include <QAbstractItemModelTester>
#include <QAction>
#include <QLabel>
#include <QLineEdit>
#include <QSemaphore>
#include <QSortFilterProxyModel>
#include <QSplitter>
#include <QTableView>
#include <QTemporaryDir>
#include <QtTest>

using namespace qdc;
using app::Side;
using std::size_t;

namespace {
struct SlowReader final : app::IDirectoryReader {
    mutable QSemaphore started;
    mutable QSemaphore stopped;
    app::ListResult list(const domain::Location&, std::stop_token token) const override {
        started.release();

        while (!token.stop_requested()) {
            QThread::msleep(1);
        }

        stopped.release();
        return app::Cancelled{};
    }
};

domain::Location location(const QString& name) {
    return domain::localPath(QDir(name).filesystemAbsolutePath());
}

bool writeFixture(const QString& path, const QByteArray& data) {
    QFile file(path);
    return file.open(QIODevice::WriteOnly) && (file.write(data) == data.size());
}

QString cell(QTableView* table, int row, int column = 0) {
    return table->model()->index(row, column).data().toString();
}
}

class BrowserTest : public QObject {
    Q_OBJECT
private slots:
    void initTestCase() {
        QStandardPaths::setTestModeEnabled(true);
    }

    void walkthrough() {
        QTemporaryDir tree;
        QVERIFY(tree.isValid());
        QDir dir(tree.path());
        QVERIFY(dir.mkpath("left/sub"));
        QVERIFY(dir.mkdir("right"));
        QVERIFY(writeFixture(tree.filePath("left/a.txt"), "a"));
        QVERIFY(writeFixture(tree.filePath("left/b.txt"), "twelve bytes"));
        QVERIFY(writeFixture(tree.filePath("left/日本語.txt"), "xyz"));
        QVERIFY(writeFixture(tree.filePath("left/zero"), ""));
        QVERIFY(writeFixture(tree.filePath("left/.hidden"), "hidden"));
        const auto initial = location(tree.filePath("left"));
        const auto other = location(tree.filePath("right"));
        const auto sub = location(tree.filePath("left/sub"));
        const auto cwd = QDir::currentPath();
        local::LocalDirectoryReader reader;
        runtime::QtExecutor executor;
        app::Workspace state;
        app::Navigator nav(state, reader, executor);
        ui::MainWindow window(state, nav, initial, other);
        auto* left = window.findChild<QTableView*>("leftTable");
        auto* right = window.findChild<QTableView*>("rightTable");
        auto* totals = window.findChild<QLabel*>("leftTotals");
        auto* notice = window.findChild<QLabel*>("leftNotice");
        auto* editor = window.findChild<QLineEdit*>("leftPath");
        auto* splitter = window.findChild<QSplitter*>();
        QVERIFY(left && right && totals && notice && editor && splitter);
        QCOMPARE(splitter->count(), 2);
        auto* proxy = qobject_cast<QSortFilterProxyModel*>(left->model());
        QVERIFY(proxy);
        QAbstractItemModelTester sourceTest(proxy->sourceModel(), QAbstractItemModelTester::FailureReportingMode::QtTest);
        QAbstractItemModelTester proxyTest(proxy, QAbstractItemModelTester::FailureReportingMode::QtTest);
        QSignalSpy resets(proxy, &QAbstractItemModel::modelReset);
        QSignalSpy markUpdates(proxy->sourceModel(), &QAbstractItemModel::dataChanged);
        window.show();
        window.activateWindow();
        const auto& tab = state.tab(Side::Left);
        QTRY_VERIFY((tab.location == initial) && (state.tab(Side::Right).location == other));
        QTRY_VERIFY(left->hasFocus());
        QVERIFY(resets.count() > 0);
        QCOMPARE(proxy->columnCount(), 5);
        QCOMPARE(proxy->rowCount(), 6);
        QCOMPARE(cell(left, 0), "..");
        QCOMPARE(cell(left, 1), "[sub]");
        QCOMPARE(cell(left, 2), "a");
        QCOMPARE(cell(left, 2, 1), "txt");
        QCOMPARE(cell(left, 4, 2), "0");
        QCOMPARE(cell(left, 5), "日本語");
        QCOMPARE(right->model()->rowCount(), 1);
        QVERIFY(window.findChild<QLabel*>("rightNotice")->text().contains("Empty"));
        QTest::keyClick(left, Qt::Key_Space);
        QVERIFY(tab.selection.marks.empty());
        QTest::keyClick(left, Qt::Key_Down);
        QTest::keyClick(left, Qt::Key_Return);
        QTRY_VERIFY(tab.location == sub);
        QCOMPARE(proxy->rowCount(), 1);
        QTest::keyClick(left, Qt::Key_Backspace);
        QTRY_VERIFY(tab.location == initial);
        QVERIFY(tab.selection.cursor == "sub");
        QCOMPARE(left->currentIndex().row(), 1);
        QTest::keyClick(left, Qt::Key_Down);
        QTest::keyClick(left, Qt::Key_Insert);
        QVERIFY(tab.selection.cursor == "b.txt");
        QTest::keyClick(left, Qt::Key_Space);
        QVERIFY(tab.selection.cursor == "b.txt");
        QVERIFY(markUpdates.count() >= 2);
        QCOMPARE(tab.selection.marks.size(), size_t{2});
        QVERIFY(totals->text().contains("2 / 4 files"));
        QVERIFY(totals->text().contains("0 / 1 folders"));
        QVERIFY(totals->text().contains("13 / 16 bytes"));
        QTest::keyClick(left, Qt::Key_Tab);
        QVERIFY(right->hasFocus() && (state.active() == Side::Right));
        QVERIFY(state.tab(Side::Right).selection.marks.empty());
        QTest::keyClick(right, Qt::Key_Tab);
        QVERIFY(left->hasFocus() && (state.active() == Side::Left));
        const auto proposal = state.proposeCopy();
        const auto* proposed = std::get_if<app::CopyPlan>(&proposal);
        QVERIFY(proposed && (proposed->destination == other));
        QVERIFY((proposed->items.size() == 2) && (proposed->items[0].name == "a.txt") &&
                (proposed->items[1].name == "b.txt"));
        for (const auto* name : {"Copy", "Move/Rename", "Directory", "Delete", "Terminal"}) {
            auto* action = window.findChild<QAction*>(name);
            QVERIFY(action && !action->isEnabled());
        }
        QTest::keyClick(left, Qt::Key_F5);
        QVERIFY(QDir(tree.filePath("right")).isEmpty());
        if (qEnvironmentVariableIsSet("QDC_TEST_SCREENSHOT")) {
            QVERIFY(window.grab().save(qEnvironmentVariable("QDC_TEST_SCREENSHOT")));
        }

        left->sortByColumn(2, Qt::DescendingOrder);
        QCOMPARE(cell(left, 0), "..");
        QCOMPARE(cell(left, 1), "[sub]");
        QCOMPARE(cell(left, 2), "b");
        QVERIFY(tab.selection.cursor == "b.txt");
        QCOMPARE(left->currentIndex().row(), 2);
        QTest::keyClick(left, Qt::Key_Period, Qt::ControlModifier);
        QCOMPARE(proxy->rowCount(), 7);
        QTest::keyClick(left, Qt::Key_Period, Qt::ControlModifier);
        QCOMPARE(proxy->rowCount(), 6);
        QTest::keyClick(left, Qt::Key_R, Qt::ControlModifier);
        QTRY_VERIFY(!tab.pending);
        QVERIFY(tab.selection.cursor == "b.txt");
        QCOMPARE(tab.selection.marks.size(), size_t{2});

        QTest::keyClick(left, Qt::Key_L, Qt::ControlModifier);
        QVERIFY(editor->hasFocus());
        QTest::keyClick(editor, Qt::Key_A, Qt::ControlModifier);
        QTest::keyClick(editor, Qt::Key_Delete);
        QVERIFY(editor->text().isEmpty());
        QCOMPARE(tab.selection.marks.size(), size_t{2});
        editor->setText(tree.filePath("missing"));
        QTest::keyClick(editor, Qt::Key_Return);
        QTRY_VERIFY(tab.error.has_value());
        QVERIFY((tab.location == initial) && notice->text().contains("missing"));
        QCOMPARE(proxy->rowCount(), 6);
        QVERIFY(left->hasFocus());
        QTest::keyClick(left, Qt::Key_L, Qt::ControlModifier);
        QTest::keyClick(editor, Qt::Key_Escape);
        QVERIFY(left->hasFocus());

        auto click = [left](int row, Qt::KeyboardModifiers mods) {
            QTest::mouseClick(left->viewport(), Qt::LeftButton, mods,
                              left->visualRect(left->model()->index(row, 0)).center());
        };
        click(1, Qt::NoModifier);
        QVERIFY(tab.selection.marks.empty());
        click(3, Qt::ControlModifier);
        QCOMPARE(tab.selection.marks.size(), size_t{2});
        click(0, Qt::ShiftModifier);
        QCOMPARE(tab.selection.marks.size(), size_t{3});
        QVERIFY(!tab.selection.marks.contains(".."));
        QTest::mouseClick(right->viewport(), Qt::LeftButton);
        QCOMPARE(state.active(), Side::Right);
        auto* rightPath = window.findChild<QLineEdit*>("rightPath");
        QVERIFY(rightPath);
        QTest::keyClick(right, Qt::Key_L, Qt::ControlModifier);
        QVERIFY(rightPath->hasFocus());
        rightPath->setText("../left");
        QTest::keyClick(rightPath, Qt::Key_Return);
        const auto& otherTab = state.tab(Side::Right);
        QTRY_VERIFY(otherTab.location == initial);
        QCOMPARE(otherTab.selection.marks.size(), size_t{0});
        QTest::keyClick(right, Qt::Key_A, Qt::ControlModifier);
        QCOMPARE(otherTab.selection.marks.size(), size_t{5});
        QTest::keyClick(right, Qt::Key_Minus, Qt::ControlModifier | Qt::KeypadModifier);
        QVERIFY(otherTab.selection.marks.empty());
        const auto folder = right->visualRect(right->model()->index(1, 0)).center();
        QTest::mouseClick(right->viewport(), Qt::LeftButton, {}, folder);
        QTest::mouseDClick(right->viewport(), Qt::LeftButton, {}, folder);
        QTRY_VERIFY(otherTab.location == sub);
        QTest::keyClick(right, Qt::Key_Left, Qt::AltModifier);
        QTRY_VERIFY(otherTab.location == initial);
        QVERIFY(otherTab.selection.cursor == "sub");
        QTest::keyClick(right, Qt::Key_Right, Qt::AltModifier);
        QTRY_VERIFY(otherTab.location == sub);
        QTest::keyClick(right, Qt::Key_PageUp, Qt::ControlModifier);
        QTRY_VERIFY(otherTab.location == initial);
        QVERIFY((tab.location == initial) && (tab.selection.marks.size() == 3));
        QCOMPARE(QDir::currentPath(), cwd);
    }

    void shutdownDuringRead() {
        SlowReader reader;
        app::Workspace workspace;
        {
            runtime::QtExecutor executor;
            {
                app::Navigator nav(workspace, reader, executor);
                nav.open(Side::Left, location(QDir::tempPath()));
                QVERIFY(reader.started.tryAcquire(1, 3000));
                QVERIFY(workspace.tab(Side::Left).pending.has_value());
            }
            QVERIFY(reader.stopped.tryAcquire(1, 3000));
            QCoreApplication::processEvents();
        }
    }
};

QTEST_MAIN(BrowserTest)
#include "Browser.moc"

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
