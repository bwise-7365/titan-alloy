// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#include <qdc/local/FileTools.hpp>
#include <qdc/local/LocalCopy.hpp>
#include <qdc/local/LocalDirectoryReader.hpp>
#include <qdc/runtime/QtExecutor.hpp>
#include <qdc/runtime/QtFileTasks.hpp>
#include <qdc/runtime/SessionStore.hpp>
#include <qdc/ui/MainWindow.hpp>
#include <QAction>
#include <QDialog>
#include <QInputDialog>
#include <QLineEdit>
#include <QListWidget>
#include <QMenu>
#include <QMessageBox>
#include <QPlainTextEdit>
#include <QPushButton>
#include <QTableView>
#include <QTemporaryDir>
#include <QtTest>

using std::get;
using std::holds_alternative;
using std::string;

using namespace qdc;
using namespace qdc::app;
namespace {
domain::Path path(const QString& text) { return QFile(text).filesystemFileName().make_preferred(); }

bool put(const QString& name, const QByteArray& data) {
    QFile file(name);
    return file.open(QIODevice::WriteOnly) && (file.write(data) == data.size());
}

QByteArray read(const QString& name) {
    QFile file(name);
    return file.open(QIODevice::ReadOnly) ? file.readAll() : QByteArray{};
}

struct Launcher : ILauncher {
    mutable domain::Path cwd, file, program;
    mutable string last;
    mutable int commands = 0;

    bool open(const domain::Path& item) const override { file = item; return true; }
    bool editor(const domain::Path& executable, const domain::Path& item) const override {
        program = executable;
        file = item;
        return true;
    }
    bool terminal(const domain::Location& directory) const override { cwd = directory.path; return true; }
    bool command(const domain::Location& directory, const string& input) const override {
        cwd = directory.path;
        last = input;
        ++commands;
        return true;
    }
};

struct Trash : ITrash {
    domain::Path target;
    void recycle(const domain::Path& file) const override {
        std::filesystem::rename(file, target / file.filename());
    }
};
}

class LocalFeatures : public QObject {
    Q_OBJECT
private slots:
    void initTestCase() { QStandardPaths::setTestModeEnabled(true); }

    void boundedFilesAndSafeSave() {
        QTemporaryDir tree;
        QVERIFY(tree.isValid());
        const auto target = tree.filePath("item.txt");
        const auto binary = tree.filePath("binary");
        const auto missing = tree.filePath("new.txt");
        QVERIFY(put(target, "before"));
        QVERIFY(put(binary, QByteArray(previewLimit + 10, '\0')));
        local::FileTools local;
        auto peek = local.run(ReadDocument{path(binary)}, {});
        const auto& preview = get<Document>(peek);
        QVERIFY(preview.truncated);
        QCOMPARE(preview.bytes.size(), previewLimit);
        auto edit = local.run(ReadDocument{path(target), false}, {});
        const auto original = get<Document>(edit);
        QVERIFY(put(target, "changed outside QDC"));
        auto blocked = local.run(SaveDocument{original, "proposed"}, {});
        QVERIFY(holds_alternative<string>(blocked));
        QCOMPARE(read(target), QByteArray("changed outside QDC"));
        auto create = get<Document>(local.run(ReadDocument{path(missing), false, true}, {}));
        auto created = local.run(SaveDocument{create, "new contents"}, {});
        QVERIFY(holds_alternative<Document>(created));
        QCOMPARE(read(missing), QByteArray("new contents"));
        QVERIFY(holds_alternative<string>(local.run(SaveDocument{create, "too late"}, {})));
        std::stop_source stop;
        stop.request_stop();
        QVERIFY(holds_alternative<Cancelled>(local.run(SaveDocument{get<Document>(created), "cancel"}, stop.get_token())));
        QCOMPARE(read(missing), QByteArray("new contents"));

        for (const auto& file : QDir(tree.path()).entryList(QDir::Files | QDir::Hidden)) {
            QVERIFY(!file.startsWith(".qdc-"));
        }
    }

    void preferencesRoundTrip() {
        QTemporaryDir tree;
        QVERIFY(tree.isValid());
        runtime::SessionStore store(QDir(tree.path()));
        Session session;
        session.preferences.externalEditor = path(tree.filePath("editor"));
        session.preferences.preferExternalEditor = true;
        session.preferences.commandHistory = {"sample command"};
        session.preferences.shortcuts["View"] = "F11";
        QVERIFY(store.save(session));
        auto options = store.load().session.preferences;
        QVERIFY(options.preferExternalEditor && (options.externalEditor == session.preferences.externalEditor));
        QCOMPARE(options.shortcuts.at("View"), string("F11"));
        QVERIFY(options.commandHistory.empty());
        session.preferences.rememberCommands = true;
        QVERIFY(store.save(session));
        options = store.load().session.preferences;
        QVERIFY(options.rememberCommands);
        QCOMPARE(options.commandHistory.front(), string("sample command"));
    }

