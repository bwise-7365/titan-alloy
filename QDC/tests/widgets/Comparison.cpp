// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#include "../LinkDirectory.hpp"
#include <qdc/local/FileTools.hpp>
#include <qdc/local/LocalDirectoryReader.hpp>
#include <qdc/runtime/QtExecutor.hpp>
#include <qdc/runtime/QtFileTasks.hpp>
#include <qdc/ui/MainWindow.hpp>
#include <QCheckBox>
#include <QDialog>
#include <QFile>
#include <QLineEdit>
#include <QPushButton>
#include <QTableView>
#include <QTemporaryDir>
#include <QtTest>
#include <algorithm>

using std::get;
using std::get_if;
using std::size_t;
using std::stop_source;
using std::string;

using namespace qdc;
using namespace qdc::app;

namespace {
domain::Path path(const QString& text) { return QFile(text).filesystemFileName().make_preferred(); }

bool put(const QString& name, const QByteArray& data) {
    QFile file(name);
    return file.open(QIODevice::WriteOnly) && (file.write(data) == data.size());
}

const ComparisonRow* find(const ComparisonResults& results, const QString& name) {
    const auto entry = std::ranges::find(results.differences, path(name), &ComparisonRow::relative);
    return entry == results.differences.end() ? nullptr : &*entry;
}

struct PendingTasks : IFileTasks {
    std::vector<std::pair<Reply, stop_source>> pending;
    stop_source submit(FileTask, Reply reply) override {
        pending.emplace_back(std::move(reply), stop_source{});
        return pending.back().second;
    }
};
}

class Comparison : public QObject {
    Q_OBJECT

private slots:
    void metadataAndContent() {
        QTemporaryDir tree;
        QVERIFY(tree.isValid());
        QVERIFY(QDir().mkpath(tree.filePath("left/sub/extra")));
        QVERIFY(QDir().mkpath(tree.filePath("right/sub/clash")));
        QVERIFY(put(tree.filePath("left/sub/extra/資料.txt"), "left"));
        QVERIFY(put(tree.filePath("right/right.txt"), "right"));
        QVERIFY(put(tree.filePath("left/sub/clash"), "file"));
        QVERIFY(put(tree.filePath("left/sub/size"), "small"));
        QVERIFY(put(tree.filePath("right/sub/size"), "bigger"));

        const auto sameTime = std::filesystem::file_time_type::clock::now() - std::chrono::hours(24);
        const QByteArray original(300000, 'A');
        auto altered = original;
        altered.back() = 'B';
        for (const auto* side : {"left", "right"}) {
            const auto base = QString(side) + "/sub/";
            QVERIFY(put(tree.filePath(base + "same"), {}));
            QVERIFY(put(tree.filePath(base + "time"), "equal"));
            QVERIFY(put(tree.filePath(base + ".contents"), side == QString("left") ? original : altered));
            for (const auto* name : {"same", "time", ".contents"}) {
                std::filesystem::last_write_time(path(tree.filePath(base + name)), sameTime);
            }
        }
        std::filesystem::last_write_time(path(tree.filePath("right/sub/time")), sameTime + std::chrono::hours(1));

        local::FileTools tools;
        CompareDirectories request{{path(tree.filePath("left"))}, {path(tree.filePath("right"))}};
        const auto quick = tools.run(request, {});
        if (const auto* message = get_if<string>(&quick)) {
            QFAIL(message->c_str());
        }
        const auto& metadata = get<ComparisonResults>(quick);
        QCOMPARE(metadata.matchingFiles, size_t{2});
        QVERIFY(!metadata.limited);
        QVERIFY(find(metadata, "sub/.contents") == nullptr);
        for (const auto& [name, difference] : {
                 std::pair{"right.txt", Difference::RightOnly}, {"sub/extra", Difference::LeftOnly},
                 {"sub/extra/資料.txt", Difference::LeftOnly}, {"sub/clash", Difference::Type},
                 {"sub/size", Difference::Size}, {"sub/time", Difference::Modified}}) {
            const auto* row = find(metadata, name);
            QVERIFY(row);
            QCOMPARE(row->difference, difference);
        }

        request.sha256 = true;
        const auto checked = tools.run(request, {});
        if (const auto* message = get_if<string>(&checked)) {
            QFAIL(message->c_str());
        }
        const auto& hashes = get<ComparisonResults>(checked);
        QCOMPARE(hashes.matchingFiles, size_t{2});
        QVERIFY(find(hashes, "sub/time") == nullptr);
        const auto* row = find(hashes, "sub/.contents");
        QVERIFY(row);
        QCOMPARE(row->difference, Difference::Contents);
        QCOMPARE(row->left, ComparedEntry::Hidden);
        QCOMPARE(row->right, ComparedEntry::Hidden);
        QFile source(tree.filePath("left/sub/.contents"));
        QVERIFY(source.open(QIODevice::ReadOnly));
        QCOMPARE(source.readAll(), original);

        stop_source stop;
        stop.request_stop();
        QVERIFY(std::holds_alternative<Cancelled>(tools.run(request, stop.get_token())));
        request.right.path = path(tree.filePath("missing"));
        QVERIFY(std::holds_alternative<string>(tools.run(request, {})));
    }

