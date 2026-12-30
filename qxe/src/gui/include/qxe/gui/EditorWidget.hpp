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

class QContextMenuEvent;
class QKeyEvent;
class QPagedPaintDevice;
class QPainter;
class QsciScintilla;

namespace qxe::gui {
// The only class that knows which editor component is in use. Its text is UTF-8.
class EditorWidget final : public QWidget {
    Q_OBJECT

public:
    explicit EditorWidget(QWidget* parent = nullptr);

    void setPreferences(const Preferences& preferences, bool dark);

    void setTagView(TagView view);
    // Then only text can be edited, and what is typed is always text. Undo can
    // still go back to other tags.
    void setLocked(bool locked);
    [[nodiscard]] bool isLocked() const { return locked_; }
    // What a style of the text looks like now, for tests.
    [[nodiscard]] QColor paper() const;

    [[nodiscard]] std::string text() const;
    // Starts afresh: nothing to undo, and not modified.
    void load(const std::string& text);
    // Starts with changes to a saved text, which undo takes back.
    void load(const std::string& saved, const std::string& changed);
    // An edit that one undo takes back. False if it would change locked tags.
    bool replaceAll(const std::string& text);

    [[nodiscard]] bool isModified() const;
    void setSaved();

    [[nodiscard]] base::Position cursor() const;
    // Unfolds what hides the place, and scrolls to it.
    void goTo(base::Position position);

    // In bytes, like everything about xml::Edit.
    [[nodiscard]] xml::Range selection() const;
    void select(xml::Range range);
    // Undone in one step. False if it would change locked tags.
    bool apply(const xml::Edit& edit);

    // Underlines the lines and marks them in the margin.
    void showProblems(const base::Diagnostics& diagnostics);

    // Underlines parts of the text, instead of those before.
    void showRemarks(const std::vector<xml::Range>& places);
    // From 1.
    [[nodiscard]] long lineAt(std::size_t position) const;

    // Shows a list of words for the one that is being typed, of which so many
    // bytes are there already. Closes it if there are none.
    void offer(const std::vector<std::string>& words, std::size_t entered);
    [[nodiscard]] bool isOffering() const;

    // Boxes what a search found, instead of what it found before. If there is
    // very much, only the part near the cursor.
    void showMatches(const std::vector<text::Match>& matches);
    // How many places have such a box.
    [[nodiscard]] int shownMatches() const;

    // Prints the text as it is in view, but always on white, with the title and
    // the page number above it. The last page may be 0, for all of them. False
    // if the device fails or there is nothing on these pages.
    bool print(QPagedPaintDevice& device, const QString& title, int first = 1, int last = 0);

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
    // An edit of locked tags.
    void refused();
    void offerTaken(const std::string& word);
    void filesDropped(const QStringList& names);

protected:
    bool eventFilter(QObject* watched, QEvent* event) override;

private:
    void followLineEnds(const std::string& text);
    void put(const std::string& text);
    void fitLineNumbers();
    bool printPages(QPainter& painter, QPagedPaintDevice& device, const QString& title, int first, int last);
    void showTags();

    // While the tags are locked. The first two return true if the event needs
    // nothing else.
    bool pressLocked(const QKeyEvent& press);
    bool deleteLocked(const QKeyEvent& press);
    // Text as the user sees it.
    void enter(const QString& text);
    void enterXml(const std::string& text);
    void enterLine();
    void showMenu(const QContextMenuEvent& event);

    QsciScintilla* editor_;
    Preferences preferences_;
    bool dark_ = false;
    TagView tagView_ = TagView::Everything;
    bool locked_ = false;
};
} // namespace qxe::gui
