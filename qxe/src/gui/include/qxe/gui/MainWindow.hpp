#pragma once

#include <QMainWindow>

namespace qxe::gui {
class EditorWidget;

class MainWindow final : public QMainWindow {
    Q_OBJECT

public:
    explicit MainWindow(QWidget* parent = nullptr);
    [[nodiscard]] EditorWidget& editor() const { return *editor_; }

private:
    void showAbout();

    EditorWidget* editor_;
};
} // namespace qxe::gui
