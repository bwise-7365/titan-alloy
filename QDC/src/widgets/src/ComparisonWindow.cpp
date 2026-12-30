// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#include "ComparisonWindow.hpp"
#include "PathText.hpp"
#include <QAbstractTableModel>
#include <QCheckBox>
#include <QDialog>
#include <QFormLayout>
#include <QHBoxLayout>
#include <QHeaderView>
#include <QItemSelectionModel>
#include <QLabel>
#include <QPointer>
#include <QPushButton>
#include <QTableView>
#include <QVBoxLayout>

namespace qdc::ui {
namespace {
using namespace app;

QString description(Difference difference) {
    switch (difference) {
    case Difference::LeftOnly: return QObject::tr("Only on left");
    case Difference::RightOnly: return QObject::tr("Only on right");
    case Difference::Type: return QObject::tr("Different types");
    case Difference::Size: return QObject::tr("Different sizes");
    case Difference::Modified: return QObject::tr("Different modification times");
    case Difference::Contents: return QObject::tr("Different contents");
    case Difference::Unavailable: return QObject::tr("Could not compare");
    }

    return {};
}

QLabel* plainLabel(const QString& text = {}) {
    auto* label = new QLabel(text);
    label->setTextFormat(Qt::PlainText);
    label->setWordWrap(true);
    return label;
}

class ComparisonModel final : public QAbstractTableModel {
public:
    explicit ComparisonModel(QObject* parent) : QAbstractTableModel(parent) {}

    void replace(std::vector<ComparisonRow> rows) {
        beginResetModel();
        rows_ = std::move(rows);
        endResetModel();
    }

    const ComparisonRow* at(const QModelIndex& index) const {
        if (!index.isValid() || (index.row() >= static_cast<int>(rows_.size()))) {
            return nullptr;
        }
        return &rows_[index.row()];
    }

    int rowCount(const QModelIndex& parent) const override {
        return parent.isValid() ? 0 : static_cast<int>(rows_.size());
    }

    int columnCount(const QModelIndex& parent) const override { return parent.isValid() ? 0 : 3; }

    QVariant data(const QModelIndex& index, int role) const override {
        const auto* row = at(index);

        if (!row || ((role != Qt::DisplayRole) && (role != Qt::ToolTipRole))) {
            return {};
        }

        switch (index.column()) {
        case 0: return displayPath(row->relative);
        case 1: return description(row->difference);
        case 2: return QString::fromLocal8Bit(row->detail.c_str());
        default: return {};
        }
    }

    QVariant headerData(int section, Qt::Orientation orientation, int role) const override {
        if ((orientation != Qt::Horizontal) || (role != Qt::DisplayRole)) {
            return {};
        }

        switch (section) {
        case 0: return tr("Relative path");
        case 1: return tr("Result");
        case 2: return tr("Details");
        default: return {};
        }
    }

private:
    std::vector<ComparisonRow> rows_;
};

class ComparisonWindow final : public QDialog {
public:
    using Jump = std::function<void(Side, const domain::Path&, bool)>;

    ComparisonWindow(QWidget* parent, IFileTasks& tasks, CompareDirectories request, Jump jump)
        : QDialog(parent), tasks_(tasks), request_(std::move(request)), jump_(std::move(jump)) {
        setObjectName("directoryComparison");
        setAttribute(Qt::WA_DeleteOnClose);
        setWindowTitle(tr("Compare directories"));
        const auto em = fontMetrics().height();
        resize(64 * em, 29 * em);

        auto* layout = new QVBoxLayout(this);
        auto* roots = new QFormLayout;
        roots->addRow(tr("Left folder"), plainLabel(displayPath(request_.left.path)));
        roots->addRow(tr("Right folder"), plainLabel(displayPath(request_.right.path)));
        layout->addLayout(roots);

        auto* controls = new QHBoxLayout;
        sha_ = new QCheckBox(tr("Compare contents with SHA-256"));
        sha_->setObjectName("compareSha256");
        sha_->setChecked(request_.sha256);
        sha_->setToolTip(tr("Read equal-size files and compare their digests. Use content equality regardless of modification time."));
        controls->addWidget(sha_, 1);

        start_ = new QPushButton(tr("Compare"));
        start_->setObjectName("startComparison");
        start_->setDefault(true);
        controls->addWidget(start_);

        stopButton_ = new QPushButton(tr("Stop"));
        stopButton_->setObjectName("stopComparison");
        stopButton_->setAutoDefault(false);
        stopButton_->setEnabled(false);
        controls->addWidget(stopButton_);
        layout->addLayout(controls);

        model_ = new ComparisonModel(this);

        results_ = new QTableView;
        results_->setObjectName("comparisonResults");
        results_->setSelectionBehavior(QAbstractItemView::SelectRows);
        results_->setSelectionMode(QAbstractItemView::SingleSelection);
        results_->setAlternatingRowColors(true);
        results_->setEditTriggers(QAbstractItemView::NoEditTriggers);
        results_->setModel(model_);
        results_->verticalHeader()->hide();
        results_->horizontalHeader()->setSectionResizeMode(0, QHeaderView::Stretch);
        results_->horizontalHeader()->setSectionResizeMode(1, QHeaderView::ResizeToContents);
        results_->horizontalHeader()->setSectionResizeMode(2, QHeaderView::Interactive);
        results_->setColumnWidth(2, 18 * em);
        layout->addWidget(results_, 1);

        status_ = plainLabel();
        status_->setObjectName("comparisonStatus");
        layout->addWidget(status_);

        auto* actions = new QHBoxLayout;
        goLeft_ = new QPushButton(tr("Go to &left"));
        goLeft_->setObjectName("comparisonGoLeft");

        goRight_ = new QPushButton(tr("Go to &right"));
        goRight_->setObjectName("comparisonGoRight");

        auto* close = new QPushButton(tr("Close"));

        for (auto* button : {goLeft_, goRight_, close}) {
            button->setAutoDefault(false);
        }

        actions->addWidget(goLeft_);
        actions->addWidget(goRight_);
        actions->addStretch();
        actions->addWidget(close);
        layout->addLayout(actions);
        updateJump();

        connect(start_, &QPushButton::clicked, this, &ComparisonWindow::start);
        connect(stopButton_, &QPushButton::clicked, this, [this] {
            // A reply may already be on its way. Ignore it.
            ++revision_;
            stop_.request_stop();
            setRunning(false);
            status_->setText(tr("Comparison cancelled."));
        });

        connect(close, &QPushButton::clicked, this, &QDialog::close);
        connect(goLeft_, &QPushButton::clicked, this, [this] { open(Side::Left); });
        connect(goRight_, &QPushButton::clicked, this, [this] { open(Side::Right); });
        connect(results_->selectionModel(), &QItemSelectionModel::currentChanged, this, [this] { updateJump(); });
        connect(results_, &QTableView::activated, this, [this](const auto& index) {
            const auto* row = model_->at(index);

            if (!row) {
                return;
            }

            if (row->left != ComparedEntry::Missing) {
                open(Side::Left);
            }
            else {
                open(Side::Right);
            }
        });
    }