    void linksAreSkipped() {
        QTemporaryDir tree;
        QVERIFY(tree.isValid());
        QVERIFY(QDir().mkdir(tree.filePath("left")));
        QVERIFY(QDir().mkdir(tree.filePath("right")));
        QVERIFY(QDir().mkdir(tree.filePath("other")));
        QVERIFY(put(tree.filePath("other/child"), "outside both roots"));
        QVERIFY(test::linkDirectory(path(tree.filePath("other")), path(tree.filePath("left/link"))));
        local::FileTools tools;
        const CompareDirectories request{{path(tree.filePath("left"))}, {path(tree.filePath("right"))}, true};
        const auto reply = tools.run(request, {});

        if (const auto* message = get_if<string>(&reply)) {
            QFAIL(message->c_str());
        }

        const auto& results = get<ComparisonResults>(reply);
        QCOMPARE(results.differences.size(), size_t{1});
        const auto* link = find(results, "link");
        QVERIFY(link);
        QCOMPARE(link->difference, Difference::Unavailable);
    }

    void jumpToEitherPane() {
        QTemporaryDir tree;
        QVERIFY(tree.isValid());
        QVERIFY(QDir().mkpath(tree.filePath("left/sub")));
        QVERIFY(QDir().mkpath(tree.filePath("right/sub")));
        QVERIFY(put(tree.filePath("left/sub/.report.txt"), "draft"));
        QVERIFY(put(tree.filePath("right/sub/.report.txt"), "final"));
        QVERIFY(put(tree.filePath("right/only.txt"), "right"));
        Session session;
        session.setStart(Side::Left, {path(tree.filePath("left"))});
        session.setStart(Side::Right, {path(tree.filePath("right"))});
        Workspace workspace(session);
        local::LocalDirectoryReader reader;
        runtime::QtExecutor listing;
        Navigator navigator(workspace, reader, listing);
        local::FileTools tools;
        runtime::QtFileTasks tasks(tools);
        ui::MainWindow window(workspace, navigator, session, nullptr, &tasks);
        window.show();
        window.activateWindow();
        auto* pane = window.findChild<QTableView*>("leftTable");
        QTRY_VERIFY(pane && pane->hasFocus() && workspace.tab(Side::Left).listing && workspace.tab(Side::Right).listing);
        QTest::keyClick(pane, Qt::Key_F2, Qt::ShiftModifier);
        auto* comparison = window.findChild<QDialog*>("directoryComparison");
        QVERIFY(comparison);
        auto* results = comparison->findChild<QTableView*>("comparisonResults");
        auto* checkbox = comparison->findChild<QCheckBox*>("compareSha256");
        auto* goLeft = comparison->findChild<QPushButton*>("comparisonGoLeft");
        auto* goRight = comparison->findChild<QPushButton*>("comparisonGoRight");
        QVERIFY(results && checkbox && goLeft && goRight);
        QVERIFY(!checkbox->isChecked());
        checkbox->setChecked(true);
        comparison->findChild<QPushButton*>("startComparison")->click();
        QTRY_COMPARE(results->model()->rowCount(), 2);
        auto select = [&](const QString& name) {
            for (int row = 0; row < results->model()->rowCount(); ++row) {
                const auto index = results->model()->index(row, 0);
                if (index.data().toString() == QDir::toNativeSeparators(name)) {
                    results->setCurrentIndex(index);
                    return true;
                }
            }
            return false;
        };
        QVERIFY(select("only.txt"));
        QVERIFY(!goLeft->isEnabled() && goRight->isEnabled());
        QVERIFY(select("sub/.report.txt"));
        QVERIFY(goLeft->isEnabled() && goRight->isEnabled());

        auto revealed = [&](Side side, const QString& relative) {
            const auto& tab = workspace.tab(side);
            return (workspace.active() == side) && !tab.pending && (tab.location->path == path(tree.filePath(relative))) &&
                (tab.selection.cursor == ".report.txt") && tab.view.showHidden;
        };
        goLeft->click();
        QTRY_VERIFY(revealed(Side::Left, "left/sub"));
        auto* filter = window.findChild<QLineEdit*>("leftFilter");
        QVERIFY(filter);
        filter->setText("does not match");
        QVERIFY(!workspace.tab(Side::Left).filter.empty());
        goLeft->click();
        QTRY_VERIFY(revealed(Side::Left, "left/sub") && workspace.tab(Side::Left).filter.empty());
        goRight->click();
        QTRY_VERIFY(revealed(Side::Right, "right/sub"));
        QCOMPARE(results->model()->rowCount(), 2);
    }

