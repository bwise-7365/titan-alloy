#pragma once

#include <qxe/text/Search.hpp>
#include <QPointer>
#include <QTimer>
#include <QWidget>
#include <optional>
#include <vector>

class QAction;
class QLabel;
class QLineEdit;

namespace qxe::gui {
class EditorWidget;

// Finds and replaces in one editor at a time.
class FindBar final : public QWidget {
    Q_OBJECT

public:
    explicit FindBar(QWidget* parent = nullptr);

    void setEditor(EditorWidget& editor);
    // Shows the bar, with what is selected as the text to find.
    void start(bool replacing);
    void stop();

    void next();
    void previous();
    // Replaces the selected match and goes to the next one. Without a selected
    // match, it only goes to one.
    void replace();
    // Undone in one step.
    void replaceAll();

    [[nodiscard]] QLineEdit& input() const { return *input_; }
    [[nodiscard]] QLineEdit& replacement() const { return *replacement_; }
    [[nodiscard]] QAction& matchCase() const { return *matchCase_; }
    [[nodiscard]] QAction& wholeWords() const { return *wholeWords_; }
    [[nodiscard]] QAction& regex() const { return *regex_; }
    // Such as "2 of 7", or what is wrong with the pattern.
    [[nodiscard]] QString status() const;

protected:
    bool eventFilter(QObject* watched, QEvent* event) override;

private:
    QAction* addOption(const QString& text, const QString& explanation);
    void compile();
    // Finds everything again if the text or the pattern has changed.
    bool refresh();
    void highlight();
    // The match that is selected, if one is.
    [[nodiscard]] std::optional<std::size_t> selected() const;
    void go(std::size_t index);
    void showStatus();
    void report(const QString& text, bool problem = false);

    QPointer<EditorWidget> editor_;
    QLineEdit* input_;
    QWidget* replaceRow_;
    QLineEdit* replacement_;
    QLabel* status_;
    QAction* matchCase_;
    QAction* wholeWords_;
    QAction* regex_;
    std::optional<text::Search> search_;
    std::vector<text::Match> matches_;
    bool stale_ = true;
    // Where typing a pattern starts to look.
    std::size_t anchor_ = 0;
    QTimer delay_;
};
} // namespace qxe::gui
