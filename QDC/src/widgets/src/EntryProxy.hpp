// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#pragma once

#include "EntryModel.hpp"
#include <QSortFilterProxyModel>

namespace qdc::ui {
// Sorts and filters the rows. The way up always comes first, then the folders.
class EntryProxy final : public QSortFilterProxyModel {
public:
    EntryProxy(EntryModel&, QObject*);
    const domain::Entry& entry(int row) const;
    void setFilter(bool showHidden, const QString& text);
    const QString& filter() const { return text_; }

protected:
    bool lessThan(const QModelIndex&, const QModelIndex&) const override;
    bool filterAcceptsRow(int row, const QModelIndex&) const override;

private:
    EntryModel& model_;
    QString text_;
    bool hidden_ = false;
};
} // namespace qdc::ui

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
