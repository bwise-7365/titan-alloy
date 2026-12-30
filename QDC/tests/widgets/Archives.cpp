// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#include <qdc/local/LocalCopy.hpp>
#include <qdc/local/LocalDirectoryReader.hpp>
#include <qdc/runtime/DirectoryWatch.hpp>
#include <qdc/runtime/QtExecutor.hpp>
#include <qdc/ui/MainWindow.hpp>
#include <archive.h>
#include <archive_entry.h>
#include <QAction>
#include <QDialog>
#include <QFile>
#include <QLineEdit>
#include <QPushButton>
#include <QTableView>
#include <QTemporaryDir>
#include <QtTest>
#include <algorithm>

using std::holds_alternative;
using std::size_t;

using namespace qdc;
namespace {
enum class Format { Zip, Tar, GzipTar };
struct Record {
    const char* name;
    QByteArray data;
    enum { File, Folder, Link } type = File;
};

bool writeArchive(const domain::Path& name, Format format, std::initializer_list<Record> records) {
    const std::unique_ptr<archive, decltype(&archive_write_free)> out(archive_write_new(), archive_write_free);

    if (!out) {
        return false;
    }

    if (format == Format::Zip) {
        if ((archive_write_set_format_zip(out.get()) != ARCHIVE_OK) ||
            (archive_write_set_format_option(out.get(), "zip", "hdrcharset", "UTF-8") != ARCHIVE_OK) ||
            (archive_write_zip_set_compression_deflate(out.get()) != ARCHIVE_OK)) {
            return false;
        }
    }
    else {
        if (archive_write_set_format_pax_restricted(out.get()) != ARCHIVE_OK) {
            return false;
        }
        if ((format == Format::GzipTar) && (archive_write_add_filter_gzip(out.get()) != ARCHIVE_OK)) {
            return false;
        }
    }
#ifdef _WIN32

    if (archive_write_open_filename_w(out.get(), name.c_str()) != ARCHIVE_OK)
#else
    if (archive_write_open_filename(out.get(), name.c_str()) != ARCHIVE_OK)
#endif
        return false;
    for (const auto& record : records) {
        const std::unique_ptr<archive_entry, decltype(&archive_entry_free)> entry(archive_entry_new(), archive_entry_free);
        archive_entry_set_pathname_utf8(entry.get(), record.name);
        archive_entry_set_perm(entry.get(), 0644);
        if (record.type == Record::Link) {
            archive_entry_set_filetype(entry.get(), AE_IFLNK);
            archive_entry_set_symlink(entry.get(), "ignored/target");
        }
        else {
            archive_entry_set_filetype(entry.get(), record.type == Record::Folder ? AE_IFDIR : AE_IFREG);
        }
        archive_entry_set_size(entry.get(), record.data.size());
        if (archive_write_header(out.get(), entry.get()) != ARCHIVE_OK) {
            qWarning() << archive_error_string(out.get());
            return false;
        }
        if (!record.data.isEmpty() &&
            (archive_write_data(out.get(), record.data.data(), record.data.size()) != record.data.size())) {
            return false;
        }
    }

    return archive_write_close(out.get()) == ARCHIVE_OK;
}

domain::Path path(const QString& name) {
    return QFile(name).filesystemFileName().make_preferred();
}

domain::Location openArchive(const local::LocalDirectoryReader& reader, const QString& name) {
    const auto file = path(name);
    auto listing = reader.list({file.parent_path()}, {});
    const auto& entries = std::get<domain::Listing>(listing);
    const auto entry = std::ranges::find(entries, file.filename(), &domain::Entry::name);

    if ((entry == entries.end()) || !entry->stamp) {
        throw std::runtime_error("Fixture archive is missing");
    }

    return {file, domain::ArchivePosition{{}, entry->stamp}};
}

QByteArray contents(const QString& name) {
    QFile input(name);
    return input.open(QIODevice::ReadOnly) ? input.readAll() : QByteArray{};
}

struct Control : app::CopyControl {
    bool stopped = false;
    bool readBack = false;
    bool cancelAtVerification = false;
    int conflicts = 0;
    bool checkpoint() override { return !stopped; }
    void progress(const app::Progress& status) override {
        if (status.verification) {
            readBack = true;
            stopped = cancelAtVerification;
        }
    }
    app::Answer decide(const app::Conflict&) override {
        ++conflicts;
        return {app::Choice::Overwrite, {}, false};
    }
};

struct Launcher : app::ILauncher {
    mutable int opened = 0;
    bool open(const domain::Path&) const override { ++opened; return true; }
    bool editor(const domain::Path&, const domain::Path&) const override { return false; }
    bool terminal(const domain::Location&) const override { return false; }
    bool command(const domain::Location&, const std::string&) const override { return false; }
};
}

