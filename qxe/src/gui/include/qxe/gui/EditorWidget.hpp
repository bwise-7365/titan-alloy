#pragma once

#include <QWidget>

class QsciScintilla;

namespace qxe::gui {
// The only class that knows which editor component is in use.
class EditorWidget final : public QWidget {
    Q_OBJECT

public:
    explicit EditorWidget(QWidget* parent = nullptr);
    [[nodiscard]] QString text() const;
    void setText(const QString& text);

private:
    QsciScintilla* editor_;
};
} // namespace qxe::gui