    ~ComparisonWindow() override { stop_.request_stop(); }

private:
    void setRunning(bool running) {
        start_->setEnabled(!running);
        sha_->setEnabled(!running);
        stopButton_->setEnabled(running);
    }

    void start() {
        stop_.request_stop();
        model_->replace({});
        updateJump();
        request_.sha256 = sha_->isChecked();

        if (request_.sha256) {
            status_->setText(tr("Comparing folder contents…"));
        }
        else {
            status_->setText(tr("Comparing sizes and modification times…"));
        }

        setRunning(true);
        stop_ = tasks_.submit(request_, [guard = QPointer(this), revision = ++revision_](FileReply reply) {
            if (!guard || (guard->revision_ != revision)) {
                return;
            }
            guard->setRunning(false);
            if (auto* found = std::get_if<ComparisonResults>(&reply)) {
                guard->showResults(std::move(*found));
            }
            else if (const auto* message = std::get_if<std::string>(&reply)) {
                guard->status_->setText(tr("Comparison failed — %1").arg(QString::fromLocal8Bit(message->c_str())));
            }
            else if (std::holds_alternative<Cancelled>(reply)) {
                guard->status_->setText(tr("Comparison cancelled."));
            }
        });
    }

    void showResults(ComparisonResults found) {
        const auto count = found.differences.size();
        const auto method = request_.sha256 ? tr("SHA-256") : tr("Size and modification time");
        auto text = tr("%n result(s).", nullptr, static_cast<int>(count));

        // A comparison that stopped early cannot say that the folders are equal.
        if ((count == 0) && !found.limited) {
            text = tr("No differences found.");
        }

        text += tr(" %1 matching files. %2.").arg(found.matchingFiles).arg(method);

        if (found.limited) {
            text += tr(" Comparison limit reached. Results are incomplete.");
        }

        status_->setText(text);
        model_->replace(std::move(found.differences));

        if (count) {
            results_->setCurrentIndex(model_->index(0, 0));
            results_->setFocus();
        }

        updateJump();
    }

    void updateJump() {
        const auto* row = model_->at(results_->currentIndex());
        goLeft_->setEnabled(row && (row->left != ComparedEntry::Missing));
        goRight_->setEnabled(row && (row->right != ComparedEntry::Missing));
    }

    void open(Side side) {
        const auto* row = model_->at(results_->currentIndex());

        if (!row) {
            return;
        }

        auto present = row->left;
        auto root = request_.left.path;

        if (side == Side::Right) {
            present = row->right;
            root = request_.right.path;
        }

        if (present == ComparedEntry::Missing) {
            return;
        }

        jump_(side, root / row->relative, present == ComparedEntry::Hidden);
    }

    IFileTasks& tasks_;
    CompareDirectories request_;
    Jump jump_;
    ComparisonModel* model_;
    QTableView* results_;
    QLabel* status_;
    QCheckBox* sha_;
    QPushButton *start_, *stopButton_, *goLeft_, *goRight_;
    std::stop_source stop_;
    unsigned revision_ = 0;
};
}

void showComparison(QWidget* parent, IFileTasks& tasks, CompareDirectories roots,
                    std::function<void(Side, const domain::Path&, bool hidden)> jump) {
    (new ComparisonWindow(parent, tasks, std::move(roots), std::move(jump)))->show();
}
} // namespace qdc::ui

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
