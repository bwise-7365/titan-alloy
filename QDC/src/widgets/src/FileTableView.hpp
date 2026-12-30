// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#pragma once

#include "EntryProxy.hpp"
#include <QTableView>
#include <QUrl>

namespace qdc::ui {
// The system's font with the user's choices applied. Falls back on the system's
// family if the chosen one is not installed.
QFont resolvedFileListFont(const app::FileListFont&);

// The file list of one pane. The marks and the cursor live in the tab's
// Selection, and the table's own selection only follows them.
class FileTableView final : public QTableView {
public:
    FileTableView(EntryProxy&, app::PaneState&, QWidget*);

    // The owner sets these. The table must not be used before that.
    std::function<void()> switchPane;
    std::function<void()> marksChanged;
    std::function<void(const domain::Entry&)> enter;

    // Makes a change to the rows, then puts the cursor and the scrolling back.
    void rebind(const std::function<void()>& change);
    void setActive(bool active);
    void setAppearance(const app::FilePanelPreferences&, const app::FileListFont&);
    void restoreColumnWidths(const app::ColumnWidths&);
    app::ColumnWidths columnWidths() const;
    void toggle(bool advance);
    void markAll(bool marked);
    void openCurrent();
    void markMask(const QString&, bool);
    void invert();

    // Goes to the next match, or to the previous one if the step is negative.
    // With a step of 0, the current row counts as well.
    void findText(const QString&, int step);

    std::function<void(QString)> quickSearch;
    std::function<bool()> escape; // True if there was something to dismiss.

    // Empty where files cannot be dragged out or dropped.
    std::function<QList<QUrl>()> dragFiles;
    std::function<void(const QList<QUrl>&, const std::optional<domain::EntryKey>&)> importFiles;

protected:
    bool event(QEvent*) override;
    void changeEvent(QEvent*) override;
    void currentChanged(const QModelIndex&, const QModelIndex&) override;
    void mousePressEvent(QMouseEvent*) override;
    void keyPressEvent(QKeyEvent*) override;
    void showEvent(QShowEvent*) override;
    void startDrag(Qt::DropActions) override;
    void dragEnterEvent(QDragEnterEvent*) override;
    void dragMoveEvent(QDragMoveEvent*) override;
    void dropEvent(QDropEvent*) override;

private:
    bool canImport(const QDropEvent&) const;
    void applyFont();
    void move(int row);
    EntryProxy& proxy_;
    app::PaneState& pane_;
    app::FilePanelPreferences appearance_;
    app::FileListFont fileListFont_;
    bool active_ = false;
    bool binding_ = false; // The program is moving the cursor, not the user.
    bool fitNameOnShow_ = true; // The name column gets the space that is left.
};
} // namespace qdc::ui

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
