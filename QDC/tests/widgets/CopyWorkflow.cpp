// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#include <qdc/local/LocalCopy.hpp>
#include <qdc/local/LocalDirectoryReader.hpp>
#include <qdc/runtime/QtExecutor.hpp>
#include <qdc/ui/MainWindow.hpp>
#include <QCheckBox>
#include <QClipboard>
#include <QDragEnterEvent>
#include <QInputDialog>
#include <QMimeData>
#include <QDialog>
#include <QLineEdit>
#include <QMessageBox>
#include <QPlainTextEdit>
#include <QPushButton>
#include <QTableView>
#include <QTableWidget>
#include <QTemporaryDir>
#include <QtTest>

using std::make_unique;
using std::size_t;
using std::unique_ptr;

using namespace qdc;
using namespace qdc::app;

namespace {
bool put(const QString& name, const QByteArray& data) {
    QFile out(name);
    return out.open(QIODevice::WriteOnly) && (out.write(data) == data.size());
}

QByteArray contents(const QString& name) {
    QFile input(name);
    return input.open(QIODevice::ReadOnly) ? input.readAll() : QByteArray{};
}

struct Browser {
    QTemporaryDir tree;
    Session session;
    local::LocalDirectoryReader reader;
    runtime::QtExecutor executor;
    local::LocalCopy engine;
    CopyQueue queue{engine};
    unique_ptr<Workspace> state;
    unique_ptr<Navigator> nav;
    unique_ptr<ui::MainWindow> window;
    QTableView* left{};
    QTableView* right{};

    QString path(const QString& child) const { return tree.filePath(child); }
    bool open() {
        if (!tree.isValid() || !QDir(tree.path()).mkdir("left") || !QDir(tree.path()).mkdir("right") ||
            !put(path("left/a.txt"), "first") || !put(path("left/b.txt"), "second")) {
            return false;
        }

        session.setStart(Side::Left, domain::localPath(QDir(path("left")).filesystemAbsolutePath()));
        session.setStart(Side::Right, domain::localPath(QDir(path("right")).filesystemAbsolutePath()));
        state = make_unique<Workspace>(session);
        nav = make_unique<Navigator>(*state, reader, executor);
        window = make_unique<ui::MainWindow>(*state, *nav, session, &queue);
        left = window->findChild<QTableView*>("leftTable");
        right = window->findChild<QTableView*>("rightTable");
        window->show();
        window->activateWindow();
        return left && right;
    }
    bool ready() const {
        return left->hasFocus() && state->tab(Side::Left).listing && state->tab(Side::Right).listing &&
               !state->tab(Side::Left).pending && !state->tab(Side::Right).pending;
    }
    bool confirm(bool within, bool accept, int count) {
        bool seen = false;
        QTimer timer;
        timer.setSingleShot(true);
        QObject::connect(&timer, &QTimer::timeout, window.get(), [&] {
            auto* dialog = qobject_cast<QDialog*>(QApplication::activeModalWidget());
            if (!dialog) {
                return;
            }
            auto* target = dialog->findChild<QLineEdit*>("copyDestination");
            auto* items = dialog->findChild<QTableWidget*>("copyNames");
            auto* submit = dialog->findChild<QPushButton*>("confirmCopy");
            auto* verify = dialog->findChild<QCheckBox*>("verifyCopy");
            seen = target && items && submit && verify && verify->isChecked() &&
                   (items->rowCount() == count) &&
                   (QDir(target->text()) == QDir(path(within ? "left" : "right")));
            if (accept && seen) {
                submit->click();
            }
            else {
                dialog->reject();
            }
        });
        timer.start(0);
        QTest::keyClick(left, Qt::Key_F5, within ? Qt::ShiftModifier : Qt::NoModifier);

        if (QGuiApplication::platformName() == "offscreen") {
            window->activateWindow();
        }

        return seen;
    }
    QDialog* conflict() const { return window->findChild<QDialog*>("copyConflict"); }
    bool done() const {
        auto jobs = queue.snapshots();
        return !jobs.empty() && !jobs.back().live();
    }
};

void answerExit(const QString& caption) {
    QTimer::singleShot(0, qApp, [caption] {
        auto* message = qobject_cast<QMessageBox*>(QApplication::activeModalWidget());
        if (!message) {
            return;
        }
        for (auto* button : message->buttons()) {
            if (button->text() == caption) {
                button->click();
                return;
            }
        }
        message->reject();
    });
}
}

