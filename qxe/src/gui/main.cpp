#include <qxe/base/Version.hpp>
#include <qxe/gui/Convert.hpp>
#include <qxe/gui/Dialogs.hpp>
#include <qxe/gui/MainWindow.hpp>
#include <QApplication>
#include <QIcon>

int main(int argc, char** argv) {
    QApplication application(argc, argv);
    QApplication::setApplicationName("QXE");
    QApplication::setApplicationVersion(qxe::gui::toQt(qxe::base::version()));

    QIcon icon;
    icon.addFile(QStringLiteral(":/qxe.png"));
    icon.addFile(QStringLiteral(":/qxe-48.png"));
    icon.addFile(QStringLiteral(":/qxe-256.png"));
    QApplication::setWindowIcon(icon);

    qxe::gui::Dialogs dialogs;
    qxe::gui::Settings settings;
    qxe::gui::MainWindow window(dialogs, settings);
    window.show();
    window.recover();

    for (const auto& name : QApplication::arguments().mid(1)) {
        window.openFile(qxe::gui::toPath(name));
    }

    return QApplication::exec();
}
