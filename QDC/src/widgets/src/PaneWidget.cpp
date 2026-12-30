// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#include "PaneWidget.hpp"
#include "Icons.hpp"
#include "PathText.hpp"
#include <QApplication>
#include <QDir>
#include <QHeaderView>
#include <QTimer>
#include <QHBoxLayout>
#include <QKeyEvent>
#include <QLabel>
#include <QLineEdit>
#include <QLocale>
#include <QMouseEvent>
#include <QStackedWidget>
#include <QTabBar>
#include <QToolButton>
#include <QVBoxLayout>

namespace qdc::ui {
using app::Side;

namespace {
QLabel* label(QWidget* parent) {
    auto* result = new QLabel(parent);
    result->setTextFormat(Qt::PlainText);
    result->setSizePolicy(QSizePolicy::Ignored, QSizePolicy::Preferred);
    return result;
}

// The directory itself, or the one that holds the archive file.
QString displayFolder(const domain::Location& location) {
    if (location.local()) {
        return displayPath(location.path);
    }

    return displayPath(location.path.parent_path());
}

// Counts files and folders, and the bytes that they take up.
struct Tally {
    int files = 0;
    int folders = 0;
    qulonglong bytes = 0;

    void add(const domain::Entry& item) {
        if (item.kind == domain::Kind::Directory) {
            ++folders;
        }
        else {
            ++files;
        }

        bytes += item.size.value_or(0);
    }
};

Qt::SortOrder sortOrder(bool descending) {
    if (descending) {
        return Qt::DescendingOrder;
    }

    return Qt::AscendingOrder;
}
}

PaneWidget::PaneWidget(Side side, app::Workspace& workspace, app::Navigator& navigator, QWidget* parent)
    : QWidget(parent), side_(side), workspace_(workspace), pane_(workspace.pane(side)), navigator_(navigator) {
    const QString prefix = side == Side::Left ? "left" : "right";
    setObjectName(prefix);
    const int em = fontMetrics().height();
    setMinimumWidth(14 * em);

    auto* layout = new QVBoxLayout(this);
    layout->setContentsMargins(0, 0, 0, 0);
    layout->setSpacing(0);

    layout->addLayout(navigationBar());

    auto* tabRow = new QHBoxLayout;
    tabs_ = new QTabBar(this);
    tabs_->setObjectName(prefix + "Tabs");
    tabs_->setUsesScrollButtons(true);
    tabs_->setExpanding(false);
    tabs_->setElideMode(Qt::ElideMiddle);
    tabs_->setFocusPolicy(Qt::NoFocus);
    tabRow->addWidget(tabs_, 1);

    auto* add = new QToolButton(this);
    add->setText("+");
    add->setAutoRaise(true);
    add->setFocusPolicy(Qt::NoFocus);
    add->setToolTip(tr("Clone tab (Ctrl+T)"));

    connect(add, &QToolButton::clicked, this, [this] {
        table->setFocus();
        navigator_.cloneTab(side_);
    });

    tabRow->addWidget(add);
    layout->addLayout(tabRow);

    header_ = new QStackedWidget(this);
    path_ = label(header_);
    path_->setMargin(em / 3);
    path_->setAutoFillBackground(true);
    path_->setObjectName(prefix + "Crumbs");
    path_->setTextFormat(Qt::RichText);
    path_->setTextInteractionFlags(Qt::LinksAccessibleByMouse);

    click_ = new QTimer(this);
    click_->setSingleShot(true);

    connect(path_, &QLabel::linkActivated, this, [this](const QString& link) {
        auto index = link.toUInt();
        if (index < ancestors_.size()) {
            // Wait, since a double click opens the hotlist instead.
            clicked_ = ancestors_[index];
            click_->start(QApplication::doubleClickInterval());
        }
    });

    connect(click_, &QTimer::timeout, this, [this] {
        if (clicked_ && (clicked_ != tab().location)) {
            navigator_.open(side_, *clicked_);
        }
    });

    path_->installEventFilter(this);

    editor_ = new QLineEdit(header_);
    editor_->setObjectName(prefix + "Path");
    editor_->setPlaceholderText(tr("Enter a directory"));
    editor_->installEventFilter(this);
    header_->addWidget(path_);
    header_->addWidget(editor_);
    layout->addWidget(header_);

    filter_ = new QLineEdit(this);
    search_ = new QLineEdit(this);
    filter_->setObjectName(prefix + "Filter");
    search_->setObjectName(prefix + "Search");
    filter_->setPlaceholderText(tr("Filter by name   ·   Esc to clear"));
    search_->setPlaceholderText(tr("Find by name   ·   ↑ ↓ to cycle"));

    for (auto* input : {filter_, search_}) {
        input->setClearButtonEnabled(true);
        input->installEventFilter(this);
        input->hide();
        layout->addWidget(input);
    }

    auto* noticeBar = new QHBoxLayout();
    notice_ = label(this);
    notice_->setObjectName(prefix + "Notice");
    notice_->setMargin(em / 3);

    retry_ = new QToolButton(this);
    retry_->setText(tr("Retry"));
    noticeBar->addWidget(notice_, 1);
    noticeBar->addWidget(retry_);

    model_ = new EntryModel(pane_, this);
    proxy_ = new EntryProxy(*model_, this);
    table = new FileTableView(*proxy_, pane_, this);
    table->setObjectName(prefix + "Table");
    table->setAccessibleName(side == Side::Left ? tr("Left files") : tr("Right files"));
    layout->addWidget(table, 1);
    layout->addLayout(noticeBar);
    totals_ = label(this);
    totals_->setObjectName(prefix + "Totals");
    totals_->setMargin(em / 3);
    layout->addWidget(totals_);

    table->enter = [this](const auto& entry) { navigator_.enter(side_, entry); };
    table->marksChanged = [this] {
        model_->marksChanged();
        updateTotals();
    };

    table->quickSearch = [this](QString text) { search(text); };
    table->escape = [this] { return dismiss(); };

    connect(table->horizontalHeader(), &QHeaderView::sortIndicatorChanged, this,
            [this](int column, Qt::SortOrder order) {
        tab().view.sortColumn = column;
        tab().view.descending = order == Qt::DescendingOrder;
    });

    connect(filter_, &QLineEdit::textChanged, this, &PaneWidget::applyFilter);
    connect(search_, &QLineEdit::textChanged, this, [this](const auto& text) { table->findText(text, 0); });
    connect(tabs_, &QTabBar::currentChanged, this, [this](int index) {
        table->setFocus();
        navigator_.selectTab(side_, index);
    });

    connect(tabs_, &QTabBar::tabCloseRequested, this, [this](int index) {
        table->setFocus();
        navigator_.closeTab(side_, index);
    });

    connect(tabs_, &QTabBar::tabBarClicked, table, [this] { table->setFocus(); });
    connect(editor_, &QLineEdit::returnPressed, this, [this] {
        const auto text = editor_->text();
        finishEditing();
        if (text.isEmpty()) {
            return;
        }
        auto base = QDir::homePath();

        if (tab().location) {
            base = displayFolder(*tab().location);
        }

        const auto path = QDir::cleanPath(QDir(base).absoluteFilePath(text));
        navigator_.open(side_, domain::localPath(QDir(path).filesystemPath()));
    });

    connect(retry_, &QToolButton::clicked, this, [this] {
        table->setFocus();
        navigator_.retry(side_);
    });

    sync();
}

void PaneWidget::changeEvent(QEvent* event) {
    QWidget::changeEvent(event);
    if ((event->type() == QEvent::PaletteChange) && table) {
        setActive(side_ == workspace_.active());
    }
}

void PaneWidget::setActive(bool active) {
    auto colors = palette();
    const auto bg = active ? QColor("#215eae") : colors.color(QPalette::Midlight);
    colors.setColor(QPalette::Window, bg);
    colors.setColor(QPalette::WindowText, bg.lightness() < 135 ? Qt::white : Qt::black);
    path_->setPalette(colors);
    updateCrumbs();
    table->setActive(active);
}

void PaneWidget::editPath() {
    click_->stop();
    auto place = tab().location;

    // After a failure, offer the path that failed, so that it can be corrected.
    if (tab().failed) {
        place = tab().failed->target;
    }

    QString text;

    if (place) {
        text = displayFolder(*place);
    }

    editor_->setText(text);
    header_->setCurrentWidget(editor_);
    editor_->setFocus();
    editor_->selectAll();
}

void PaneWidget::finishEditing() {
    header_->setCurrentWidget(path_);
    table->setFocus();
}

bool PaneWidget::eventFilter(QObject* watched, QEvent* event) {
    bool handled = false;

    if (watched == path_) {
        handled = crumbsEvent(event);
    }
    else if ((watched == search_) || (watched == filter_)) {
        handled = inputEvent(watched, event);
    }
    else if (watched == editor_) {
        handled = editorEvent(event);
    }

    return handled || QWidget::eventFilter(watched, event);
}

bool PaneWidget::crumbsEvent(QEvent* event) {
    switch (event->type()) {
    case QEvent::MouseButtonDblClick:
        showHotlist();
        return true;
    case QEvent::MouseButtonPress: return crumbsPressed(static_cast<QMouseEvent*>(event)->button());
    case QEvent::Resize:
        updateCrumbs();
        return false;
    default: return false;
    }
}

bool PaneWidget::crumbsPressed(Qt::MouseButton button) {
    table->setFocus();

    // Without a location there are no links to click, so any button edits.
    if ((button == Qt::RightButton) || !tab().location) {
        editPath();
        return true;
    }

    if (button == Qt::MiddleButton) {
        showHotlist();
        return true;
    }

    // Let the label follow its links.
    return false;
}

bool PaneWidget::inputEvent(QObject* input, QEvent* event) {
    if (event->type() == QEvent::KeyPress) {
        return inputKey(input, static_cast<QKeyEvent*>(event)->key());
    }

    // The filter stays, since it still applies to the list.
    if ((input == search_) && (event->type() == QEvent::FocusOut)) {
        search_->hide();
    }

    return false;
}

bool PaneWidget::inputKey(QObject* input, int key) {
    if (key == Qt::Key_Escape) {
        dismiss();
        return true;
    }

    if ((key == Qt::Key_Return) || (key == Qt::Key_Enter)) {
        table->setFocus();
        if (filter_->text().isEmpty()) {
            filter_->hide();
        }
        return true;
    }

    if ((input == search_) && ((key == Qt::Key_Up) || (key == Qt::Key_Down))) {
        table->findText(search_->text(), key == Qt::Key_Up ? -1 : 1);
        return true;
    }

    return false;
}

bool PaneWidget::editorEvent(QEvent* event) {
    if ((event->type() == QEvent::KeyPress) && (static_cast<QKeyEvent*>(event)->key() == Qt::Key_Escape)) {
        finishEditing();
        return true;
    }

    if (event->type() == QEvent::FocusOut) {
        header_->setCurrentWidget(path_);
    }

    return false;
}

void PaneWidget::sync() {
    const bool switched = displayed_ != tab().id;
    const bool moved = displayedPath_ != tab().location;

    if (switched || moved) {
        displayed_ = tab().id;
        displayedPath_ = tab().location;
        click_->stop();
        search_->hide();
        const QSignalBlocker block(filter_);
        filter_->setText(QString::fromStdString(tab().filter));
        filter_->setVisible(!tab().filter.empty());
    }

    if (switched || model_->needsReset()) {
        table->rebind([this] {
            model_->reload();
            proxy_->setFilter(tab().view.showHidden, QString::fromStdString(tab().filter));
            table->sortByColumn(tab().view.sortColumn, sortOrder(tab().view.descending));
        });
    }

    updateTabs();
    updateDrive();
    updateCrumbs();

    const auto message = noticeText();
    notice_->setText(message);
    notice_->setToolTip(message);
    notice_->setVisible(!message.isEmpty());
    retry_->setVisible(tab().error.has_value());
    updateTotals();
}

// Says why the list is empty or could not be read. Empty when there are files to see.
QString PaneWidget::noticeText() const {
    const auto& tab = pane_.current();

    if (tab.error) {
        auto reason = QString::fromStdString(tab.error->detail);

        if (reason.isEmpty()) {
            reason = QString::fromLocal8Bit(tab.error->code.message().c_str());
        }

        return tr("Cannot open %1 — %2").arg(displayLocation(tab.failed->target), reason);
    }

    const auto ready = tab.ready();

    if (!ready) {
        return {};
    }

    // The way up is a row too, but not a file.
    int files = proxy_->rowCount();

    if (ready->location().parent()) {
        --files;
    }

    if (files != 0) {
        return {};
    }

    if (proxy_->rowCount() == model_->rowCount()) {
        return tr("Empty directory");
    }

    return tr("No visible entries");
}

void PaneWidget::toggleHidden() {
    tab().view.showHidden = !tab().view.showHidden;
    applyFilter(QString::fromStdString(tab().filter));
}

void PaneWidget::refreshVisibility() {
    table->rebind([this] { proxy_->setFilter(tab().view.showHidden, QString::fromStdString(tab().filter)); });
    sync();
}

void PaneWidget::revealItem(const domain::Path& path, bool hidden) {
    search_->hide();
    filter_->clear();
    filter_->hide();

    if (hidden && !tab().view.showHidden) {
        toggleHidden();
    }

    table->setFocus();
    navigator_.open(side_, domain::localPath(path.parent_path()), path.filename());
}

void PaneWidget::sort(int column) {
    const auto& view = tab().view;
    const bool descending = (view.sortColumn == column) && !view.descending;
    table->sortByColumn(column, sortOrder(descending));
}

void PaneWidget::search(QString text) {
    search_->show();
    search_->setFocus();
    search_->clear();
    search_->setText(text);
}

void PaneWidget::filter() {
    filter_->show();
    filter_->setFocus();
    filter_->selectAll();
}

bool PaneWidget::dismiss() {
    if (search_->isVisible()) {
        search_->hide();
    }
    else if (filter_->isVisible()) {
        filter_->clear();
        filter_->hide();
    }
    else {
        return false;
    }

    table->setFocus();
    return true;
}

void PaneWidget::applyFilter(const QString& text) {
    auto& state = tab();

    // Clearing the filter returns the cursor to where it was.
    if (state.filter.empty() && !text.isEmpty()) {
        state.beforeFilter = state.selection.cursor;
    }

    if (!state.filter.empty() && text.isEmpty() && state.beforeFilter) {
        state.selection.moveTo(*state.beforeFilter);
    }

    state.filter = text.toStdString();
    state.scrollAnchor.reset();
    table->rebind([&] { proxy_->setFilter(state.view.showHidden, text); });

    // Go to the first match rather than stay on the parent.
    if (!text.isEmpty() && (state.selection.cursor == "..") && (proxy_->rowCount() > 1)) {
        table->setCurrentIndex(proxy_->index(1, 0));
    }

    sync();
}

void PaneWidget::updateTotals() {
    Tally all, marked;

    for (int i = 0; i < proxy_->rowCount(); ++i) {
        const auto& item = proxy_->entry(i);
        if (!item.markable()) {
            continue;
        }
        all.add(item);
        if (tab().selection.marks.contains(item.name)) {
            marked.add(item);
        }
    }

    QString text = tr("%1 / %2 files    ·    %3 / %4 folders    ·    %5 / %6 bytes")
        .arg(marked.files).arg(all.files).arg(marked.folders).arg(all.folders)
        .arg(QLocale().toString(marked.bytes), QLocale().toString(all.bytes));
    const auto hidden = tab().selection.marks.size() - marked.files - marked.folders;
    tab().hiddenMarks = hidden;

    if (hidden) {
        text.prepend(tr("%1 hidden marks    ·    ").arg(hidden));
    }

    // Keep the viewport height stable while a background refresh is pending.
    if (tab().pending) {
        text = tr("Loading %1…").arg(displayLocation(tab().pending->target));
    }

    totals_->setText(text);
    totals_->setToolTip(text);
}
} // namespace qdc::ui

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
