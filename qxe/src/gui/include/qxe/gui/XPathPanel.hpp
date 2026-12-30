#pragma once

#include <qxe/base/Result.hpp>
#include <qxe/xml/XPath.hpp>
#include <QFutureWatcher>
#include <QPointer>
#include <QWidget>

class QLabel;
class QLineEdit;
class QTreeWidget;

namespace qxe::gui {
class DocumentPage;

// Evaluates XPath in one tab at a time and lists what it finds.
class XPathPanel final : public QWidget {
    Q_OBJECT

public:
    explicit XPathPanel(QWidget* parent = nullptr);

    // Another tab starts with an empty list.
    void setPage(DocumentPage& page);
    void startTyping();
    void evaluate();
    // Shows where a result is.
    void goTo(int row);

    [[nodiscard]] bool isRunning() const { return watcher_.isRunning(); }
    [[nodiscard]] QLineEdit& input() const { return *input_; }
    [[nodiscard]] QTreeWidget& results() const { return *results_; }
    [[nodiscard]] QString status() const;

private:
    void showResult();

    QPointer<DocumentPage> page_;
    QLineEdit* input_;
    QLabel* status_;
    QTreeWidget* results_;
    QFutureWatcher<base::Result<xml::XPathResult>> watcher_;
};
} // namespace qxe::gui
