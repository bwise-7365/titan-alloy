#include "FileTableView.hpp"
#include <QApplication>
#include <QFontDatabase>
#include <QHeaderView>
#include <QDrag>
#include <QDragEnterEvent>
#include <QMimeData>
#include <QKeyEvent>
#include <QMouseEvent>
#include <QScopedValueRollback>
#include <QPainter>
#include <QRegularExpression>
#include <QScrollBar>
#include <QShowEvent>
#include <QStyledItemDelegate>
#include <algorithm>
#include <cmath>

namespace qdc::ui {
using namespace domain;

QFont resolvedFileListFont(const app::FileListFont& settings) {
    auto font = QApplication::font("QTableView");
    const auto family = QString::fromStdString(settings.family);

    if (!family.isEmpty() && QFontDatabase::isScalable(family)) {
        font.setFamily(family);
    }

    if (settings.pointSize) {
        font.setPointSize(*settings.pointSize);
    }

    font.setBold(settings.style == app::FileListFontStyle::Bold);
    font.setItalic(settings.style == app::FileListFontStyle::Italic);
    return font;
}

namespace {
// Name is appended so the first four widths retain their meaning in saved sessions.
constexpr std::array savedColumns{EntryModel::Extension, EntryModel::Size, EntryModel::Date,
                                  EntryModel::Attributes, EntryModel::Name};
static_assert(savedColumns.size() == app::ColumnWidths{}.size());

QColor blend(const QColor& from, const QColor& towards, int percent) {
    const auto mix = [percent](int base, int tint) { return (base * (100 - percent) + tint * percent) / 100; };
    return {mix(from.red(), towards.red()), mix(from.green(), towards.green()), mix(from.blue(), towards.blue())};
}

double luminance(const QColor& color) {
    const auto linear = [](double channel) {
        return channel <= 0.04045 ? channel / 12.92 : std::pow((channel + 0.055) / 1.055, 2.4);
    };
    return 0.2126 * linear(color.redF()) + 0.7152 * linear(color.greenF()) + 0.0722 * linear(color.blueF());
}

double contrast(double first, double second) {
    return (std::max(first, second) + 0.05) / (std::min(first, second) + 0.05);
}

// Paint one continuous cursor across the five cells. Native Windows 11
// otherwise draws an independent selection pill and focus bar in each cell.
class RowDelegate final : public QStyledItemDelegate {
public:
    RowDelegate(const app::FilePanelPreferences& appearance, QObject* parent)
        : QStyledItemDelegate(parent), appearance_(appearance) {}