    void keyboardWorkflow() {
        QTemporaryDir tree;
        QVERIFY(tree.isValid());
        QVERIFY(QDir(tree.path()).mkpath("left/sub"));
        QVERIFY(QDir(tree.path()).mkdir("right"));
        QVERIFY(QDir(tree.path()).mkdir("trash"));
        QVERIFY(put(tree.filePath("left/sub/report.txt"), "draft"));
        QVERIFY(put(tree.filePath("left/sub/data.bin"), QByteArray("a\0b", 3)));
        QVERIFY(put(tree.filePath("left/.hidden.txt"), "hidden"));
        Session saved;
        using enum Side;
        saved.setStart(Left, {path(tree.filePath("left"))});
        saved.setStart(Right, {path(tree.filePath("right"))});
        saved.preferences.shortcuts["View"] = "F11";
        saved.preferences.externalEditor = path(tree.filePath("example-editor"));
        saved.preferences.commandHistory = {"prior command"};
        Workspace state(saved);
        local::LocalDirectoryReader reader;
        runtime::QtExecutor listing;
        Navigator navigator(state, reader, listing);
        Trash trash;
        trash.target = path(tree.filePath("trash"));
        local::LocalCopy copier(&trash);
        CopyQueue jobs(copier);
        local::FileTools tools;
        runtime::QtFileTasks tasks(tools);
        Launcher launcher;
        ui::MainWindow window(state, navigator, saved, &jobs, &tasks, &launcher);
        window.show();
        window.activateWindow();
        auto* left = window.findChild<QTableView*>("leftTable");
        auto* right = window.findChild<QTableView*>("rightTable");
        QVERIFY(left && right);
        auto focus = [&](QWidget* widget) {
            if (QGuiApplication::platformName() == "offscreen") {
                window.activateWindow();
            }
            widget->setFocus();
            QCoreApplication::processEvents();
        };
        QTRY_VERIFY(left->hasFocus() && !state.tab(Left).pending && !state.tab(Right).pending);
        QCOMPARE(launcher.commands, 0);
        QTest::keyClick(left, Qt::Key_F7, Qt::AltModifier);
        auto* find = window.findChild<QDialog*>("recursiveSearch");
        QVERIFY(find);
        auto* pattern = find->findChild<QLineEdit*>("searchPattern");
        auto* results = find->findChild<QListWidget*>("searchResults");
        pattern->setText("*.txt");
        QTest::keyClick(pattern, Qt::Key_Return);
        QTRY_COMPARE(results->count(), 1);
        QVERIFY(results->item(0)->text().contains("report.txt"));
        QTest::keyClick(results, Qt::Key_Return);
        QTRY_VERIFY((state.tab(Left).selection.cursor == "report.txt") && !state.tab(Left).pending);
        focus(left);
        QTest::keyClick(left, Qt::Key_F11);
        auto* preview = window.findChild<QDialog*>("filePreview");
        QVERIFY(preview);
        auto* previewText = preview->findChild<QPlainTextEdit*>("documentContent");
        QTRY_COMPARE(previewText->toPlainText(), QString("draft"));
        QTest::keyClick(preview, Qt::Key_Escape);
        focus(left);
        QTest::keyClick(left, Qt::Key_F4);
        auto* editor = window.findChild<QDialog*>("fileEditor");
        QVERIFY(editor);
        auto* text = editor->findChild<QPlainTextEdit*>("documentContent");
        QTRY_VERIFY(!text->isReadOnly());
        QTest::keyClick(text, Qt::Key_End);
        QTest::keyClicks(text, " edited");
        QTest::keyClick(text, Qt::Key_S, Qt::ControlModifier);
        QTRY_COMPARE(read(tree.filePath("left/sub/report.txt")), QByteArray("draft edited"));
        QTRY_VERIFY(!text->document()->isModified());
        QTest::keyClick(editor, Qt::Key_Escape);
        focus(left);
        QTRY_VERIFY(!state.tab(Left).pending);
        QTest::keyClick(left, Qt::Key_Return);
        QCOMPARE(launcher.file, path(tree.filePath("left/sub/report.txt")));
        window.findChild<QAction*>("Edit in external program")->trigger();
        QCOMPARE(launcher.program, saved.preferences.externalEditor);
        QTest::keyClick(left, Qt::Key_F9);
        QCOMPARE(launcher.cwd, path(tree.filePath("left/sub")));
        QTest::keyClick(left, Qt::Key_Return, Qt::ControlModifier);
        auto* command = window.findChild<QLineEdit*>("commandInput");
        QVERIFY(command && command->hasFocus());
        QCOMPARE(command->text(), QString("'report.txt'"));
        command->setText("sample");
        QTest::keyClick(command, Qt::Key_Return);
        QCOMPARE(launcher.commands, 1);
        QCOMPARE(launcher.last, string("sample"));
        QTest::keyClick(command, Qt::Key_F8, Qt::AltModifier);
        auto* history = window.findChild<QMenu*>("commandHistory");
        QVERIFY(history && (history->actions().size() == 2));
        history->actions().back()->trigger();
        history->close();
        QCOMPARE(command->text(), QString("prior command"));
        QCOMPARE(launcher.commands, 1);
        focus(left);

        auto acceptTransfer = [&] {
            QTimer::singleShot(0, &window, [] {
                if (auto* d = qobject_cast<QDialog*>(QApplication::activeModalWidget())) {
                    if (auto* submit = d->findChild<QPushButton*>("confirmCopy")) {
                        submit->click();
                    }
                    else {
                        d->reject();
                    }
                }
            });
        };
        acceptTransfer();
        QTest::keyClick(left, Qt::Key_F5);
        focus(left);
        QTRY_COMPARE(right->model()->rowCount(), 2);
        QTRY_VERIFY(!state.tab(Right).pending);
        QVERIFY(put(tree.filePath("left/sub/data.bin"), QByteArray("a\0b", 3)));
        navigator.refresh(Left);
        QTRY_VERIFY(!state.tab(Left).pending);
        QTest::keyClick(left, Qt::Key_Up);
        acceptTransfer();
        QTest::keyClick(left, Qt::Key_F6);
        focus(left);
        QTRY_COMPARE(right->model()->rowCount(), 3);
        QVERIFY(!QFile::exists(tree.filePath("left/sub/data.bin")));
        QTest::keyClick(left, Qt::Key_Tab);
        QVERIFY(right->hasFocus());
        QTest::keyClick(right, Qt::Key_End);
        QTimer::singleShot(0, &window, [] {
            if (auto* box = qobject_cast<QMessageBox*>(QApplication::activeModalWidget())) {
                if (auto* yes = box->button(QMessageBox::Yes)) {
                    yes->click();
                }
                else {
                    box->reject();
                }
            }
        });
        QTest::keyClick(right, Qt::Key_F8);
        focus(right);
        QTRY_COMPARE(read(tree.filePath("trash/report.txt")), QByteArray("draft edited"));
        QTRY_COMPARE(right->model()->rowCount(), 2);
        QTest::keyClick(right, Qt::Key_End);
        QTest::keyClick(right, Qt::Key_F11);
        QTRY_VERIFY(window.findChild<QDialog*>("filePreview"));
        auto* hex = window.findChild<QDialog*>("filePreview")->findChild<QPlainTextEdit*>("documentContent");
        QTRY_VERIFY(hex->toPlainText().contains("61 00 62"));
        QTest::keyClick(hex, Qt::Key_Escape);
        focus(right);
        QTimer::singleShot(0, &window, [] {
            if (auto* input = qobject_cast<QInputDialog*>(QApplication::activeModalWidget())) {
                input->setTextValue("notes.txt");
                input->accept();
            }
        });
        QTest::keyClick(right, Qt::Key_F4, Qt::ShiftModifier);
        QTRY_VERIFY(window.findChild<QDialog*>("fileEditor"));
        auto* newEditor = window.findChild<QDialog*>("fileEditor");
        auto* newText = newEditor->findChild<QPlainTextEdit*>("documentContent");
        QTRY_VERIFY(!newText->isReadOnly());
        QTest::keyClicks(newText, "new note");
        QTest::keyClick(newText, Qt::Key_S, Qt::ControlModifier);
        QTRY_COMPARE(read(tree.filePath("right/notes.txt")), QByteArray("new note"));
        QTRY_VERIFY(!newText->document()->isModified());
    }
};

QTEST_MAIN(LocalFeatures)
#include "LocalFeatures.moc"

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