class CopyWorkflow : public QObject {
    Q_OBJECT
private slots:
    void initTestCase() {
        QStandardPaths::setTestModeEnabled(true);
    }

    void markedAndWithin() {
        Browser b;
        QVERIFY(b.open());
        QTRY_VERIFY(b.ready());
        QTest::keyClick(b.left, Qt::Key_Down);
        QTest::keyClick(b.left, Qt::Key_Insert);
        QTest::keyClick(b.left, Qt::Key_Space);
        const auto& marks = b.state->tab(Side::Left).selection.marks;
        QCOMPARE(marks.size(), size_t{2});
        QVERIFY(b.confirm(false, false, 2));
        QVERIFY(b.queue.snapshots().empty());
        QCOMPARE(marks.size(), size_t{2});
        QVERIFY(QDir(b.path("right")).isEmpty());
        QTRY_VERIFY(b.ready());
        QVERIFY(b.confirm(false, true, 2));
        QVERIFY(marks.empty());
        QTRY_VERIFY(b.done());
        QCOMPARE(b.queue.snapshots().back().phase, Phase::Completed);
        QCOMPARE(contents(b.path("right/a.txt")), QByteArray("first"));
        QCOMPARE(contents(b.path("right/b.txt")), QByteArray("second"));

        // No watcher in this fixture. The job completion must refresh the destination.
        QTRY_COMPARE(b.right->model()->rowCount(), 3);
        QTRY_VERIFY(b.ready());
        QVERIFY(b.confirm(true, true, 1));
        QTRY_COMPARE(b.left->model()->rowCount(), 4);
        QCOMPARE(contents(b.path("left/Copy of b.txt")), QByteArray("second"));
        QCOMPARE(contents(b.path("left/b.txt")), QByteArray("second"));
        QTRY_VERIFY(b.ready());
        QTest::keyClick(b.left, Qt::Key_V, Qt::AltModifier);
        auto* details = b.window->findChild<QPlainTextEdit*>("copyDetails");
        QVERIFY(details && details->toPlainText().contains("Copy of b.txt"));
    }

    void frozenOperandsAndRename() {
        Browser b;
        QVERIFY(b.open());
        QTRY_VERIFY(b.ready());
        QVERIFY(put(b.path("right/a.txt"), "keep"));
        QTest::keyClick(b.left, Qt::Key_Down);
        QVERIFY(b.confirm(false, true, 1));
        QTRY_VERIFY(b.conflict() && b.conflict()->isVisible());
        QCOMPARE(contents(b.path("right/a.txt")), QByteArray("keep"));
        const auto original = b.state->tab(Side::Left).id;
        b.nav->cloneTab(Side::Left);
        b.nav->closeTab(Side::Left, 0);
        QVERIFY(b.state->tab(Side::Left).id != original);
        b.nav->exchange();
        auto* name = b.conflict()->findChild<QLineEdit*>("conflictName");
        auto* rename = b.conflict()->findChild<QPushButton*>("renameCopy");
        QVERIFY(name && rename);
        name->setText("renamed.txt");
        rename->click();
        QTRY_VERIFY(b.done());
        QCOMPARE(contents(b.path("right/renamed.txt")), QByteArray("first"));
        QCOMPARE(contents(b.path("right/a.txt")), QByteArray("keep"));
        QVERIFY(!QFile::exists(b.path("left/renamed.txt")));
    }

    void shutdownDuringConflict() {
        Browser b;
        QVERIFY(b.open());
        QTRY_VERIFY(b.ready());
        QVERIFY(put(b.path("right/a.txt"), "keep"));
        QTest::keyClick(b.left, Qt::Key_Down);
        QVERIFY(b.confirm(false, true, 1));
        QTRY_VERIFY(b.conflict() && b.conflict()->isVisible());
        answerExit("Return to QDC");
        QVERIFY(!b.window->close());
        QVERIFY(b.window->isVisible() && !b.done());
        answerExit("Cancel jobs and exit");
        QVERIFY(!b.window->close());
        QTRY_VERIFY(!b.window->isVisible());
        QCOMPARE(b.queue.snapshots().front().phase, Phase::Cancelled);
        QCOMPARE(contents(b.path("right/a.txt")), QByteArray("keep"));
    }