class Archives : public QObject {
    Q_OBJECT
private slots:
    void formats_data() {
        QTest::addColumn<QString>("suffix");
        QTest::addColumn<int>("format");
        QTest::newRow("zip-deflate") << QString(".ZIP") << int(Format::Zip);
        QTest::newRow("tar") << QString(".tar") << int(Format::Tar);
        QTest::newRow("tgz") << QString(".tgz") << int(Format::GzipTar);
        QTest::newRow("tar-gz") << QString(".tar.gz") << int(Format::GzipTar);
    }

    void formats() {
        QFETCH(QString, suffix);
        QFETCH(int, format);
        QTemporaryDir fixture;
        QVERIFY(fixture.isValid());
        const auto file = fixture.filePath("source/資料" + suffix);
        const QByteArray payload(300000, 'Q');
        QVERIFY(QDir(fixture.path()).mkdir("source"));
        QVERIFY(QDir(fixture.path()).mkdir("target"));
        QVERIFY(writeArchive(path(file), static_cast<Format>(format), {
            {"tree/z.bin", payload}, {"top.txt", "top"}, {"tree/a.txt", "nested"},
            {"tree/empty/", {}, Record::Folder}, {"tree/.config", "hidden"}, {"tree/zero", {}},
            {"tree/資料.txt", "unicode member"}, {"link", {}, Record::Link}
        }));
        local::LocalDirectoryReader reader;
        const auto root = openArchive(reader, file);
        QVERIFY(domain::supportedArchive(root.path));
        auto result = reader.list(root, {});
        if (const auto* error = std::get_if<app::FileError>(&result)) {
            QFAIL(error->detail.c_str());
        }
        const auto& entries = std::get<domain::Listing>(result);
        QCOMPARE(entries.size(), size_t{2});
        const auto folder = root.child("tree");
        QCOMPARE(std::get<domain::Listing>(reader.list(folder, {})).size(), size_t{6});
        QVERIFY(folder.parent() == root);
        QVERIFY(root.parent()->childToward(folder) == root.path.filename());

        const auto original = contents(file);
        app::CopyPlan plan{app::TabId{1}, root, {path(fixture.filePath("target"))},
                           {{"tree", "renamed tree", {}}, {"top.txt", "top.txt", {}}}};
        plan.action = app::CopyAction{.verify = false};
        Control control;
        local::LocalCopy copier(nullptr, &reader);
        const auto report = copier.run(plan, control);
        for (const auto& item : report.items) {
            if (item.result == app::Result::Failed) {
                qWarning() << QString::fromStdString(item.detail);
            }
        }
        QCOMPARE(report.phase(), app::Phase::Completed);
        QVERIFY(control.readBack);
        QCOMPARE(contents(fixture.filePath("target/renamed tree/z.bin")), payload);
        QCOMPARE(contents(fixture.filePath("target/renamed tree/.config")), QByteArray("hidden"));
        QCOMPARE(contents(fixture.filePath("target/renamed tree/a.txt")), QByteArray("nested"));
        QCOMPARE(contents(fixture.filePath("target/renamed tree/資料.txt")), QByteArray("unicode member"));
        QVERIFY(QFileInfo(fixture.filePath("target/renamed tree/empty")).isDir());
        QCOMPARE(QFileInfo(fixture.filePath("target/renamed tree/zero")).size(), qint64{0});
        QCOMPARE(contents(file), original);
        Control cancel;
        cancel.cancelAtVerification = true;
        plan.items.erase(plan.items.begin());
        QCOMPARE(copier.run(plan, cancel).phase(), app::Phase::Cancelled);
        QVERIFY(cancel.readBack);
        QCOMPARE(cancel.conflicts, 1);
        QCOMPARE(contents(fixture.filePath("target/top.txt")), QByteArray("top"));
        QVERIFY(QDir(fixture.filePath("target")).entryList({".qdc-*"}, QDir::Files | QDir::Hidden).isEmpty());
    }

