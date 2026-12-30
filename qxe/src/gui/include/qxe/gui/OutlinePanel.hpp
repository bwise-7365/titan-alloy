#pragma once

#include <qxe/xml/Structure.hpp>
#include <QAbstractItemModel>
#include <QFutureWatcher>
#include <QPointer>
#include <QTimer>
#include <QWidget>
#include <map>
#include <vector>

class QTreeView;

namespace qxe::gui {
class DocumentPage;

// The elements of a document as a tree.
class OutlineModel final : public QAbstractItemModel {
    Q_OBJECT

public:
    using QAbstractItemModel::QAbstractItemModel;

    [[nodiscard]] const std::vector<xml::Element>& elements() const { return elements_; }
    void show(std::vector<xml::Element> elements);
    // The same tree, but with other hints or places.
    void update(std::vector<xml::Element> elements);

    [[nodiscard]] QModelIndex indexOf(int element) const;
    // The place in the list of elements, or -1.
    [[nodiscard]] static int elementOf(const QModelIndex& index);

    [[nodiscard]] QModelIndex index(int row, int column, const QModelIndex& parent = {}) const override;
    [[nodiscard]] QModelIndex parent(const QModelIndex& index) const override;
    [[nodiscard]] int rowCount(const QModelIndex& parent = {}) const override;
    [[nodiscard]] int columnCount(const QModelIndex& parent = {}) const override;
    [[nodiscard]] QVariant data(const QModelIndex& index, int role = Qt::DisplayRole) const override;

private:
    std::vector<xml::Element> elements_;
    // All elements, grouped by parent. The group of element i starts at
    // starts_[i + 1]. The first group has those without a parent.
    std::vector<int> children_;
    std::vector<int> starts_{0, 0};
    std::vector<int> rows_;
};

// Shows the outline of one tab at a time, and where its cursor is. What has
// been unfolded stays so while the document changes.
class OutlinePanel final : public QWidget {
    Q_OBJECT

public:
    explicit OutlinePanel(QWidget* parent = nullptr);

    void setPage(DocumentPage& page);
    // Moves the cursor to an element.
    void goTo(const QModelIndex& index);
    // Marks the innermost element in view that has the cursor.
    void showCursor();

    // Until then, the outline may be out of date.
    [[nodiscard]] bool isRunning() const { return delay_.isActive() || watcher_.isRunning(); }
    [[nodiscard]] QTreeView& view() const { return *view_; }

protected:
    // Costs nothing while hidden.
    void showEvent(QShowEvent* event) override;

private:
    struct State {
        std::vector<xml::Element> elements;
        std::vector<int> unfolded;
    };

    void read();
    void showResult();
    void show(const State& state);
    [[nodiscard]] std::vector<int> unfolded() const;

    QPointer<DocumentPage> page_;
    // Of the other tabs.
    std::map<const QObject*, State> states_;
    OutlineModel* model_;
    QTreeView* view_;
    QTimer delay_;
    QFutureWatcher<std::vector<xml::Element>> watcher_;
};
} // namespace qxe::gui