    void renameMkdirMoveAndDelete() {
        Browser b;
        QVERIFY(b.open());
        QTRY_VERIFY(b.ready());
        QTest::keyClick(b.left, Qt::Key_Down);
        QTest::keyClick(b.left, Qt::Key_Insert); // Mark a.txt and advance to b.txt.
        auto fill = [](const QString& name) {
            QTimer::singleShot(0, qApp, [name] {
                if (auto* input = qobject_cast<QInputDialog*>(QApplication::activeModalWidget())) {
                    input->setTextValue(name);
                    input->accept();
                }
            });
        };
        auto resume = [&] {
            if (QGuiApplication::platformName() == "offscreen") {
                b.window->activateWindow();
                QCoreApplication::processEvents();
            }
        };
        fill("renamed.txt");
        QTest::keyClick(b.left, Qt::Key_F2);
        resume();
        QTRY_VERIFY(b.done() && b.ready());
        QCOMPARE(contents(b.path("left/renamed.txt")), QByteArray("second"));
        QVERIFY(b.state->tab(Side::Left).selection.marks.contains("a.txt"));

        fill("new folder");
        QTest::keyClick(b.left, Qt::Key_F7);
        resume();
        QTRY_VERIFY(QFileInfo(b.path("left/new folder")).isDir() && b.ready());

        QTimer::singleShot(0, qApp, [] {
            if (auto* dialog = qobject_cast<QDialog*>(QApplication::activeModalWidget())) {
                if (auto* button = dialog->findChild<QPushButton*>("confirmCopy")) {
                    button->click();
                }
                else {
                    dialog->reject();
                }
            }
        });
        QTest::keyClick(b.left, Qt::Key_F6);
        resume();
        QTRY_VERIFY(b.done() && b.ready());
        QCOMPARE(contents(b.path("right/a.txt")), QByteArray("first"));
        QVERIFY(!QFile::exists(b.path("left/a.txt")));
        QTRY_COMPARE(b.right->model()->rowCount(), 2);
        QTRY_VERIFY(b.ready());
        QTest::keyClick(b.left, Qt::Key_Tab);
        QVERIFY(b.right->hasFocus());
        QTest::keyClick(b.right, Qt::Key_End);
        auto answerDelete = [](QMessageBox::StandardButton button) {
            QTimer::singleShot(0, qApp, [button] {
                if (auto* dialog = qobject_cast<QMessageBox*>(QApplication::activeModalWidget())) {
                    if (auto* choice = dialog->button(button)) {
                        choice->click();
                    }
                    else {
                        dialog->reject();
                    }
                }
            });
        };
        answerDelete(QMessageBox::Cancel);
        QTest::keyClick(b.right, Qt::Key_Delete, Qt::ShiftModifier);
        resume();
        QCOMPARE(contents(b.path("right/a.txt")), QByteArray("first"));
        QTRY_VERIFY_WITH_TIMEOUT(b.right->hasFocus(), 1500);
        answerDelete(QMessageBox::Yes);
        QTest::keyClick(b.right, Qt::Key_Delete, Qt::ShiftModifier);
        resume();
        QTRY_COMPARE_WITH_TIMEOUT(b.queue.snapshots().back().operation, Operation::Delete, 2000);
        QTRY_VERIFY_WITH_TIMEOUT(!QFile::exists(b.path("right/a.txt")), 2000);
    }

