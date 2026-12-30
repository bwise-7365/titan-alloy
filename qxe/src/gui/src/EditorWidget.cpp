#include <qxe/gui/EditorWidget.hpp>
#include <Qsci/qscilexerxml.h>
#include <Qsci/qsciscintilla.h>
#include <QFontDatabase>
#include <QVBoxLayout>

namespace qxe::gui {
EditorWidget::EditorWidget(QWidget* parent) : QWidget(parent), editor_(new QsciScintilla(this)) {
    auto* layout = new QVBoxLayout(this);
    layout->setContentsMargins(0, 0, 0, 0);
    layout->addWidget(editor_);
    setFocusProxy(editor_);

    const auto font = QFontDatabase::systemFont(QFontDatabase::FixedFont);
    auto* lexer = new QsciLexerXML(editor_);
    lexer->setDefaultFont(font);
    lexer->setFont(font);
    editor_->setUtf8(true);
    editor_->setLexer(lexer);
    editor_->setFolding(QsciScintilla::BoxedTreeFoldStyle, 2);
    editor_->setMarginLineNumbers(1, true);
    editor_->setMarginWidth(1, QStringLiteral("00000"));
}

QString EditorWidget::text() const {
    return editor_->text();
}

void EditorWidget::setText(const QString& text) {
    editor_->setText(text);
}
} // namespace qxe::gui