    void creation_data() { formats_data(); }

    void creation() {
        QFETCH(QString, suffix);
        QTemporaryDir fixture;
        QVERIFY(fixture.isValid());
        const auto input = fixture.filePath("source");
        const auto target = fixture.filePath("output");
        const auto extract = fixture.filePath("extract");
        const QByteArray payload(300000, 'Z');
        QVERIFY(QDir().mkpath(input + "/tree/empty"));
        QVERIFY(QDir().mkdir(target));
        QVERIFY(QDir().mkdir(extract));
        const auto writeFile = [&](const QString& name, const QByteArray& bytes) {
            QFile out(input + name);
            return out.open(QIODevice::WriteOnly) && (out.write(bytes) == bytes.size());
        };
        QVERIFY(writeFile("/tree/資料.txt", payload));
        QVERIFY(writeFile("/tree/.hidden", "hidden"));
        QVERIFY(writeFile("/empty", {}));

        local::LocalDirectoryReader reader;
        const domain::Location source{path(input)};
        app::CopyPlan plan{app::TabId{1}, source, {path(target)}, {}};
        plan.action = app::CreateArchiveAction{path("bundle" + suffix)};
        auto listing = reader.list(source, {});
        for (const auto& item : std::get<domain::Listing>(listing)) {
            plan.items.push_back({item.name, item.name, item.stamp});
        }
        local::LocalCopy copier(nullptr, &reader);
        Control control;
        const auto report = copier.run(plan, control);
        for (const auto& item : report.items) {
            if (item.result == app::Result::Failed) {
                qWarning() << QString::fromStdString(item.detail);
            }
        }
        QCOMPARE(report.phase(), app::Phase::Completed);
        QVERIFY(control.readBack);
        const auto bundle = target + "/bundle" + suffix;
        const auto original = contents(bundle);
        QVERIFY(!original.isEmpty());

        const auto root = openArchive(reader, bundle);
        const app::CopyPlan unpack{app::TabId{2}, root, {path(extract)}, {{"tree", "tree", {}}, {"empty", "empty", {}}}};
        Control unpackControl;
        QCOMPARE(copier.run(unpack, unpackControl).phase(), app::Phase::Completed);
        QCOMPARE(contents(extract + "/tree/資料.txt"), payload);
        QCOMPARE(contents(extract + "/tree/.hidden"), QByteArray("hidden"));
        QVERIFY(QFileInfo(extract + "/tree/empty").isDir());
        QCOMPARE(QFileInfo(extract + "/empty").size(), qint64{0});

        Control cancel;
        cancel.cancelAtVerification = true;
        QCOMPARE(copier.run(plan, cancel).phase(), app::Phase::Cancelled);
        QCOMPARE(cancel.conflicts, 1);
        QCOMPARE(contents(bundle), original);
        QVERIFY(QDir(target).entryList({".qdc-*"}, QDir::Files | QDir::Hidden).isEmpty());

        plan.destination.path = path(input + "/tree/empty");
        Control recursive;
        QCOMPARE(copier.run(plan, recursive).phase(), app::Phase::Failed);
        QVERIFY(QDir(input + "/tree/empty").isEmpty());
    }

