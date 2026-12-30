// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#include "PaneWidget.hpp"
#include "Icons.hpp"
#include "PathText.hpp"
#include <QDir>
#include <QHBoxLayout>
#include <QLabel>
#include <QMenu>
#include <QLocale>
#include <QTabBar>
#include <QToolButton>
#include <QTimer>
#include <algorithm>

namespace qdc::ui {
using domain::Location;

namespace {
QString caption(const Location& location) {
    // A menu takes a single & as the mark of a shortcut key.
    return displayLocation(location).replace("&", "&&");
}

Location rootOf(Location location) {
    if (location.archive) {
        location.archive->directory.clear();
        return location;
    }

    while (auto parent = location.parent()) {
        location = *parent;
    }

    return location;
}
}

namespace {
bool holds(const app::Drive& disk, const Location& place) {
#ifdef Q_OS_WIN
    return displayPath(place.path).startsWith(displayPath(disk.root.path), Qt::CaseInsensitive);
#else
    return (disk.root == place) || disk.root.childToward(place).has_value();
#endif
}
}

QHBoxLayout* PaneWidget::navigationBar() {
    auto* bar = new QHBoxLayout;
    bar->setSpacing(2);
    auto button = [&](const QString& text, const QString& tip, auto handler) {
        auto* control = new QToolButton(this);
        control->setText(text);
        control->setToolTip(tip);
        control->setAccessibleName(tip);
        control->setAutoRaise(true);
        control->setFocusPolicy(Qt::NoFocus);
        connect(control, &QToolButton::clicked, this, [this, handler] {
            table->setFocus();
            handler();
        });
        bar->addWidget(control);
        return control;
    };

    drive_ = button(tr("Drives"), tr("Choose drive"), [this] { showDrives(); });
    drive_->setObjectName(objectName() + "Drive");

    free_ = new QLabel(this);
    free_->setSizePolicy(QSizePolicy::Ignored, QSizePolicy::Preferred);
    bar->addWidget(free_, 1);
    button({}, tr("Home"), [this] {
        navigator_.open(side_, domain::localPath(QDir::home().filesystemPath()));
    })->setIcon(icon(Glyph::Home));

    button({}, tr("Parent"), [this] { navigator_.up(side_); })->setIcon(icon(Glyph::Up));
    button("/", tr("Root"), [this] {
        if (auto path = tab().path()) {
            navigator_.open(side_, rootOf(*path));
        }
    });

    favorites_ = button("★", tr("Directory hotlist"), [this] { showHotlist(); });
    favorites_->setObjectName(objectName() + "Hotlist");
    button("=", tr("Match the other pane"), [this] { navigator_.equalize(side_); })
        ->setObjectName(objectName() + "Equal");

    return bar;
}

void PaneWidget::setDrives(const std::vector<app::Drive>& list) {
    drives_ = list;
    updateDrive();
}

void PaneWidget::updateDrive() {
    free_->clear();
    const auto path = tab().path();

    if (!path) {
        return;
    }

    // One volume may be mounted inside another. The longest root is the right one.
    const app::Drive* best = nullptr;

    for (const auto& disk : drives_) {
        if (best && (best->root.path.native().size() >= disk.root.path.native().size())) {
            continue;
        }
        if (holds(disk, *path)) {
            best = &disk;
        }
    }

    auto root = rootOf(domain::localPath(path->path));

    if (best) {
        root = best->root;
    }

    drive_->setText(fontMetrics().elidedText(caption(root), Qt::ElideMiddle, fontMetrics().height() * 6) + " ▾");

    if (best && best->available) {
        free_->setText(tr("%1 free").arg(QLocale().formattedDataSize(*best->available)));
    }
}

void PaneWidget::showDrives() {
    table->setFocus();
    auto* menu = new QMenu(this);
    menu->setObjectName(objectName() + "DriveMenu");
    menu->setAttribute(Qt::WA_DeleteOnClose);

    for (const auto& disk : drives_) {
        auto label = caption(disk.root);
        if (disk.available) {
            label += tr("    %1 free").arg(QLocale().formattedDataSize(*disk.available));
        }
        menu->addAction(label, this, [this, target = disk.root] { navigator_.open(side_, target); });
    }

    if (drives_.empty()) {
        menu->addAction(tr("No volumes found"))->setEnabled(false);
    }

    menu->addSeparator();
    menu->addAction(tr("Enter path…"), this, [this] { editPath(); });
    menu->popup(drive_->mapToGlobal(drive_->rect().bottomLeft()));
}

void PaneWidget::showHistory() {
    auto* menu = new QMenu(this);
    menu->setObjectName(objectName() + "History");
    menu->setAttribute(Qt::WA_DeleteOnClose);

    for (std::size_t i = tab().history.size(); i-- > 0;) {
        auto* item = menu->addAction(caption(tab().history[i]), this,
                                     [this, i] { navigator_.history(side_, i); });
        item->setCheckable(true);
        item->setChecked(i == tab().position);
    }

    if (menu->isEmpty()) {
        menu->addAction(tr("History is empty"))->setEnabled(false);
    }

    menu->popup(path_->mapToGlobal(path_->rect().bottomLeft()));
}

void PaneWidget::showHotlist() {
    click_->stop();
    table->setFocus();
    auto* menu = new QMenu(this);
    menu->setObjectName(objectName() + "Favorites");
    menu->setAttribute(Qt::WA_DeleteOnClose);
    const auto current = tab().location;
    const bool saved = current && (std::ranges::find(workspace_.hotlist, *current) != workspace_.hotlist.end());
    auto* toggle = menu->addAction(saved ? tr("Remove current directory") : tr("Add current directory"),
                                   this, [this, current, saved] {
        if (!current) {
            return;
        }
        if (saved) {
            std::erase(workspace_.hotlist, *current);
        }
        else {
            workspace_.hotlist.push_back(*current);
        }
    });
    toggle->setEnabled(current && current->local());

    if (!workspace_.hotlist.empty()) {
        menu->addSeparator();
        auto* remove = menu->addMenu(tr("Remove from hotlist"));
        for (const auto& target : workspace_.hotlist) {
            menu->addAction(caption(target), this, [this, target] { navigator_.open(side_, target); });
            remove->addAction(caption(target), this, [this, target] { std::erase(workspace_.hotlist, target); });
        }
    }

    menu->popup(favorites_->mapToGlobal(favorites_->rect().bottomLeft()));
}

void PaneWidget::updateCrumbs() {
    ancestors_.clear();
    const auto current = tab().location;

    if (!current) {
        path_->setToolTip({});
        path_->setText(tr("Right-click to enter a path"));
        return;
    }

    path_->setToolTip(displayLocation(*current));

    QString html;
    const int maxWidth = std::max(1, path_->width() - path_->margin() * 2);
    int width = 0;
    auto location = current;

    while (location) {
        const auto parent = location->parent();
        auto label = displayPath(location->path);

        // Only the root shows its whole path.
        if (parent) {
            label = displayPath(location->leaf());
        }

        if (html.isEmpty()) {
            label = fontMetrics().elidedText(label, Qt::ElideMiddle, maxWidth);
        }
        width += fontMetrics().horizontalAdvance(label + "  ›  ");
        if (!html.isEmpty() && (width > maxWidth)) {
            if (width - fontMetrics().horizontalAdvance(label) < maxWidth) {
                html.prepend("…  ");
            }
            break;
        }

        if (!html.isEmpty()) {
            html.prepend("  ›  ");
        }

        html.prepend(QString("<a href='%1' style='color:%2;text-decoration:none'>%3</a>")
            .arg(ancestors_.size()).arg(path_->palette().color(QPalette::WindowText).name(),
                                        label.toHtmlEscaped().replace(" ", "&nbsp;")));
        ancestors_.push_back(*location);
        location = parent;
    }

    path_->setText(html);
}

void PaneWidget::cycle(int direction) {
    const int count = tabs_->count();
    navigator_.selectTab(side_, (tabs_->currentIndex() + count + direction) % count);
}

void PaneWidget::updateTabs() {
    const QSignalBlocker block(tabs_);

    while (tabs_->count() > static_cast<int>(pane_.tabs.size())) {
        tabs_->removeTab(tabs_->count() - 1);
    }

    while (tabs_->count() < static_cast<int>(pane_.tabs.size())) {
        tabs_->addTab(icon(Glyph::Folder), QString{});
    }

    for (int i = 0; i < tabs_->count(); ++i) {
        const auto target = pane_.tabs[i].path();
        QString full;
        auto title = tr("Directory");

        if (target) {
            full = displayLocation(*target);
            title = displayPath(target->leaf());
        }

        // The root of a drive has no name of its own.
        if (title.isEmpty()) {
            title = full;
        }

        tabs_->setTabText(i, title.replace("&", "&&"));
        tabs_->setTabToolTip(i, full);
    }

    tabs_->setTabsClosable(tabs_->count() > 1);
    tabs_->setCurrentIndex(static_cast<int>(pane_.selected));
}
} // namespace qdc::ui

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
