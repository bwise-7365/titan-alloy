// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#pragma once

#include "FileTableView.hpp"
#include <qdc/app/Navigator.hpp>
#include <QWidget>

class QLineEdit;
class QLabel;
class QStackedWidget;
class QTabBar;
class QToolButton;
class QHBoxLayout;
class QTimer;

namespace qdc::ui {
// One of the two panes: its navigation bar, tabs, path, file list and totals. It
// shows the state in the Workspace and changes it only through the Navigator,
// except for the marks, the filter, the view options and the hotlist.
class PaneWidget final : public QWidget {
public:
    PaneWidget(app::Side, app::Workspace&, app::Navigator&, QWidget*);
    FileTableView* table = nullptr;

    // Brings the pane up to date with its current tab.
    void sync();
    void setActive(bool);
    void editPath();
    void toggleHidden();
    void refreshVisibility();

    // Goes to an item, whatever filter is set. Shows hidden files if it is one.
    void revealItem(const domain::Path&, bool hidden);
    void sort(int column);
    void search(QString text = {});
    void filter();
    void showHistory();
    void showHotlist();
    void showDrives();
    void setDrives(const std::vector<app::Drive>&);
    void cycle(int direction);

protected:
    void changeEvent(QEvent*) override;
    bool eventFilter(QObject*, QEvent*) override;

private:
    // Each returns true when the event needs no further handling.
    bool crumbsEvent(QEvent*);
    bool crumbsPressed(Qt::MouseButton);
    bool inputEvent(QObject* input, QEvent*);
    bool inputKey(QObject* input, int key);
    bool editorEvent(QEvent*);

    app::TabState& tab() { return pane_.current(); }
    QString noticeText() const;
    void updateTotals();
    void finishEditing();
    void applyFilter(const QString&);
    bool dismiss(); // False if neither the search nor the filter was open.
    QHBoxLayout* navigationBar();
    void updateDrive();
    void updateCrumbs();
    void updateTabs();
    app::Side side_;
    app::Workspace& workspace_;
    app::PaneState& pane_;
    app::Navigator& navigator_;
    EntryModel* model_;
    EntryProxy* proxy_;
    QTabBar* tabs_;
    QStackedWidget* header_;
    QLabel* path_;
    QLineEdit* editor_;
    QLineEdit* search_;
    QLineEdit* filter_;
    QLabel* notice_;
    QToolButton* retry_;
    QLabel* totals_;
    QToolButton* drive_;
    QToolButton* favorites_;
    QLabel* free_;
    std::vector<app::Drive> drives_;
    std::vector<domain::Location> ancestors_; // Where the links in the path lead.
    QTimer* click_;
    std::optional<domain::Location> clicked_;

    // What the pane shows now, to notice a change of tab or folder.
    app::TabId displayed_{};
    std::optional<domain::Location> displayedPath_;
};
} // namespace qdc::ui

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
