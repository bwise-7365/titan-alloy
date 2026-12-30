#include <qxe/gui/MainWindow.hpp>
#include <qxe/app/About.hpp>
#include <qxe/gui/EditorWidget.hpp>
#include <QMenuBar>
#include <QMessageBox>
#include <Qsci/qsciglobal.h>

namespace qxe::gui {
MainWindow::MainWindow(QWidget* parent) : QMainWindow(parent), editor_(new EditorWidget(this)) {
    setWindowTitle(tr("QXE"));
    setCentralWidget(editor_);
    resize(1000, 700);

    auto* file = menuBar()->addMenu(tr("&File"));
    auto* quit = file->addAction(tr("E&xit"), this, &QWidget::close);
    quit->setShortcut(QKeySequence::Quit);

    auto* help = menuBar()->addMenu(tr("&Help"));
    help->addAction(tr("&About QXE"), this, &MainWindow::showAbout);
}

void MainWindow::showAbout() {
    auto report = QString::fromStdString(app::versionReport("QXE"));
    report += QStringLiteral("QScintilla %1\nQt %2\n").arg(QLatin1String(QSCINTILLA_VERSION_STR), QLatin1String(qVersion()));
    QMessageBox::about(this, tr("About QXE"), report);
}
} // namespace qxe::gui