    void clipboardAndDropUseCopyPlanner() {
        Browser b;
        QVERIFY(b.open());
        QTRY_VERIFY(b.ready());
        auto accept = [] {
            QTimer::singleShot(0, qApp, [] {
                if (auto* dialog = qobject_cast<QDialog*>(QApplication::activeModalWidget())) {
                    if (auto* button = dialog->findChild<QPushButton*>("confirmCopy")) {
                        button->click();
                    }
                }
            });
        };

        // The offscreen clipboard is isolated from the user's system clipboard.
        if (QGuiApplication::platformName() == "offscreen") {
            QTest::keyClick(b.left, Qt::Key_Down);
            QTest::keyClick(b.left, Qt::Key_C, Qt::ControlModifier);
            const auto urls = QApplication::clipboard()->mimeData()->urls();
            QVERIFY((urls.size() == 1) && (QFileInfo(urls.front().toLocalFile()).fileName() == "a.txt"));
            QTest::keyClick(b.left, Qt::Key_Tab);
            accept();
            QTest::keyClick(b.right, Qt::Key_V, Qt::ControlModifier);
            b.window->activateWindow();
            QTRY_VERIFY(b.done() && !b.state->tab(Side::Right).pending);
            QCOMPARE(contents(b.path("right/a.txt")), QByteArray("first"));
            QVERIFY(QFile::exists(b.path("left/a.txt")));
        }

        QMimeData data;
        data.setUrls({QUrl::fromLocalFile(b.path("left/b.txt"))});
        auto* viewport = b.right->viewport();
        const QPoint pos(10, viewport->height() - 20);
#if QT_VERSION >= QT_VERSION_CHECK(6, 12, 0)
        QDragEnterEvent enter(QPointF(pos), Qt::CopyAction, &data, Qt::LeftButton, Qt::NoModifier);
#else
        QDragEnterEvent enter(pos, Qt::CopyAction, &data, Qt::LeftButton, Qt::NoModifier);
#endif
        QApplication::sendEvent(viewport, &enter);
        QVERIFY(enter.isAccepted());
        accept();
        QDropEvent drop(pos, Qt::CopyAction, &data, Qt::LeftButton, Qt::NoModifier);
        QApplication::sendEvent(viewport, &drop);
        QVERIFY(drop.isAccepted());
        QTRY_COMPARE(contents(b.path("right/b.txt")), QByteArray("second"));
        QVERIFY(QFile::exists(b.path("left/b.txt")));
    }

    void refusalGivesItsReason() {
        Browser b;
        QVERIFY(b.open());
        QTRY_VERIFY(b.ready());
        const auto messageAfterCopy = [&b] {
            QString text;
            QTimer::singleShot(0, qApp, [&text] {
                if (auto* message = qobject_cast<QMessageBox*>(QApplication::activeModalWidget())) {
                    text = message->text();
                    message->reject();
                }
                else if (auto* dialog = qobject_cast<QDialog*>(QApplication::activeModalWidget())) {
                    dialog->reject();
                }
            });
            b.window->findChild<QAction*>("Copy")->trigger();
            b.window->activateWindow(); // The offscreen display does not do this by itself.
            return text;
        };

        // The cursor starts on "..", which is not an item to copy.
        QCOMPARE(messageAfterCopy(), QString("Select a file or directory."));
        QTRY_VERIFY(b.ready());
        QTest::keyClick(b.left, Qt::Key_Down);
        QTest::keyClick(b.left, Qt::Key_Space);
        QCOMPARE(b.state->tab(Side::Left).selection.marks.size(), size_t{1});
        b.window->findChild<QLineEdit*>("leftFilter")->setText("b.txt");
        QTRY_VERIFY(b.state->tab(Side::Left).hiddenMarks == 1);
        QVERIFY(messageAfterCopy().startsWith("Some marks are hidden."));
        QVERIFY(b.queue.snapshots().empty());
    }

    void waitForExplicitOverwrite() {
        Browser b;
        QVERIFY(b.open());
        QTRY_VERIFY(b.ready());
        QVERIFY(put(b.path("right/a.txt"), "keep"));
        QTest::keyClick(b.left, Qt::Key_Down);
        QVERIFY(b.confirm(false, true, 1));
        QTRY_VERIFY(b.conflict() && b.conflict()->isVisible());
        answerExit("Wait and exit");
        QVERIFY(!b.window->close());
        auto* button = b.conflict()->findChild<QPushButton*>("overwriteCopy");
        QVERIFY(button);
        button->click();
        QTRY_VERIFY(!b.window->isVisible());
        QCOMPARE(b.queue.snapshots().front().phase, Phase::Completed);
        QCOMPARE(contents(b.path("right/a.txt")), QByteArray("first"));
    }
};

QTEST_MAIN(CopyWorkflow)
#include "CopyWorkflow.moc"

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
