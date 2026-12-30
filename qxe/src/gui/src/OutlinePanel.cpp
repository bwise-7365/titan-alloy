#include <qxe/gui/OutlinePanel.hpp>
#include <qxe/gui/Background.hpp>
#include <qxe/gui/Convert.hpp>
#include <qxe/gui/DocumentPage.hpp>
#include <qxe/gui/EditorWidget.hpp>
#include <QScrollBar>
#include <QTreeView>
#include <QVBoxLayout>
#include <algorithm>

namespace qxe::gui {
void OutlineModel::show(std::vector<xml::Element> elements) {
    beginResetModel();
    elements_ = std::move(elements);
    const auto count = elements_.size();
    starts_.assign(count + 2, 0);
    children_.resize(count);
    rows_.resize(count);

    for (const auto& each : elements_) {
        ++starts_[std::size_t(each.parent + 2)];
    }

    for (std::size_t i = 1; i < starts_.size(); ++i) {
        starts_[i] += starts_[i - 1];
    }

    auto next = starts_;

    for (std::size_t i = 0; i < count; ++i) {
        const auto group = std::size_t(elements_[i].parent + 1);
        rows_[i] = next[group] - starts_[group];
        children_[std::size_t(next[group]++)] = int(i);
    }

    endResetModel();
}

void OutlineModel::update(std::vector<xml::Element> elements) {
    elements_ = std::move(elements);

    if (!elements_.empty()) {
        // The view repaints all that it shows, whatever the range.
        emit dataChanged(index(0, 0), index(rowCount() - 1, 0));
    }
}

QModelIndex OutlineModel::indexOf(int element) const {
    return (element < 0) ? QModelIndex() : createIndex(rows_[std::size_t(element)], 0, quintptr(element));
}

int OutlineModel::elementOf(const QModelIndex& index) {
    return index.isValid() ? int(index.internalId()) : -1;
}

QModelIndex OutlineModel::index(int row, int column, const QModelIndex& parent) const {
    if (!hasIndex(row, column, parent)) {
        return {};
    }

    const auto start = starts_[std::size_t(elementOf(parent) + 1)];
    return createIndex(row, column, quintptr(children_[std::size_t(start + row)]));
}

QModelIndex OutlineModel::parent(const QModelIndex& index) const {
    return index.isValid() ? indexOf(elements_[std::size_t(elementOf(index))].parent) : QModelIndex();
}

int OutlineModel::rowCount(const QModelIndex& parent) const {
    const auto group = std::size_t(elementOf(parent) + 1);
    return starts_[group + 1] - starts_[group];
}

int OutlineModel::columnCount(const QModelIndex&) const {
    return 1;
}

QVariant OutlineModel::data(const QModelIndex& index, int role) const {
    if (!index.isValid() || ((role != Qt::DisplayRole) && (role != Qt::ToolTipRole))) {
        return {};
    }

    const auto& element = elements_[std::size_t(elementOf(index))];
    const auto tag = toQt(std::string_view(element.tag));
    return element.hint.empty() ? tag : tag + QStringLiteral("  ") + toQt(std::string_view(element.hint));
}

OutlinePanel::OutlinePanel(QWidget* parent)
    : QWidget(parent), model_(new OutlineModel(this)), view_(new QTreeView(this)) {
    auto* layout = new QVBoxLayout(this);
    layout->setContentsMargins(0, 0, 0, 0);
    layout->addWidget(view_);
    view_->setModel(model_);
    view_->setHeaderHidden(true);
    view_->setUniformRowHeights(true);
    setFocusProxy(view_);

    delay_.setSingleShot(true);
    delay_.setInterval(400);
    connect(&delay_, &QTimer::timeout, this, &OutlinePanel::read);
    connect(&watcher_, &QFutureWatcherBase::finished, this, &OutlinePanel::showResult);
    connect(view_, &QTreeView::clicked, this, &OutlinePanel::goTo);
    connect(view_, &QTreeView::activated, this, [this](const QModelIndex& index) {
        goTo(index);

        if (page_) {
            page_->setFocus();
        }
    });
}

void OutlinePanel::setPage(DocumentPage& page) {
    if (page_ == &page) {
        return;
    }

    if (page_) {
        disconnect(&page_->editor(), nullptr, this, nullptr);
        states_[page_] = {model_->elements(), unfolded()};
    }

    page_ = &page;
    // Whatever is still running is about the other one.
    watcher_.setFuture({});
    connect(&page.editor(), &EditorWidget::textChanged, this, [this] {
        // Nobody sees the difference otherwise. Showing the panel catches up.
        if (isVisible()) {
            delay_.start();
        }
    });
    connect(&page.editor(), &EditorWidget::cursorMoved, this, &OutlinePanel::showCursor);
    connect(&page, &QObject::destroyed, this, [this, gone = &page] { states_.erase(gone); });
    show(std::exchange(states_[&page], {}));

    if (isVisible()) {
        read();
    }
}

void OutlinePanel::showEvent(QShowEvent* event) {
    QWidget::showEvent(event);
    read();
}

void OutlinePanel::read() {
    delay_.stop();

    if (page_) {
        watcher_.setFuture(inBackground([source = page_->source()] {
            try {
                return xml::structure(source.bytes);
            }
            catch (const std::exception&) {
                // Out of memory. An outline is not worth more trouble.
                return std::vector<xml::Element>();
            }
        }));
    }
}

void OutlinePanel::showResult() {
    // If the text has changed since, the next outline is on the way.
    if (delay_.isActive() || (watcher_.future().resultCount() == 0)) {
        return;
    }

    auto elements = watcher_.result();
    const auto now = xml::follow(model_->elements(), elements);
    const bool sameTree = (now.size() == elements.size()) && std::ranges::equal(model_->elements(), elements, {},
                                                                                &xml::Element::parent,
                                                                                &xml::Element::parent);

    if (sameTree) {
        model_->update(std::move(elements));
        showCursor();
        return;
    }

    State state{std::move(elements), {}};

    if (now.empty()) {
        // At first, only the document element.
        state.unfolded.push_back(0);
    }

    for (const int each : unfolded()) {
        if (now[std::size_t(each)] >= 0) {
            state.unfolded.push_back(now[std::size_t(each)]);
        }
    }

    const int scrolled = view_->verticalScrollBar()->value();
    show(state);
    view_->verticalScrollBar()->setValue(scrolled);
}

void OutlinePanel::show(const State& state) {
    model_->show(state.elements);

    for (const int each : state.unfolded) {
        view_->expand(model_->indexOf(each));
    }

    showCursor();
}

std::vector<int> OutlinePanel::unfolded() const {
    std::vector<int> result;
    std::vector<QModelIndex> waiting{{}};

    while (!waiting.empty()) {
        const auto parent = waiting.back();
        waiting.pop_back();

        for (int row = 0; row < model_->rowCount(parent); ++row) {
            const auto index = model_->index(row, 0, parent);

            if (view_->isExpanded(index)) {
                result.push_back(OutlineModel::elementOf(index));
                waiting.push_back(index);
            }
        }
    }

    return result;
}

void OutlinePanel::showCursor() {
    if (!page_ || isRunning() || !isVisible()) {
        return;
    }

    const auto& elements = model_->elements();
    std::vector<QModelIndex> around;

    for (int i = xml::elementAt(elements, page_->editor().selection().from); i >= 0;
         i = elements[std::size_t(i)].parent) {
        around.push_back(model_->indexOf(i));
    }

    // Moving through the text should not unfold the whole tree.
    while ((around.size() > 1) && view_->isExpanded(around.back())) {
        around.pop_back();
    }

    view_->selectionModel()->setCurrentIndex(around.empty() ? QModelIndex() : around.back(),
                                             QItemSelectionModel::ClearAndSelect);
}

void OutlinePanel::goTo(const QModelIndex& index) {
    // Just after a change the places are wrong. That lasts for a moment only.
    if (page_ && index.isValid() && !isRunning()) {
        const auto from = model_->elements()[std::size_t(OutlineModel::elementOf(index))].from;
        page_->editor().select({from, from});
    }
}
} // namespace qxe::gui
