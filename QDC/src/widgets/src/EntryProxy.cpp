// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#include "EntryProxy.hpp"

namespace qdc::ui {
using domain::Kind;

namespace {
int groupOf(Kind kind) {
    if (kind == Kind::Parent) {
        return 0;
    }

    if (kind == Kind::Directory) {
        return 1;
    }

    return 2;
}
}

EntryProxy::EntryProxy(EntryModel& model, QObject* owner)
    : QSortFilterProxyModel(owner), model_(model) {
    setSourceModel(&model);
    setDynamicSortFilter(false);
}

const domain::Entry& EntryProxy::entry(int row) const {
    return model_.entry(mapToSource(index(row, 0)).row());
}

void EntryProxy::setFilter(bool enabled, const QString& text) {
    if ((hidden_ == enabled) && (text_ == text)) {
        return;
    }
#if QT_VERSION >= QT_VERSION_CHECK(6, 10, 0)

    beginFilterChange();
    hidden_ = enabled;
    text_ = text;
    endFilterChange(Direction::Rows);
#else
    hidden_ = enabled;
    text_ = text;
    invalidateFilter();
#endif
}

bool EntryProxy::filterAcceptsRow(int row, const QModelIndex&) const {
    const auto& entry = model_.entry(row);
    return (entry.kind == Kind::Parent) ||
        ((hidden_ || !entry.hidden) && model_.name(row).contains(text_, Qt::CaseInsensitive));
}

bool EntryProxy::lessThan(const QModelIndex& left, const QModelIndex& right) const {
    int a = left.row(), b = right.row();
    const auto& x = model_.entry(a);
    const auto& y = model_.entry(b);
    const int xGroup = groupOf(x.kind);
    const int yGroup = groupOf(y.kind);

    // Directories stay on top in either order. The proxy reverses this result
    // for a descending sort, so reverse it here as well.
    if (xGroup != yGroup) {
        return (xGroup < yGroup) == (sortOrder() == Qt::AscendingOrder);
    }

    switch (left.column()) {
    case EntryModel::Extension:
        if (int diff = model_.extension(a).compare(model_.extension(b), Qt::CaseInsensitive)) {
            return diff < 0;
        }
        break;
    case EntryModel::Size:
        if (x.size != y.size) {
            return x.size < y.size;
        }
        break;
    case EntryModel::Date:
        if (x.modified != y.modified) {
            return x.modified < y.modified;
        }
        break;
    case EntryModel::Attributes:
        if (x.attributes != y.attributes) {
            return x.attributes < y.attributes;
        }
        break;
    }

    if (int diff = model_.name(a).compare(model_.name(b), Qt::CaseInsensitive)) {
        return diff < 0;
    }

    return x.name < y.name;
}
} // namespace qdc::ui

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
