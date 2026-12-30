#include <qxe/gui/Dialogs.hpp>
#include <qxe/gui/Convert.hpp>
#include <qxe/gui/SettingsDialog.hpp>
#include <QCoreApplication>
#include <QFileDialog>
#include <QGuiApplication>
#include <QMessageBox>
#include <QPrintDialog>
#include <QPushButton>

namespace qxe::gui {
namespace {
QString tr(const char* text) {
    return QCoreApplication::translate("Dialogs", text);
}

QString documents() {
    return tr("XML files (*.xml *.xsd *.xsl *.xslt *.rng *.dtd *.svg *.xhtml *.html *.rss *.kml *.gpx)") + ";;" +
           tr("All files (*)");
}
}

std::vector<base::Path> Dialogs::filesToOpen(QWidget* parent, const base::Path& near) {
    std::vector<base::Path> paths;

    for (const auto& name : QFileDialog::getOpenFileNames(parent, tr("Open"), toQt(near), documents())) {
        paths.push_back(toPath(name));
    }

    return paths;
}

base::Path Dialogs::fileToSave(QWidget* parent, const base::Path& suggested) {
    return toPath(QFileDialog::getSaveFileName(parent, tr("Save As"), toQt(suggested), documents()));
}

base::Path Dialogs::grammar(QWidget* parent, const base::Path& near) {
    return toPath(QFileDialog::getOpenFileName(parent, tr("Validate Against"), toQt(near),
                                               tr("Schemas (*.xsd *.rng *.dtd)")));
}

base::Path Dialogs::dtd(QWidget* parent, const base::Path& near) {
    return toPath(QFileDialog::getOpenFileName(parent, tr("Convert DTD to Schema"), toQt(near),
                                               tr("DTDs (*.dtd)") + ";;" + tr("All files (*)")));
}

base::Path Dialogs::stylesheet(QWidget* parent, const base::Path& near) {
    return toPath(QFileDialog::getOpenFileName(parent, tr("Transform With"), toQt(near),
                                               tr("Stylesheets (*.xsl *.xslt)") + ";;" + tr("All files (*)")));
}

base::Path Dialogs::rules(QWidget* parent, const base::Path& near) {
    return toPath(QFileDialog::getOpenFileName(parent, tr("Choose Style Rules"), toQt(near),
                                               tr("Rule files (*.xml)") + ";;" + tr("All files (*)")));
}

Dialogs::Unsaved Dialogs::unsaved(QWidget* parent, const QString& name) {
    const auto answer = QMessageBox::warning(parent, tr("QXE"), tr("Save the changes to %1?").arg(name),
                                             QMessageBox::Save | QMessageBox::Discard | QMessageBox::Cancel);
    return (answer == QMessageBox::Save)      ? Unsaved::Save
           : (answer == QMessageBox::Discard) ? Unsaved::Discard
                                              : Unsaved::Cancel;
}

Dialogs::Unfinished Dialogs::unfinished(QWidget* parent, const QStringList& names) {
    constexpr qsizetype most = 15;
    auto list = names.mid(0, most).join(QLatin1Char('\n'));

    if (names.size() > most) {
        list += tr("\nand %1 more").arg(names.size() - most);
    }

    QMessageBox box(QMessageBox::Question, tr("QXE"),
                    tr("QXE did not close properly. It has kept unsaved changes to:\n\n%1").arg(list),
                    QMessageBox::NoButton, parent);
    box.setTextFormat(Qt::PlainText);
    const auto* restore = box.addButton(tr("Restore"), QMessageBox::AcceptRole);
    const auto* discard = box.addButton(tr("Discard"), QMessageBox::DestructiveRole);
    // Also for Escape. Nothing is lost by accident.
    box.setEscapeButton(box.addButton(tr("Ask Later"), QMessageBox::RejectRole));
    box.exec();
    return (box.clickedButton() == restore)   ? Unfinished::Restore
           : (box.clickedButton() == discard) ? Unfinished::Discard
                                              : Unfinished::Later;
}

bool Dialogs::confirm(QWidget* parent, const QString& question, const QString& action) {
    QMessageBox box(QMessageBox::Question, tr("QXE"), question, QMessageBox::Cancel, parent);
    const auto* accept = box.addButton(action, QMessageBox::AcceptRole);
    box.setDefaultButton(QMessageBox::Cancel);
    box.exec();
    return box.clickedButton() == accept;
}

std::unique_ptr<QPrinter> Dialogs::printer(QWidget* parent) {
    // This asks the default printer about itself, which may take a while.
    QGuiApplication::setOverrideCursor(Qt::WaitCursor);
    auto printer = std::make_unique<QPrinter>(QPrinter::HighResolution);
    QGuiApplication::restoreOverrideCursor();
    return (QPrintDialog(printer.get(), parent).exec() == QDialog::Accepted) ? std::move(printer) : nullptr;
}

base::Path Dialogs::pdf(QWidget* parent, const base::Path& suggested) {
    return toPath(QFileDialog::getSaveFileName(parent, tr("Export as PDF"), toQt(suggested), tr("PDF files (*.pdf)")));
}

std::optional<Preferences> Dialogs::preferences(QWidget* parent, const Preferences& current) {
    SettingsDialog dialog(current, parent);
    return (dialog.exec() == QDialog::Accepted) ? std::optional(dialog.preferences()) : std::nullopt;
}

void Dialogs::error(QWidget* parent, const QString& message) {
    QMessageBox::critical(parent, tr("QXE"), message);
}
} // namespace qxe::gui
