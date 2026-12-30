#include <qxe/base/Version.hpp>
#include <qxe/gui/MainWindow.hpp>
#include <QApplication>

int main(int argc, char** argv) {
    QApplication application(argc, argv);
    const auto version = qxe::base::version();
    QApplication::setApplicationName("QXE");
    QApplication::setApplicationVersion(QString::fromUtf8(version.data(), qsizetype(version.size())));

    qxe::gui::MainWindow window;
    window.show();
    return application.exec();
}
