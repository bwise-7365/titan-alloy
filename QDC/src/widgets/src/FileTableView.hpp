#pragma once

#include "EntryProxy.hpp"
#include <QTableView>
#include <QUrl>

namespace qdc::ui {
QFont resolvedFileListFont(const app::FileListFont&);

class FileTableView final : public QTableView {
public:
    FileTableView(EntryProxy&, app::PaneState&, QWidget*);
    std::function<void()> switchPane;
    std::function<void()> marksChanged;
    std::function<void(const domain::Entry&)> enter;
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
    void findText(const QString&, int step);
    std::function<void(QString)> quickSearch;
    std::function<bool()> escape;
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
    bool binding_ = false;
    bool fitNameOnShow_ = true;
};
} // namespace qdc::ui
