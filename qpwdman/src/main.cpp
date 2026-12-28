// Copyright Ben Paul Wise. All Rights Reserved.
#include <QApplication>

#include "MainWindow.h"
#include "UiTheme.h"

int main(int argc, char* argv[]) {
    QApplication app(argc, argv);

#ifdef Q_OS_WIN
    // Qt's default "windows11" style pads every list row by 12 px (since 6.11 or
    // so); the Vista style keeps rows compact. It ships as a plugin beside the exe,
    // so it can only be found once the QApplication exists.
    QApplication::setStyle(QStringLiteral("windowsvista"));
#endif

    // Identify the app so QSettings has a stable per-user location for preferences.
    QApplication::setOrganizationName("BenPaulWise");
    QApplication::setApplicationName("qpwdman");

    // All colors and the frame/field split live in ui::Theme (src/UiTheme.h),
    // so the palette can be retuned in one place. The menu gutter stays collapsed
    // there too -- none of these menus use icons, so it was dead space.
    app.setStyleSheet(ui::Theme::styleSheet());

    // Optional command-line argument: a .sbc file to open on startup.
    QString initialPath;
    if (argc > 1)
        initialPath = QString::fromLocal8Bit(argv[1]);

    MainWindow window(initialPath);
    window.show();

    return QApplication::exec();
}
// Copyright Ben Paul Wise. All Rights Reserved.
