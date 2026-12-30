#include <qxe/gui/ProblemsModel.hpp>
#include <qxe/gui/Convert.hpp>
#include <QApplication>
#include <QStyle>

namespace qxe::gui {
void ProblemsModel::show(base::Diagnostics diagnostics) {
    beginResetModel();
    diagnostics_ = std::move(diagnostics);
    endResetModel();
}

int ProblemsModel::rowCount(const QModelIndex& parent) const {
    return parent.isValid() ? 0 : int(diagnostics_.size());
}

int ProblemsModel::columnCount(const QModelIndex& parent) const {
    return parent.isValid() ? 0 : int(ColumnCount);
}

QVariant ProblemsModel::data(const QModelIndex& index, int role) const {
    if (!index.isValid()) {
        return {};
    }

    const auto& each = at(index.row());

    if ((role == Qt::DecorationRole) && (index.column() == Message)) {
        const auto icon = (each.severity == base::Severity::Error)     ? QStyle::SP_MessageBoxCritical
                          : (each.severity == base::Severity::Warning) ? QStyle::SP_MessageBoxWarning
                                                                       : QStyle::SP_MessageBoxInformation;
        return QApplication::style()->standardIcon(icon);
    }

    if ((role != Qt::DisplayRole) && (role != Qt::ToolTipRole)) {
        return {};
    }

    switch (index.column()) {
    case Message:
        return toQt(std::string_view(each.message));
    case Line:
        return (each.position.line > 0) ? QVariant(qlonglong(each.position.line)) : QVariant();
    case File:
        return (role == Qt::ToolTipRole) ? toQt(base::pathFromUtf8(each.file))
                                         : toQt(base::pathFromUtf8(each.file).filename());
    default:
        return {};
    }
}

QVariant ProblemsModel::headerData(int section, Qt::Orientation orientation, int role) const {
    if ((orientation != Qt::Horizontal) || (role != Qt::DisplayRole)) {
        return {};
    }

    return (section == Message) ? tr("Problem") : (section == Line) ? tr("Line") : tr("File");
}
} // namespace qxe::gui
