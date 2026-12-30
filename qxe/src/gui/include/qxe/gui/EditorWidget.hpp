#pragma once

#include <qxe/base/Diagnostic.hpp>
#include <qxe/gui/Settings.hpp>
#include <qxe/text/Search.hpp>
#include <qxe/xml/Insert.hpp>
#include <QColor>
#include <QStringList>
#include <QWidget>
#include <string>
#include <vector>

class QsciScintilla;

namespace qxe::gui {
// The only class that knows which editor component is in use. Its text is UTF-8.
class EditorWidget final : public QWidget {
    Q_OBJECT

public:
    explicit EditorWidget(QWidget* parent = nullptr);

    void setPreferences(const Preferences& preferences, bool dark);
    // What a style of the text looks like now, for tests.
    [[nodiscard]] QColor paper() const;

    [[nodiscard]] std::string text() const;
    // Starts afresh: nothing to undo, and not modified.
    void load(const std::string& text);
    // An edit that one undo takes back.
    void replaceAll(const std::string& text);

    [[nodiscard]] bool isModified() const;
    void setSaved();

    [[nodiscard]] base::Position cursor() const;
    // Unfolds what hides the place, and scrolls to it.
    void goTo(base::Position position);

    // In bytes, like everything about xml::Edit.
    [[nodiscard]] xml::Range selection() const;
    void select(xml::Range range);
    // Undone in one step.
    void apply(const xml::Edit& edit);

    // Underlines the lines and marks them in the margin.
    void showProblems(const base::Diagnostics& diagnostics);

    // Shows a list of words for the one that is being typed, of which so many
    // bytes are there already. Closes it if there are none.
    void offer(const std::vector<std::string>& words, std::size_t entered);
    [[nodiscard]] bool isOffering() const;

    // Boxes what a search found, instead of what it found before. If there is
    // very much, only the part near the cursor.
    void showMatches(const std::vector<text::Match>& matches);
    // How many places have such a box.
    [[nodiscard]] int shownMatches() const;

    // How deeply a line (from 1) is nested for folding.
    [[nodiscard]] int foldDepth(long line) const;

public slots:
    void undo();
    void redo();
    void cut();
    void copy();
    void paste();
    void selectAll();
    void foldAll();
    void unfoldAll();
    void zoomIn();
    void zoomOut();
    void resetZoom();

signals:
    void textChanged();
    void modifiedChanged();
    void cursorMoved();
    // By the user, unlike textChanged.
    void typed(char32_t character);
    void offerTaken(const std::string& word);
    void filesDropped(const QStringList& names);

protected:
    bool eventFilter(QObject* watched, QEvent* event) override;

private:
    void fitLineNumbers();

    QsciScintilla* editor_;
};
} // namespace qxe::gui
