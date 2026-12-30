#pragma once

#include <qxe/base/Diagnostic.hpp>
#include <QAbstractTableModel>

namespace qxe::gui {
class ProblemsModel final : public QAbstractTableModel {
    Q_OBJECT

public:
    enum Column { Message, Line, File, ColumnCount };

    using QAbstractTableModel::QAbstractTableModel;
    void show(base::Diagnostics diagnostics);
    [[nodiscard]] const base::Diagnostic& at(int row) const { return diagnostics_.at(std::size_t(row)); }

    [[nodiscard]] int rowCount(const QModelIndex& parent = {}) const override;
    [[nodiscard]] int columnCount(const QModelIndex& parent = {}) const override;
    [[nodiscard]] QVariant data(const QModelIndex& index, int role = Qt::DisplayRole) const override;
    [[nodiscard]] QVariant headerData(int section, Qt::Orientation orientation, int role) const override;

private:
    base::Diagnostics diagnostics_;
};
} // namespace qxe::gui
