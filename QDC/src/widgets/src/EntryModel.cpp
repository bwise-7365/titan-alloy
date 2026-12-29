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

    const int row = index.row();
    const auto& item = entry(row);
    const int column = index.column();

    switch (role) {
    case KeyRole: return QVariant::fromValue(item.name);
    case KindRole: return static_cast<int>(item.kind);
    case SizeRole: return item.size ? QVariant(qulonglong(*item.size)) : QVariant{};
    case ModifiedRole: return item.modified ? QVariant(qlonglong(item.modified->time_since_epoch().count())) : QVariant{};
    case MarkRole: return pane_.current().selection.marks.contains(item.name);
    case Qt::ToolTipRole: return displayPath(item.name);
    case Qt::TextAlignmentRole:
        if ((column == Size) || (column == Date)) {
            return int(Qt::AlignRight | Qt::AlignVCenter);
        }
        break;
    case Qt::DecorationRole:
        if (column == Name) {
            if (pane_.current().selection.marks.contains(item.name)) {
                return marked_;
            }
            return item.kind == Kind::Parent ? parent_ : item.kind == Kind::Directory ? folder_ : file_;
        }
        break;
    case Qt::DisplayRole:
        switch (column) {
        case Name:
            if (item.kind == Kind::Directory) {
                return "[" + name(row) + "]";
            }
            return item.kind == Kind::File ? displayPath(item.name.stem()) : name(row);
        case Extension: return extension(row);
        case Size:
            if (item.kind == Kind::Directory) {
                return tr("<DIR>");
            }
            if (item.size) {
                return QLocale().toString(qulonglong(*item.size));
            }
            break;
        case Date:
            if (item.modified) {
                return QDateTime::fromMSecsSinceEpoch(item.modified->time_since_epoch().count())
                    .toString("yyyy-MM-dd HH:mm");
            }
            break;
        case Attributes: return QString::fromStdString(item.attributes);
        }
        break;
    }

    return {};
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