    void createFromPane() {
        QTemporaryDir fixture;
        QVERIFY(fixture.isValid());
        QVERIFY(QDir().mkdir(fixture.filePath("left")));
        QVERIFY(QDir().mkdir(fixture.filePath("right")));
        QFile input(fixture.filePath("left/document.txt"));
        QVERIFY(input.open(QIODevice::WriteOnly));
        QCOMPARE(input.write("pack me"), qint64{7});
        input.close();

        using enum app::Side;
        app::Session session;
        session.setStart(Left, {path(fixture.filePath("left"))});
        session.setStart(Right, {path(fixture.filePath("right"))});
        app::Workspace workspace(session);
        local::LocalDirectoryReader reader;
        runtime::QtExecutor executor;
        app::Navigator navigator(workspace, reader, executor);
        local::LocalCopy copy(nullptr, &reader);
        app::CopyQueue queue(copy);
        ui::MainWindow window(workspace, navigator, session, &queue);
        window.show();
        window.activateWindow();
        auto* left = window.findChild<QTableView*>("leftTable");
        QTRY_VERIFY(left && left->hasFocus() && workspace.tab(Left).listing && workspace.tab(Right).listing);
        QTest::keyClick(left, Qt::Key_End);
        QTimer::singleShot(0, &window, [&] {
            if (auto* dialog = qobject_cast<QDialog*>(QApplication::activeModalWidget())) {
                auto* destination = dialog->findChild<QLineEdit*>("archiveDestination");
                auto* create = dialog->findChild<QPushButton*>("confirmArchive");
                if (destination && create) {
                    destination->setText(fixture.filePath("right/release.tgz"));
                    create->click();
                }
                else {
                    dialog->reject();
                }
            }
        });
        QTest::keyClick(left, Qt::Key_F5, Qt::AltModifier);
        QTRY_VERIFY(QFileInfo::exists(fixture.filePath("right/release.tgz")));
        QCOMPARE(contents(input.fileName()), QByteArray("pack me"));
        QVERIFY(holds_alternative<domain::Listing>(reader.list(
            openArchive(reader, fixture.filePath("right/release.tgz")), {})));
    }

    void emptyAndInvalidArchives() {
        QTemporaryDir fixture;
        QVERIFY(fixture.isValid());
        local::LocalDirectoryReader reader;

        for (const auto& [name, format] : {std::pair{"empty.zip", Format::Zip},
                                           {"empty.tar", Format::Tar}, {"empty.tgz", Format::GzipTar}}) {
            const auto file = fixture.filePath(name);
            QVERIFY(writeArchive(path(file), format, {}));
            const auto result = reader.list(openArchive(reader, file), {});
            if (const auto* error = std::get_if<app::FileError>(&result)) {
                QFAIL(error->detail.c_str());
            }
            QVERIFY(std::get<domain::Listing>(result).empty());
        }

        const auto invalid = fixture.filePath("invalid.zip");
        QFile output(invalid);
        QVERIFY(output.open(QIODevice::WriteOnly));
        QCOMPARE(output.write("invalid"), qint64{7});
        output.close();
        QVERIFY(holds_alternative<app::FileError>(reader.list(openArchive(reader, invalid), {})));
    }

    void unsafeAndStaleMembers() {
        QTemporaryDir fixture;
        QVERIFY(fixture.isValid());
        QVERIFY(QDir(fixture.path()).mkdir("target"));
        const auto file = fixture.filePath("unsafe.tar");
        local::LocalDirectoryReader reader;
        for (auto hostile : {"../escape", "/rooted", "C:/device", "tree/../escape"}) {
            QVERIFY(writeArchive(path(file), Format::Tar, {{hostile, "bad"}}));
            auto result = reader.list(openArchive(reader, file), {});
            QVERIFY(holds_alternative<app::FileError>(result));
        }
        QVERIFY(writeArchive(path(file), Format::Tar, {{"twice", "1"}, {"twice", "2"}}));
        QVERIFY(holds_alternative<app::FileError>(reader.list(openArchive(reader, file), {})));

        QVERIFY(writeArchive(path(file), Format::Tar, {{"safe", "old"}}));
        const auto root = openArchive(reader, file);
        QVERIFY(holds_alternative<domain::Listing>(reader.list(root, {})));
        QFile output(file);
        QVERIFY(output.open(QIODevice::Append));
        QCOMPARE(output.write("changed"), qint64{7});
        output.close();
        QVERIFY(holds_alternative<app::FileError>(reader.list(root, {})));
        local::LocalCopy copier(nullptr, &reader);
        Control control;
        const app::CopyPlan plan{app::TabId{1}, root, {path(fixture.filePath("target"))}, {{"safe", "safe", {}}}};
        QCOMPARE(copier.run(plan, control).phase(), app::Phase::Failed);
        QVERIFY(QDir(fixture.filePath("target")).isEmpty());
    }