    void paint(QPainter* painter, const QStyleOptionViewItem& option, const QModelIndex& index) const override {
        auto cell = option;
        const bool selected = cell.state.testFlag(QStyle::State_Selected);

        if (selected) {
            cell.state &= ~(QStyle::State_Selected | QStyle::State_HasFocus | QStyle::State_MouseOver);
            cell.features &= ~QStyleOptionViewItem::Alternate;
            cell.backgroundBrush = option.palette.highlight();
            cell.palette.setColor(QPalette::Text, option.palette.highlightedText().color());
            painter->fillRect(option.rect, cell.backgroundBrush);
        }

        QStyledItemDelegate::paint(painter, cell, index);
        const bool rowLine = appearance_.horizontalLines && (index.row() + 1 < index.model()->rowCount());
        const bool columnLine = appearance_.verticalLines && (index.column() + 1 < index.model()->columnCount());

        if (!rowLine && !columnLine) {
            return;
        }

        auto role = QPalette::Base;

        if (selected) {
            role = QPalette::Highlight;
        }
        else if (cell.features.testFlag(QStyleOptionViewItem::Alternate)) {
            role = QPalette::AlternateBase;
        }

        const auto background = cell.palette.color(role);
        painter->save();
        painter->setPen(QPen(blend(background, cell.palette.color(QPalette::Text), 30), 0));

        if (rowLine) {
            painter->drawLine(cell.rect.bottomLeft(), cell.rect.bottomRight());
        }

        if (columnLine) {
            if (cell.direction == Qt::RightToLeft) {
                painter->drawLine(cell.rect.topLeft(), cell.rect.bottomLeft());
            }
            else {
                painter->drawLine(cell.rect.topRight(), cell.rect.bottomRight());
            }
        }

        painter->restore();
    }

protected:
    void initStyleOption(QStyleOptionViewItem* option, const QModelIndex& index) const override {
        QStyledItemDelegate::initStyleOption(option, index);
        if (index.data(EntryModel::MarkRole).toBool()) {
            option->font.setBold(true);
            option->fontMetrics = QFontMetrics(option->font);
        }
    }

private:
    const app::FilePanelPreferences& appearance_;
};
}

void FileTableView::setActive(bool active) {
    active_ = active;
    auto colors = parentWidget()->palette();
    const bool dark = colors.color(QPalette::Base).lightness() < 128;
    const auto inactiveHighlight = dark ? QColor("#38414c") : QColor("#e1e7ef");
    const auto highlight = dark ? QColor("#164d80") : QColor("#cde4ff");
    colors.setColor(QPalette::Highlight, active ? highlight : inactiveHighlight);
    colors.setColor(QPalette::HighlightedText, dark ? Qt::white : QColor("#10223b"));
    using app::InactiveBackground;
    const bool warm = !active && (appearance_.inactiveBackground == InactiveBackground::PaleOrange);
    const bool mute = !active && (appearance_.inactiveBackground == InactiveBackground::Muted);
    const QColor lightTint(warm ? "#ffcd9c" : "#a5dfd8");
    const QColor darkTint(warm ? "#a36436" : "#28796f");
    const bool matchActive = appearance_.inactiveBackground == InactiveBackground::MatchActive && !appearance_.inactiveColor;
    const auto customBackground = active || matchActive ? appearance_.activeColor : appearance_.inactiveColor;
    const auto customText = fileListFont_.textColor;

    for (auto group : {QPalette::Active, QPalette::Inactive, QPalette::Disabled}) {
        const auto base = colors.color(group, QPalette::Base);
        const auto text = colors.color(group, QPalette::Text);
        const bool darkBase = base.lightness() < 128;
        auto tint = darkBase ? darkTint : lightTint;
        int strength = darkBase ? 18 : 20;

        if (mute) {
            tint = text;
            strength = 10;
        }

        const auto background = customBackground ? QColor::fromRgb(*customBackground) : blend(base, tint, strength);
        const QColor gray(background.lightness() < 128 ? "#a0a0a0" : "#606060");
        constexpr int stripeStrength = 8;
        auto alternate = blend(background, gray, stripeStrength);

        if (customBackground || customText) {
            constexpr double minimumContrast = 4.5;
            const auto baseLight = luminance(background);
            const auto stripeLight = luminance(alternate);
            auto foreground = customText ? QColor::fromRgb(*customText) : text;
            const auto leastContrast = [=](double textLight) {
                return std::min(contrast(baseLight, textLight), contrast(stripeLight, textLight));
            };
            if (leastContrast(luminance(foreground)) < minimumContrast) {
                const auto blackContrast = leastContrast(0);
                const auto whiteContrast = leastContrast(1);
                bool useBlack = blackContrast >= whiteContrast;
                if (std::max(blackContrast, whiteContrast) < minimumContrast) {
                    // Both row colors must support the same text color.
                    useBlack = contrast(baseLight, 0) >= contrast(baseLight, 1);
                    alternate = blend(background, useBlack ? Qt::white : Qt::black, stripeStrength);
                }
                foreground = useBlack ? Qt::black : Qt::white;
            }
            colors.setColor(group, QPalette::Text, foreground);
        }

        colors.setColor(group, QPalette::Base, background);
        colors.setColor(group, QPalette::AlternateBase, alternate);
    }

    setPalette(colors);
}

void FileTableView::setAppearance(const app::FilePanelPreferences& panels, const app::FileListFont& font) {
    const bool fontChanged = fileListFont_ != font;
    appearance_ = panels;
    fileListFont_ = font;
    setAlternatingRowColors(appearance_.alternatingRows);
    setActive(active_);

    if (fontChanged) {
        applyFont();
    }

    viewport()->update();
}

void FileTableView::applyFont() {
    setFont(resolvedFileListFont(fileListFont_));
    const int em = fontMetrics().height();
    setIconSize(QSize(em, em));
    verticalHeader()->setDefaultSectionSize(em * 3 / 2);
}

void FileTableView::changeEvent(QEvent* event) {
    QTableView::changeEvent(event);
    if (event->type() == QEvent::ApplicationFontChange) {
        applyFont();
    }
}

FileTableView::FileTableView(EntryProxy& proxy, app::PaneState& pane, QWidget* parent)
    : QTableView(parent), proxy_(proxy), pane_(pane) {
    setModel(&proxy_);
    connect(verticalScrollBar(), &QScrollBar::valueChanged, this, [this] {
        const auto row = rowAt(0);

        // Follow the user's scrolling, not the scrolling done by rebind().
        if (!binding_ && (row >= 0) && (row < proxy_.rowCount())) {
            pane_.current().scrollAnchor = proxy_.entry(row).name;
        }
    });
    setItemDelegate(new RowDelegate(appearance_, this));
    setEditTriggers(NoEditTriggers);
    setSelectionBehavior(SelectRows);
    setSelectionMode(SingleSelection);
    setShowGrid(false);
    setFrameShape(QFrame::NoFrame);
    setHorizontalScrollMode(ScrollPerPixel);
    setWordWrap(false);
    setTextElideMode(Qt::ElideMiddle);
    verticalHeader()->hide();
    const int em = fontMetrics().height();
    setIconSize(QSize(em, em));
    verticalHeader()->setDefaultSectionSize(em * 3 / 2);
    auto header = horizontalHeader();
    header->setDefaultAlignment(Qt::AlignLeft | Qt::AlignVCenter);
    header->setMinimumSectionSize(em * 2);
    header->setSectionResizeMode(QHeaderView::Interactive);
    setColumnWidth(EntryModel::Extension, em * 3);
    setColumnWidth(EntryModel::Size, em * 9 / 2);
    setColumnWidth(EntryModel::Date, fontMetrics().horizontalAdvance("2000-12-31 23:59") + 2 * em);
    setColumnWidth(EntryModel::Attributes, em * 6);
    sortByColumn(EntryModel::Name, Qt::AscendingOrder);
    setSortingEnabled(true);
    connect(this, &QTableView::doubleClicked, this, [this] { openCurrent(); });
}

void FileTableView::startDrag(Qt::DropActions) {
    if (!dragFiles) {
        return;
    }

    const auto urls = dragFiles();

    if (urls.empty()) {
        return;
    }

    auto* data = new QMimeData;
    data->setUrls(urls);
    QDrag drag(this);
    drag.setMimeData(data);
    drag.exec(Qt::CopyAction);
}

void FileTableView::dragEnterEvent(QDragEnterEvent* event) {
    const auto& tab = pane_.current();

    if (importFiles && tab.location && !tab.pending && !tab.error &&
        event->possibleActions().testFlag(Qt::CopyAction) &&
        std::ranges::any_of(event->mimeData()->urls(), &QUrl::isLocalFile)) {
        event->setDropAction(Qt::CopyAction);
        event->accept();
    } else {
        event->ignore();
    }
}

void FileTableView::dragMoveEvent(QDragMoveEvent* event) {
    const auto& tab = pane_.current();

    if (importFiles && tab.location && !tab.pending && !tab.error &&
        event->possibleActions().testFlag(Qt::CopyAction) && event->mimeData()->hasUrls()) {
        event->setDropAction(Qt::CopyAction);
        event->accept();
    } else {
        event->ignore();
    }
}

void FileTableView::dropEvent(QDropEvent* event) {
    const auto& tab = pane_.current();

    if (!importFiles || !tab.location || tab.pending || tab.error ||
        !event->possibleActions().testFlag(Qt::CopyAction)) {
        event->ignore();
        return;
    }

    const auto urls = event->mimeData()->urls();

    if (!std::ranges::any_of(urls, &QUrl::isLocalFile)) {
        event->ignore();
        return;
    }

    const auto index = indexAt(event->position().toPoint());
    std::optional<EntryKey> folder;

    if (index.isValid() && (proxy_.entry(index.row()).kind == Kind::Directory)) {
        folder = proxy_.entry(index.row()).name;
    }

    event->setDropAction(Qt::CopyAction);
    event->accept();
    importFiles(urls, folder);
}

void FileTableView::showEvent(QShowEvent* event) {
    QTableView::showEvent(event);

    if (!fitNameOnShow_) {
        return;
    }
    fitNameOnShow_ = false;
    int remaining = viewport()->width();
    for (int column = 1; column < EntryModel::Count; ++column) {
        remaining -= columnWidth(column);
    }
    setColumnWidth(EntryModel::Name, std::max(fontMetrics().height() * 6, remaining));
}

void FileTableView::restoreColumnWidths(const app::ColumnWidths& widths) {
    for (std::size_t i = 0; i < savedColumns.size(); ++i) {
        if (widths[i] > 0) {
            setColumnWidth(savedColumns[i], widths[i]);
        }
    }
    fitNameOnShow_ = widths.back() == 0;
}

app::ColumnWidths FileTableView::columnWidths() const {
    app::ColumnWidths widths{};
    std::ranges::transform(savedColumns, widths.begin(), [this](auto column) { return columnWidth(column); });
    return widths;
}

void FileTableView::move(int row) {
    setCurrentIndex(proxy_.index(row, 0));
}

void FileTableView::rebind(const std::function<void()>& change) {
    QScopedValueRollback guard(binding_, true);
    change();
    int target = 0;

    for (int i = 0; i < proxy_.rowCount(); ++i) {
        if (pane_.current().selection.cursor == proxy_.entry(i).name) {
            target = i;
            break;
        }
    }

    if (!pane_.current().scrollAnchor) {
        scrollToTop();
    }

    move(target);

    if (currentIndex().isValid()) {
        const auto& key = proxy_.entry(target).name;
        if (pane_.current().selection.cursor != key) {
            pane_.current().selection.moveTo(key);
        }
        scrollTo(currentIndex());
        if (auto top = pane_.current().scrollAnchor) {
            for (int i = 0; i < proxy_.rowCount(); ++i) {
                if (proxy_.entry(i).name == *top) {
                    scrollTo(proxy_.index(i, 0), PositionAtTop);
                    break;
                }
            }
        }
    } else {
        pane_.current().selection.cursor.reset();
        pane_.current().selection.anchor.reset();
    }
}

void FileTableView::currentChanged(const QModelIndex& current, const QModelIndex& previous) {
    QTableView::currentChanged(current, previous);
    if (!binding_ && current.isValid()) {
        pane_.current().selection.moveTo(proxy_.entry(current.row()).name);
    }
}

void FileTableView::toggle(bool advance) {
    if (!currentIndex().isValid()) {
        return;
    }

    const int row = currentIndex().row();
    pane_.current().selection.toggle(proxy_.entry(row).name);

    if (advance && (row + 1 < proxy_.rowCount())) {
        move(row + 1);
    }

    marksChanged();
}

void FileTableView::markAll(bool marked) {
    auto& marks = pane_.current().selection.marks;

    if (!marked) {
        marks.clear();
    }

    if (marked) {
        for (int row = 0; row < proxy_.rowCount(); ++row) {
            const auto& entry = proxy_.entry(row);
            if (entry.markable()) {
                marks.insert(entry.name);
            }
        }
    }

    marksChanged();
}

void FileTableView::markMask(const QString& mask, bool enable) {
    QList<QRegularExpression> patterns;

    for (const auto& part : mask.split(';', Qt::SkipEmptyParts)) {
        patterns.append(QRegularExpression(QRegularExpression::wildcardToRegularExpression(part.trimmed()),
                                           QRegularExpression::CaseInsensitiveOption));
    }

    auto& marks = pane_.current().selection.marks;

    for (int i = 0; i < proxy_.rowCount(); ++i) {
        const auto& entry = proxy_.entry(i);
        if (!entry.markable()) {
            continue;
        }
        const auto name = displayPath(entry.name);
        for (const auto& pattern : patterns) {
            if (pattern.match(name).hasMatch()) {
                if (enable) {
                    marks.insert(entry.name);
                }
                else {
                    marks.erase(entry.name);
                }
                break;
            }
        }
    }

    marksChanged();
}

void FileTableView::invert() {
    for (int i = 0; i < proxy_.rowCount(); ++i) {
        pane_.current().selection.toggle(proxy_.entry(i).name);
    }
    marksChanged();
}

void FileTableView::findText(const QString& text, int step) {
    const int count = proxy_.rowCount();

    if (text.isEmpty() || !count) {
        return;
    }

    int row = std::max(0, currentIndex().row());

    for (int i = 0; i < count; ++i) {
        // Adding count keeps the index from becoming negative.
        const int index = (row + count + step + (step < 0 ? -i : i)) % count;
        const auto& item = proxy_.entry(index);
        if (item.markable() && displayPath(item.name).contains(text, Qt::CaseInsensitive)) {
            move(index);
            return;
        }
    }
}

void FileTableView::openCurrent() {
    if (currentIndex().isValid()) {
        enter(proxy_.entry(currentIndex().row()));
    }
}

bool FileTableView::event(QEvent* event) {
    // Qt would use Tab to move the focus or the current cell.
    if (event->type() == QEvent::KeyPress) {
        auto* key = static_cast<QKeyEvent*>(event);
        if ((key->key() == Qt::Key_Tab) && (key->modifiers() == Qt::NoModifier)) {
            switchPane();
            return true;
        }
    }

    return QTableView::event(event);
}

void FileTableView::keyPressEvent(QKeyEvent* event) {
    if (event->modifiers() == Qt::NoModifier) {
        switch (event->key()) {
        case Qt::Key_Escape: if (escape()) { return; } break;
        case Qt::Key_Return:
        case Qt::Key_Enter: openCurrent(); return;
        case Qt::Key_Home: move(0); return;
        case Qt::Key_End: move(proxy_.rowCount() - 1); return;
        }
    }

    // On Windows, AltGr arrives as Ctrl+Alt, but it types ordinary characters.
    const auto modifiers = event->modifiers();
    const bool textInput = !(modifiers & (Qt::ControlModifier | Qt::AltModifier | Qt::MetaModifier))
        || (modifiers.testFlag(Qt::ControlModifier) && modifiers.testFlag(Qt::AltModifier));

    if (textInput && !event->text().isEmpty() && event->text().front().isPrint()) {
        quickSearch(event->text());
        return;
    }

    QTableView::keyPressEvent(event);
}

void FileTableView::mousePressEvent(QMouseEvent* event) {
    const auto index = indexAt(event->pos());

    if (!index.isValid() || ((event->button() != Qt::LeftButton) && (event->button() != Qt::RightButton))) {
        QTableView::mousePressEvent(event);
        return;
    }

    Click mode = Click::Plain;
    std::vector<EntryKey> order;

    if (event->button() == Qt::RightButton) {
        mode = Click::Context;
    } else if (event->modifiers().testFlag(Qt::ControlModifier)) {
        mode = Click::Control;
    } else if (event->modifiers().testFlag(Qt::ShiftModifier)) {
        mode = Click::Shift;
        for (int i = 0; i < proxy_.rowCount(); ++i) {
            order.push_back(proxy_.entry(i).name);
        }
    }

    pane_.current().selection.click(proxy_.entry(index.row()).name, mode, order);
    QScopedValueRollback guard(binding_, true);

    // Let the base class track the press for double-click recognition.
    QTableView::mousePressEvent(event);
    move(index.row());
    marksChanged();
}
} // namespace qdc::ui
