// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#pragma once

#include <qdc/app/Workspace.hpp>
#include <QAbstractTableModel>
#include <QIcon>

Q_DECLARE_METATYPE(qdc::domain::Path)

namespace qdc::ui {
// The rows of a file table, in the listing's own order. It keeps the names as
// text, because sorting and filtering ask for them again and again.
class EntryModel final : public QAbstractTableModel {
public:
    enum Column { Name, Extension, Size, Date, Attributes, Count };
    enum Role { KeyRole = Qt::UserRole + 1, KindRole, SizeRole, ModifiedRole, MarkRole };
    explicit EntryModel(const app::PaneState&, QObject*);
    int rowCount(const QModelIndex& parent = {}) const override;
    int columnCount(const QModelIndex& parent = {}) const override;
    QVariant headerData(int, Qt::Orientation, int) const override;
    QVariant data(const QModelIndex&, int) const override;
    Qt::ItemFlags flags(const QModelIndex&) const override;
    const domain::Entry& entry(int row) const { return entries_->at(row); }
    const QString& name(int row) const { return names_.at(row); }
    const QString& extension(int row) const { return extensions_.at(row); }
    bool needsReset() const { return pane_.current().listing != entries_; }
    void reload();
    void marksChanged();

private:
    QVariant value(const domain::Entry&, int role) const;
    QVariant text(int row, int column) const;
    QString nameText(int row) const;
    QVariant sizeText(const domain::Entry&) const;
    const QIcon& iconFor(const domain::Entry&) const;
    bool marked(const domain::Entry&) const;

    const app::PaneState& pane_;
    std::shared_ptr<const domain::Listing> entries_; // May be older than the tab's listing.
    QStringList names_, extensions_;
    QIcon folder_, file_, parent_, marked_;
};
} // namespace qdc::ui

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