    void upFromDeletedArchive() {
        QTemporaryDir fixture;
        QVERIFY(fixture.isValid());
        QVERIFY(QDir(fixture.path()).mkpath("a/b"));
        const auto inner = fixture.filePath("inner.zip");
        const auto outer = fixture.filePath("a/b/outer.zip");
        const domain::Location folder{path(fixture.filePath("a/b"))};
        QVERIFY(writeArchive(path(inner), Format::Zip, {{"tree/deep/page.txt", "text"}}));
        QVERIFY(writeArchive(path(outer), Format::Zip, {{"docs/inner.zip", contents(inner)}}));
        local::LocalDirectoryReader reader;
        runtime::QtExecutor executor;
        app::Workspace workspace;
        app::Navigator navigator(workspace, reader, executor);
        const auto& tab = workspace.tab(app::Side::Left);

        // Start two folders deep in an archive that is itself inside an archive.
        auto place = openArchive(reader, outer);
        place.archive->containers.push_back(path("docs/inner.zip"));
        place.archive->directory = path("tree/deep");
        navigator.open(app::Side::Left, place);
        QTRY_VERIFY(tab.location == place);
        QVERIFY(QFile::remove(outer));
        navigator.up(app::Side::Left);
        QTRY_VERIFY(!tab.pending);
        QVERIFY((tab.location == folder) && !tab.error);
    }

    void watchedArchiveIsDeleted() {
        QTemporaryDir fixture;
        QVERIFY(fixture.isValid());
        const QDir root(fixture.path());
        const auto file = fixture.filePath("a/b/books.zip");
        const domain::Location above{path(fixture.filePath("a"))};
        const domain::Location folder{path(fixture.filePath("a/b"))};
        const auto makeArchive = [&] {
            root.mkpath("a/b");
            return writeArchive(path(file), Format::Zip, {{"tree/deep/page.txt", "text"}});
        };
        local::LocalDirectoryReader reader;
        runtime::QtExecutor executor;
        app::Workspace workspace;
        app::Navigator navigator(workspace, reader, executor);
        runtime::DirectoryWatch monitor(workspace, navigator);
        const auto& tab = workspace.tab(app::Side::Left);

        QVERIFY(makeArchive());
        auto place = openArchive(reader, file).child("tree").child("deep");
        navigator.open(app::Side::Left, place);
        QTRY_VERIFY(tab.location == place);

        // Other changes beside the archive do not read it again.
        const auto generation = tab.generation;
        QVERIFY(root.mkdir("a/b/other"));
        QTest::qWait(600);
        QCOMPARE(tab.generation, generation);
        QVERIFY(QFile::remove(file));
        QTRY_VERIFY_WITH_TIMEOUT(tab.location == folder, 6000);
        QVERIFY(!tab.error && !tab.pending);

        // The folder that holds the archive is deleted too.
        QVERIFY(makeArchive());
        place = openArchive(reader, file).child("tree").child("deep");
        navigator.open(app::Side::Left, place);
        QTRY_VERIFY(tab.location == place);
        QVERIFY(QDir(fixture.filePath("a/b")).removeRecursively());
        QTRY_VERIFY_WITH_TIMEOUT(tab.location == above, 6000);
        QVERIFY(!tab.error && !tab.pending);
    }