    void discardCancelledReply() {
        QTemporaryDir tree;
        QVERIFY(tree.isValid());
        Session session;
        session.setStart(Side::Left, {path(tree.path())});
        session.setStart(Side::Right, {path(tree.path())});
        Workspace workspace(session);
        local::LocalDirectoryReader reader;
        runtime::QtExecutor listing;
        Navigator navigator(workspace, reader, listing);
        PendingTasks tasks;
        ui::MainWindow window(workspace, navigator, session, nullptr, &tasks);
        window.show();
        window.activateWindow();
        auto* pane = window.findChild<QTableView*>("leftTable");
        QTRY_VERIFY(pane && pane->hasFocus() && workspace.tab(Side::Left).listing && workspace.tab(Side::Right).listing);
        QTest::keyClick(pane, Qt::Key_F2, Qt::ShiftModifier);
        auto* comparison = window.findChild<QDialog*>("directoryComparison");
        QVERIFY(comparison);
        auto* start = comparison->findChild<QPushButton*>("startComparison");
        auto* stop = comparison->findChild<QPushButton*>("stopComparison");
        auto* table = comparison->findChild<QTableView*>("comparisonResults");
        QVERIFY(start && stop && table);
        start->click();
        QCOMPARE(tasks.pending.size(), size_t{1});
        stop->click();
        QVERIFY(tasks.pending[0].second.stop_requested());
        start->click();
        QCOMPARE(tasks.pending.size(), size_t{2});
        tasks.pending[0].first(ComparisonResults{{{"stale", Difference::LeftOnly, ComparedEntry::Visible, ComparedEntry::Missing}}});
        QCOMPARE(table->model()->rowCount(), 0);
        tasks.pending[1].first(ComparisonResults{{{"current", Difference::LeftOnly, ComparedEntry::Visible, ComparedEntry::Missing}}});
        QCOMPARE(table->model()->rowCount(), 1);
        QCOMPARE(table->model()->index(0, 0).data().toString(), QString("current"));
    }
};

QTEST_MAIN(Comparison)
#include "Comparison.moc"

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
