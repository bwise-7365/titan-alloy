#pragma once

#include <QStringList>
#include <QWidget>

class QLabel;
class QLineEdit;
class QListWidget;

namespace qxe::gui {
// A list of names to insert, with a box that narrows it down. Enter takes the
// selected name, or what was typed if no name matches.
class InsertPanel final : public QWidget {
    Q_OBJECT

public:
    explicit InsertPanel(QWidget* parent = nullptr);

    // Where the names would go, and which they are.
    void show(const QString& place, const QStringList& names);
    void startTyping();
    [[nodiscard]] QStringList names() const { return names_; }
    [[nodiscard]] QLineEdit& input() const { return *input_; }

signals:
    void chosen(const QString& name);
    // Escape was pressed.
    void dismissed();

protected:
    bool eventFilter(QObject* watched, QEvent* event) override;

private:
    void narrow();
    void choose();

    QLabel* place_;
    QLineEdit* input_;
    QListWidget* list_;
    QStringList names_;
};
} // namespace qxe::gui
