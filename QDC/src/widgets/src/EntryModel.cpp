#include "EntryModel.hpp"
#include "Icons.hpp"
#include <QDateTime>
#include <QDir>
#include <QLocale>

namespace qdc::ui {
using namespace domain;

QString displayPath(const Path& path) {
#ifdef _WIN32
    return QString::fromStdWString(path.native());
#else
    return QString::fromUtf8(path.native().data(), path.native().size());
#endif
}

QString displayLocation(const Location& location) {
    auto display = displayPath(location.path);

    if (location.archive) {
        for (const auto& container : location.archive->containers) {
            display += "!/" + QDir::fromNativeSeparators(displayPath(container));
        }
        display += "!/" + QDir::fromNativeSeparators(displayPath(location.archive->directory));
    }

    return display;
}

EntryModel::EntryModel(const app::PaneState& pane, QObject* owner)
    : QAbstractTableModel(owner), pane_(pane), folder_(icon(Glyph::Folder)), file_(icon(Glyph::File)),
      parent_(icon(Glyph::Parent)), marked_(icon(Glyph::Check)) {}

int EntryModel::rowCount(const QModelIndex& parent) const {
    return parent.isValid() || !entries_ ? 0 : static_cast<int>(entries_->size());
}

int EntryModel::columnCount(const QModelIndex& parent) const {
    return parent.isValid() ? 0 : Count;
}

QVariant EntryModel::headerData(int section, Qt::Orientation orientation, int role) const {
    if ((orientation == Qt::Horizontal) && (role == Qt::DisplayRole)) {
        static constexpr const char* titles[]{"Name", "Ext", "Size", "Date", "Attr"};
        if ((section >= 0) && (section < Count)) {
            return tr(titles[section]);
        }
    }

    return QAbstractTableModel::headerData(section, orientation, role);
}

Qt::ItemFlags EntryModel::flags(const QModelIndex& index) const {
    auto result = QAbstractTableModel::flags(index);
    if (index.isValid() && entry(index.row()).markable()) {
        result |= Qt::ItemIsDragEnabled;
    }
    return result;
}

QVariant EntryModel::data(const QModelIndex& index, int role) const {
    if (!index.isValid()) {
        return {};
    }

    const auto& item = entry(index.row());
    const int column = index.column();

    switch (role) {
    case Qt::DisplayRole: return text(index.row(), column);
    case Qt::ToolTipRole: return displayPath(item.name);
    case Qt::DecorationRole:
        if (column == Name) {
            return iconFor(item);
        }
        return {};
    case Qt::TextAlignmentRole:
        if ((column == Size) || (column == Date)) {
            return int(Qt::AlignRight | Qt::AlignVCenter);
        }
        return {};
    }

    return value(item, role);
}

// The entry's own data for our roles. It is the same in every column.
QVariant EntryModel::value(const Entry& item, int role) const {
    switch (role) {
    case KeyRole: return QVariant::fromValue(item.name);
    case KindRole: return static_cast<int>(item.kind);
    case MarkRole: return marked(item);
    case SizeRole:
        if (item.size) {
            return qulonglong(*item.size);
        }
        break;
    case ModifiedRole:
        if (item.modified) {
            return qlonglong(item.modified->time_since_epoch().count());
        }
        break;
    }

    return {};
}

QVariant EntryModel::text(int row, int column) const {
    const auto& item = entry(row);

    switch (column) {
    case Name: return nameText(row);
    case Extension: return extension(row);
    case Size: return sizeText(item);
    case Attributes: return QString::fromStdString(item.attributes);
    case Date:
        if (item.modified) {
            return QDateTime::fromMSecsSinceEpoch(item.modified->time_since_epoch().count())
                .toString("yyyy-MM-dd HH:mm");
        }
        break;
    }

    return {};
}

QString EntryModel::nameText(int row) const {
    const auto& item = entry(row);

    if (item.kind == Kind::Directory) {
        return "[" + name(row) + "]";
    }

    // A file's extension has a column of its own.
    if (item.kind == Kind::File) {
        return displayPath(item.name.stem());
    }

    return name(row);
}

QVariant EntryModel::sizeText(const Entry& item) const {
    if (item.kind == Kind::Directory) {
        return tr("<DIR>");
    }

    if (item.size) {
        return QLocale().toString(qulonglong(*item.size));
    }

    return {};
}

const QIcon& EntryModel::iconFor(const Entry& item) const {
    if (marked(item)) {
        return marked_;
    }

    if (item.kind == Kind::Parent) {
        return parent_;
    }

    if (item.kind == Kind::Directory) {
        return folder_;
    }

    return file_;
}

bool EntryModel::marked(const Entry& item) const {
    return pane_.current().selection.marks.contains(item.name);
}

void EntryModel::reload() {
    beginResetModel();
    entries_ = pane_.current().listing;
    names_.clear();
    extensions_.clear();

    for (int i = 0; i < rowCount(); ++i) {
        const auto& item = entry(i);
        names_.append(displayPath(item.name));
        extensions_.append(item.kind == Kind::File ? displayPath(item.name.extension()).mid(1) : QString{});
    }

    endResetModel();
}

void EntryModel::marksChanged() {
    if (rowCount()) {
        emit dataChanged(index(0, 0), index(rowCount() - 1, Count - 1),
                         {MarkRole, Qt::DecorationRole});
    }
}
} // namespace qdc::ui
