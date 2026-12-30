#pragma once

#include <qxe/app/TextFile.hpp>
#include <qxe/xml/Transform.hpp>
#include <QFutureWatcher>
#include <QPointer>
#include <QWidget>

class QLabel;
class QLineEdit;
class QPlainTextEdit;
class QPushButton;

namespace qxe::gui {
class Dialogs;
class DocumentPage;
class ProblemsModel;

// Transforms the document in the current tab with a stylesheet.
class XsltPanel final : public QWidget {
    Q_OBJECT

public:
    explicit XsltPanel(Dialogs& dialogs, QWidget* parent = nullptr);

    void setPage(DocumentPage& page) { page_ = &page; }
    // Asks for a stylesheet first if none is chosen.
    void run();
    // False if the user cancels.
    bool chooseStylesheet();

    [[nodiscard]] bool isRunning() const { return watcher_.isRunning(); }
    [[nodiscard]] QLineEdit& stylesheet() const { return *stylesheet_; }
    // One name=value on each line.
    [[nodiscard]] QPlainTextEdit& parameters() const { return *parameters_; }
    [[nodiscard]] const ProblemsModel& messages() const { return *messages_; }
    [[nodiscard]] QString status() const;

signals:
    void transformed(const qxe::app::TextFile& result, const qxe::base::Path& stylesheet);
    void messageChosen(const qxe::base::Diagnostic& message);

private:
    struct Outcome {
        std::optional<app::TextFile> result;
        base::Diagnostics messages;
        base::Path stylesheet;
    };

    void showResult();

    Dialogs& dialogs_;
    QPointer<DocumentPage> page_;
    QLineEdit* stylesheet_;
    QPlainTextEdit* parameters_;
    QPushButton* run_;
    QLabel* status_;
    ProblemsModel* messages_;
    QFutureWatcher<Outcome> watcher_;
};
} // namespace qxe::gui