    void nestedPaneWorkflow() {
        QTemporaryDir fixture;
        QVERIFY(fixture.isValid());
        QVERIFY(QDir().mkdir(fixture.filePath("left")));
        QVERIFY(QDir().mkdir(fixture.filePath("right")));
        const auto deepest = fixture.filePath("deep.tar");
        const auto inner = fixture.filePath("inner.tgz");
        const auto outer = fixture.filePath("left/outer.zip");
        QVERIFY(writeArchive(path(deepest), Format::Tar, {{"docs/page.txt", "nested archive text"}}));
        QVERIFY(writeArchive(path(inner), Format::GzipTar, {{"deep.tar", contents(deepest)}}));
        QVERIFY(writeArchive(path(outer), Format::Zip, {{"boxes/inner.tgz", contents(inner)},
                                                       {"broken.zip", "invalid"}}));
        const auto original = contents(outer);

        using enum app::Side;
        app::Session session;
        session.setStart(Left, {path(fixture.filePath("left"))});
        session.setStart(Right, {path(fixture.filePath("right"))});
        app::Workspace workspace(session);
        local::LocalDirectoryReader reader;
        runtime::QtExecutor executor;
        app::Navigator navigator(workspace, reader, executor);
        local::LocalCopy copy(nullptr, &reader);
        app::CopyQueue queue(copy);
        Launcher launch;
        ui::MainWindow window(workspace, navigator, session, &queue, nullptr, &launch);
        window.show();
        window.activateWindow();
        auto* left = window.findChild<QTableView*>("leftTable");
        QTRY_VERIFY(left && left->hasFocus() && workspace.tab(Left).listing && workspace.tab(Right).listing);
        const auto tab = workspace.tab(Left).id;
        const auto enterLast = [&] {
            QTest::keyClick(left, Qt::Key_End);
            QTest::keyClick(left, Qt::Key_Return);
        };
        const auto location = [&] { return *workspace.tab(Left).location; };
        enterLast();
        QTRY_VERIFY(location().archive && !workspace.tab(Left).pending);
        const auto root = location();
        auto malformed = root;
        malformed.archive->containers.push_back("broken.zip");
        QVERIFY(holds_alternative<app::FileError>(reader.list(malformed, {})));
        auto tooDeep = root;
        tooDeep.archive->containers.assign(4, "inner.tgz");
        const auto limit = reader.list(tooDeep, {});
        QVERIFY(holds_alternative<app::FileError>(limit));
        QVERIFY(QString::fromStdString(std::get<app::FileError>(limit).detail).contains("four archive layers"));

        QTest::keyClick(left, Qt::Key_Home);
        QTest::keyClick(left, Qt::Key_Down);
        QTest::keyClick(left, Qt::Key_Return);
        QTRY_VERIFY(location().archive->directory == "boxes");
        const auto boxes = location();
        enterLast();
        QTRY_COMPARE(location().archive->containers.size(), size_t{1});
        const auto middle = location();
        QVERIFY(middle.parent() == boxes);
        enterLast();
        QTRY_COMPARE(location().archive->containers.size(), size_t{2});
        QCOMPARE(workspace.tab(Left).id, tab);
        const auto deep = location();
        QVERIFY(middle.childToward(deep) == "deep.tar");
        QCOMPARE(launch.opened, 0);
        QTest::keyClick(left, Qt::Key_End);
        QTimer::singleShot(0, &window, [] {
            if (auto* dialog = qobject_cast<QDialog*>(QApplication::activeModalWidget())) {
                if (auto* submit = dialog->findChild<QPushButton*>("confirmCopy")) {
                    submit->click();
                }
                else {
                    dialog->reject();
                }
            }
        });
        QTest::keyClick(left, Qt::Key_F5);
        QTRY_COMPARE(contents(fixture.filePath("right/docs/page.txt")), QByteArray("nested archive text"));
        QCOMPARE(contents(outer), original);
        if (QGuiApplication::platformName() == "offscreen") {
            window.activateWindow();
            QCoreApplication::processEvents();
        }
        QTRY_VERIFY(left->hasFocus());
        QTest::keyClick(left, Qt::Key_Backspace);
        QTRY_VERIFY(location() == middle);
        QVERIFY(workspace.tab(Left).selection.cursor == "deep.tar");
        QTest::keyClick(left, Qt::Key_Backspace);
        QTRY_VERIFY(location() == boxes);
        QVERIFY(workspace.tab(Left).selection.cursor == "inner.tgz");
        QTest::keyClick(left, Qt::Key_Backspace);
        QTRY_VERIFY(location() == root);
        QTest::keyClick(left, Qt::Key_Backspace);
        QTRY_VERIFY(location().local());
        QVERIFY(workspace.tab(Left).selection.cursor == "outer.zip");
        QFile changed(outer);
        QVERIFY(changed.open(QIODevice::Append));
        QCOMPARE(changed.write("changed"), qint64{7});
        changed.close();
        QVERIFY(holds_alternative<app::FileError>(reader.list(deep, {})));
    }

