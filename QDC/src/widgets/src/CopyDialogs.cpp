#include "CopyDialogs.hpp"
#include "EntryModel.hpp"
#include <QCheckBox>
#include <QDialog>
#include <QDialogButtonBox>
#include <QDir>
#include <QFormLayout>
#include <QHeaderView>
#include <QLabel>
#include <QLineEdit>
#include <QPushButton>
#include <QTableWidget>
#include <QVBoxLayout>

namespace qdc::ui {
namespace {
domain::Path nativeText(const QString& text) {
#ifdef Q_OS_WIN
    return domain::Path(text.toStdWString()).make_preferred();
#else
    return domain::Path(text.toUtf8().toStdString());
#endif
}

bool leaf(const domain::Path& path) {
    return !path.empty() && (path != ".") && (path != "..") && !path.has_parent_path();
}

QLabel* plain(const QString& text) {
    auto* label = new QLabel(text);
    label->setTextFormat(Qt::PlainText);
    label->setWordWrap(true);
    label->setTextInteractionFlags(Qt::TextSelectableByMouse);
    return label;
}

QString copyTitle(bool moving, bool within) {
    if (moving) {
        return QObject::tr("Move");
    }

    if (within) {
        return QObject::tr("Copy with a new name");
    }

    return QObject::tr("Copy");
}
}

bool confirmCopy(QWidget* parent, app::CopyPlan& plan, bool within) {
    QDialog dialog(parent);
    dialog.setObjectName("copyConfirmation");
    auto* copying = std::get_if<app::CopyAction>(&plan.action);
    const bool moving = !copying;
    dialog.setWindowTitle(copyTitle(moving, within));
    const auto em = dialog.fontMetrics().height();
    dialog.setMinimumWidth(33 * em);
    auto* layout = new QVBoxLayout(&dialog);
    auto* form = new QFormLayout;
    layout->addLayout(form);
    form->addRow(QObject::tr("From"), plain(displayLocation(plan.source)));
    auto* destination = new QLineEdit(displayPath(plan.destination.path));
    destination->setObjectName("copyDestination");
    destination->setReadOnly(within);
    form->addRow(QObject::tr("To folder"), destination);
    layout->addWidget(plain(QObject::tr("%1 selected · Edit the new names below. Folders include hidden entries.")
                                .arg(plan.items.size())));
    auto* items = new QTableWidget(static_cast<int>(plan.items.size()), 2);
    items->setObjectName("copyNames");
    items->setHorizontalHeaderLabels({QObject::tr("Source"), QObject::tr("New name")});
    items->horizontalHeader()->setSectionResizeMode(QHeaderView::Stretch);
    items->verticalHeader()->hide();
    items->setEditTriggers(QAbstractItemView::AllEditTriggers);
    items->setMinimumHeight(em * 5);
    items->setMaximumHeight(em * std::min(17, 3 + 2 * items->rowCount()));

    for (int row = 0; row < items->rowCount(); ++row) {
        auto& item = plan.items[row];
        const auto name = displayPath(item.name);
        auto* origin = new QTableWidgetItem(name);
        origin->setFlags(Qt::ItemIsEnabled | Qt::ItemIsSelectable);
        items->setItem(row, 0, origin);
        items->setItem(row, 1, new QTableWidgetItem(within ? QObject::tr("Copy of %1").arg(name) : name));
    }

    layout->addWidget(items);
    auto* verify = new QCheckBox(QObject::tr("Verify copied files with SHA-256"));
    verify->setObjectName("verifyCopy");
    verify->setChecked(moving || copying->verify || !plan.source.local());
    verify->setEnabled(plan.source.local());
    verify->setToolTip(QObject::tr("Read back each staged file before publishing. Retry a digest mismatch up to %1 times.")
                           .arg(app::copyRetryLimit));

    if (moving) {
        verify->hide();
        layout->addWidget(plain(QObject::tr("Cross-volume moves verify file contents before removing the source. File metadata can change.")));
    } else {
        layout->addWidget(verify);
    }

    if (moving) {
        // It is not in the layout, but it still needs an owner.
        verify->setParent(&dialog);
    }

    auto* message = plain(QObject::tr("Existing files will require a decision."));
    layout->addWidget(message);
    auto* buttons = new QDialogButtonBox(QDialogButtonBox::Cancel);
    auto* submit = buttons->addButton(moving ? QObject::tr("Move") : QObject::tr("Copy"), QDialogButtonBox::AcceptRole);
    submit->setObjectName("confirmCopy");
    submit->setDefault(true);
    layout->addWidget(buttons);
    QObject::connect(buttons, &QDialogButtonBox::rejected, &dialog, &QDialog::reject);
    QObject::connect(buttons, &QDialogButtonBox::accepted, &dialog, [&] {
        // Use the text only where it was edited. It cannot show every file name
        // exactly.
        auto target = plan.destination;
        if (destination->text() != displayPath(target.path)) {
            target = domain::localPath(nativeText(destination->text()));
        }
        if (!target.path.is_absolute()) {
            message->setText(QObject::tr("Enter an absolute path to an existing directory."));
            return;
        }
        std::set<domain::Path> unique;
        for (int row = 0; row < items->rowCount(); ++row) {
            auto& item = plan.items[row];
            const auto edited = items->item(row, 1)->text();
            item.target = edited == displayPath(item.name) ? item.name : nativeText(edited);
            if (!leaf(item.target) || !unique.insert(item.target).second ||
                ((target == plan.source) && (item.target == item.name))) {
                message->setText(QObject::tr("Enter a distinct file name without directory components."));
                items->setCurrentCell(row, 1);
                return;
            }
        }
        plan.destination = target;
        if (copying) {
            copying->verify = verify->isChecked();
        }
        dialog.accept();
    });

    if (within) {
        items->setCurrentCell(0, 1);
        items->editItem(items->item(0, 1));
    } else {
        destination->setFocus();
        destination->selectAll();
    }

    return dialog.exec() == QDialog::Accepted;
}

bool confirmArchive(QWidget* parent, app::CopyPlan& plan) {
    QDialog dialog(parent);
    dialog.setObjectName("archiveConfirmation");
    dialog.setWindowTitle(QObject::tr("Create archive"));
    dialog.setMinimumWidth(dialog.fontMetrics().height() * 36);
    auto* layout = new QVBoxLayout(&dialog);
    auto* form = new QFormLayout;
    layout->addLayout(form);
    form->addRow(QObject::tr("From"), plain(displayLocation(plan.source)));
    const auto name = plan.items.size() == 1 ? displayPath(plan.items.front().name) : QObject::tr("Archive");
    auto* destination = new QLineEdit(displayPath(plan.destination.path / nativeText(name + ".zip")));
    destination->setObjectName("archiveDestination");
    form->addRow(QObject::tr("Archive file"), destination);
    auto* message = plain(QObject::tr("%1 selected. Use a .zip, .tar, .tgz or .tar.gz extension.")
                          .arg(plan.items.size()));
    layout->addWidget(message);
    auto* buttons = new QDialogButtonBox(QDialogButtonBox::Cancel);
    auto* submit = buttons->addButton(QObject::tr("Create"), QDialogButtonBox::AcceptRole);
    submit->setObjectName("confirmArchive");
    submit->setDefault(true);
    layout->addWidget(buttons);
    QObject::connect(buttons, &QDialogButtonBox::rejected, &dialog, &QDialog::reject);
    QObject::connect(buttons, &QDialogButtonBox::accepted, &dialog, [&] {
        const auto path = nativeText(destination->text());
        if (!path.is_absolute() || !leaf(path.filename()) || !domain::supportedArchive(path.filename())) {
            message->setText(QObject::tr("Enter an absolute archive path ending in .zip, .tar, .tgz or .tar.gz."));
            return;
        }
        plan.destination = domain::localPath(path.parent_path());
        plan.action = app::CreateArchiveAction{path.filename()};
        dialog.accept();
    });
    destination->setFocus();
    destination->selectAll();
    return dialog.exec() == QDialog::Accepted;
}

QDialog* askConflict(QWidget* parent, const app::Conflict& conflict, std::function<void(app::Answer)> send) {
    using namespace app;
    auto* dialog = new QDialog(parent);
    dialog->setObjectName("copyConflict");
    dialog->setAttribute(Qt::WA_DeleteOnClose);
    dialog->setWindowTitle(QObject::tr("Destination already exists"));
    dialog->setMinimumWidth(dialog->fontMetrics().height() * 32);
    auto* layout = new QVBoxLayout(dialog);
    auto* form = new QFormLayout;
    form->addRow(QObject::tr("Source"), plain(displayPath(conflict.source)));
    form->addRow(QObject::tr("Existing"), plain(displayPath(conflict.target)));
    auto* rename = new QLineEdit(displayPath(conflict.target.filename()));
    rename->setObjectName("conflictName");
    form->addRow(QObject::tr("Rename to"), rename);
    layout->addLayout(form);
    const bool dir = conflict.type == Collision::Directory;

    if (dir && conflict.allowOverwrite) {
        layout->addWidget(plain(QObject::tr("Merge adds entries. File conflicts are decided separately.")));
    }

    if (!conflict.allowOverwrite && (conflict.type != Collision::DifferentKind)) {
        layout->addWidget(plain(QObject::tr("Choose a different name or skip the existing item.")));
    }

    if (conflict.type == Collision::DifferentKind) {
        layout->addWidget(plain(QObject::tr("The two items have different types. Choose another name or skip.")));
    }

    auto* all = new QCheckBox(QObject::tr("Apply skip or replacement to similar conflicts in this job"));
    all->setObjectName("applyAll");
    layout->addWidget(all);
    auto* bar = new QDialogButtonBox;
    layout->addWidget(bar);
    auto choice = [&](const QString& caption, Choice action, const char* name) {
        auto* button = bar->addButton(caption, QDialogButtonBox::ActionRole);
        button->setObjectName(name);
        button->setAutoDefault(false);
        QObject::connect(button, &QPushButton::clicked, dialog, [=] {
            Answer answer{action, {}, all->isChecked()};
            if (action == Choice::Rename) {
                answer.newName = nativeText(rename->text());
                if (!leaf(answer.newName) || (answer.newName == conflict.target.filename())) {
                    rename->setFocus();
                    rename->selectAll();
                    return;
                }
            }
            send(answer);
            dialog->accept();
        });
        return button;
    };
    choice(QObject::tr("Skip"), Choice::Skip, "skipCopy");
    auto* change = choice(QObject::tr("Rename"), Choice::Rename, "renameCopy");

    if (conflict.allowOverwrite) {
        choice(dir ? QObject::tr("Merge") : QObject::tr("Overwrite"), Choice::Overwrite, "overwriteCopy");
    }

    choice(QObject::tr("Cancel job"), Choice::Cancel, "cancelCopy");
    change->setDefault(true);
    QObject::connect(dialog, &QDialog::rejected, dialog, [send] { send({}); });
    dialog->show();
    return dialog;
}
} // namespace qdc::ui
