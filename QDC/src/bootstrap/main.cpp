// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#include <qdc/app/Navigator.hpp>
#include <qdc/local/LocalDirectoryReader.hpp>
#include <qdc/local/LocalCopy.hpp>
#include <qdc/local/FileTools.hpp>
#include <qdc/platform/Launcher.hpp>
#include <qdc/runtime/QtFileTasks.hpp>
#include <qdc/platform/DriveMonitor.hpp>
#include <qdc/platform/Trash.hpp>
#include <qdc/runtime/DirectoryWatch.hpp>
#include <qdc/runtime/QtExecutor.hpp>
#include <qdc/runtime/SessionStore.hpp>
#include <qdc/ui/MainWindow.hpp>
#include <QApplication>
#include <QCommandLineParser>
#include <QDir>
#include <QIcon>
#include <QMessageBox>
#include <QStandardPaths>

int main(int argc, char** argv) {
    QApplication application(argc, argv);
    QApplication::setApplicationName("QDC");
    QApplication::setApplicationVersion("0.9.0");
    QApplication::setDesktopFileName("qdc");
    QIcon appIcon;
#ifdef Q_OS_WIN
    // Supply Qt with the hand-aligned frame for each common Windows icon size.
    appIcon.addFile(QStringLiteral(":/qdc/qdc.ico"));
#endif
    if (appIcon.isNull()) {
        appIcon.addFile(QStringLiteral(":/qdc/qdc.png"));
    }
    QApplication::setWindowIcon(appIcon);

    QCommandLineParser parser;
    parser.setApplicationDescription("QDC dual-pane file manager");
    parser.addHelpOption();
    parser.addVersionOption();
    parser.addOption({"left", "Initial left directory", "dir"});
    parser.addOption({"right", "Initial right directory", "dir"});
    parser.process(application);

    const auto config = QStandardPaths::writableLocation(QStandardPaths::AppConfigLocation);
    qdc::runtime::SessionStore store{QDir(config)};
    qdc::runtime::LoadedSession loaded;
    if (!config.isEmpty()) {
        loaded = store.load();
    }
    auto& session = loaded.session;
    auto start = [&](qdc::app::Side side, const QString& option) {
        std::optional<qdc::domain::Location> path;
        if (parser.isSet(option)) {
            path = qdc::domain::localPath(QDir(parser.value(option)).filesystemAbsolutePath());
        }
        session.setStart(side, qdc::domain::localPath(QDir::home().filesystemPath()), path);
    };
    start(qdc::app::Side::Left, "left");
    start(qdc::app::Side::Right, "right");

    qdc::local::LocalDirectoryReader reader;
    qdc::runtime::QtExecutor executor;
    qdc::app::Workspace workspace(session);
    qdc::app::Navigator navigator(workspace, reader, executor);
    qdc::runtime::DirectoryWatch watch(workspace, navigator);
    qdc::platform::Trash trash;
    qdc::local::LocalCopy copier(&trash, &reader);
    qdc::app::CopyQueue copies(copier);
    qdc::local::FileTools fileTools;
    qdc::runtime::QtFileTasks fileTasks(fileTools);
    qdc::platform::Launcher launcher;
    qdc::ui::MainWindow window(workspace, navigator, session, &copies, &fileTasks, &launcher,
                              [&](const auto& settings) { return !config.isEmpty() && store.savePreferences(settings); });
    qdc::platform::DriveMonitor drives([&](const auto& list) { window.setDrives(list); });
    QObject::connect(&application, &QCoreApplication::aboutToQuit, &window, [&] {
        if (config.isEmpty() || !store.save(window.session())) {
            qWarning("Could not save the QDC session");
        }
    });
    window.show();
    if (!loaded.problems.empty()) {
        auto* warning = new QMessageBox(QMessageBox::Warning, QObject::tr("Settings not loaded"),
                                        qdc::runtime::describe(loaded.problems), QMessageBox::Ok, &window);
        warning->setTextFormat(Qt::PlainText);
        warning->setAttribute(Qt::WA_DeleteOnClose);
        warning->open();
    }
    return application.exec();
}

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