    void paneWorkflow() {
        QTemporaryDir fixture;
        QVERIFY(fixture.isValid());
        QVERIFY(QDir(fixture.path()).mkdir("left"));
        QVERIFY(QDir(fixture.path()).mkdir("right"));
        QVERIFY(writeArchive(path(fixture.filePath("left/books.zip")), Format::Zip,
                             {{"docs/page.txt", "archive text"}}));
        using enum app::Side;
        app::Session session;
        session.setStart(Left, {path(fixture.filePath("left"))});
        session.setStart(Right, {path(fixture.filePath("right"))});
        app::Workspace workspace(session);
        local::LocalDirectoryReader reader;
        runtime::QtExecutor executor;
        app::Navigator navigator(workspace, reader, executor);
        local::LocalCopy copy(nullptr, &reader);
        app::CopyQueue queue(copy);
        Launcher launch;
        ui::MainWindow window(workspace, navigator, session, &queue, nullptr, &launch);
        window.show();
        window.activateWindow();
        auto* left = window.findChild<QTableView*>("leftTable");
        auto* right = window.findChild<QTableView*>("rightTable");
        QTRY_VERIFY(left && right && left->hasFocus() && workspace.tab(Left).listing && workspace.tab(Right).listing);
        auto* viewport = left->viewport();
        const auto position = left->visualRect(left->model()->index(1, 0)).center();
        QTest::mouseClick(viewport, Qt::LeftButton, {}, position);
        const auto id = workspace.tab(Left).id;
        QTest::mouseDClick(viewport, Qt::LeftButton, {}, position);
        QTRY_VERIFY(workspace.tab(Left).location->archive && !workspace.tab(Left).pending);
        QCOMPARE(workspace.tab(Left).id, id);
        QCOMPARE(launch.opened, 0);
        QVERIFY(!window.findChild<QAction*>("Rename in place")->isEnabled());
        QVERIFY(!window.findChild<QAction*>("Paste files")->isEnabled());
        QVERIFY(!window.findChild<QAction*>("Terminal")->isEnabled());
        QTest::keyClick(left, Qt::Key_End);
        QTest::keyClick(left, Qt::Key_Return);
        QTRY_VERIFY(workspace.tab(Left).location->archive->directory == "docs");
        QTest::keyClick(left, Qt::Key_Backspace);
        QTRY_VERIFY(workspace.tab(Left).location->archive->directory.empty());
        QVERIFY(workspace.tab(Left).selection.cursor == "docs");
        QTimer::singleShot(0, &window, [] {
            if (auto* dialog = qobject_cast<QDialog*>(QApplication::activeModalWidget())) {
                if (auto* submit = dialog->findChild<QPushButton*>("confirmCopy")) {
                    submit->click();
                }
                else {
                    dialog->reject();
                }
            }
        });
        QTest::keyClick(left, Qt::Key_F5);
        QTRY_COMPARE(contents(fixture.filePath("right/docs/page.txt")), QByteArray("archive text"));
        QTRY_COMPARE(right->model()->rowCount(), 2);

        if (QGuiApplication::platformName() == "offscreen") {
            window.activateWindow();
            QCoreApplication::processEvents();
        }

        QTRY_VERIFY(left->hasFocus());
        QTest::keyClick(left, Qt::Key_Backspace);
        QTRY_VERIFY(workspace.tab(Left).location->local());
        QVERIFY(workspace.tab(Left).selection.cursor == "books.zip");
        QCOMPARE(launch.opened, 0);
    }
};

QTEST_MAIN(Archives)
#include "Archives.moc"

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
