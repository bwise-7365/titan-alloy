// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#include "CopyPanel.hpp"
#include "CopyDialogs.hpp"
#include "PathText.hpp"
#include <QDialog>
#include <QInputDialog>
#include <QLineEdit>
#include <map>
#include <QHBoxLayout>
#include <QLabel>
#include <QListWidget>
#include <QMessageBox>
#include <QPlainTextEdit>
#include <QProgressBar>
#include <QPushButton>
#include <QTimer>
#include <QVBoxLayout>
#include <algorithm>

using std::optional;
using std::vector;

namespace qdc::ui {
using namespace app;
namespace {
QString phaseText(Phase phase) {
    switch (phase) {
    case Phase::Queued: return QObject::tr("Queued");
    case Phase::Planning: return QObject::tr("Scanning");
    case Phase::Running: return QObject::tr("Copying");
    case Phase::Paused: return QObject::tr("Paused");
    case Phase::AwaitingDecision: return QObject::tr("Conflict");
    case Phase::Cancelling: return QObject::tr("Cancelling");
    case Phase::Completed: return QObject::tr("Completed");
    case Phase::Partial: return QObject::tr("Incomplete");
    case Phase::Failed: return QObject::tr("Failed");
    case Phase::Cancelled: return QObject::tr("Cancelled");
    }

    return {};
}

QString outcomeText(Result result) {
    switch (result) {
    case Result::Copied: return QObject::tr("Copied");
    case Result::Moved: return QObject::tr("Moved");
    case Result::Deleted: return QObject::tr("Deleted");
    case Result::Recycled: return QObject::tr("Recycled");
    case Result::Created: return QObject::tr("Created");
    case Result::Merged: return QObject::tr("Merged");
    case Result::Skipped: return QObject::tr("Skipped");
    case Result::Failed: return QObject::tr("Failed");
    case Result::Cancelled: return QObject::tr("Cancelled");
    }

    return {};
}

bool anyLive(const vector<JobSnapshot>& jobs) {
    return std::ranges::any_of(jobs, &JobSnapshot::live);
}

QString operationText(Operation operation) {
    switch (operation) {
    case Operation::Copy: return QObject::tr("Copy");
    case Operation::Move: return QObject::tr("Move");
    case Operation::Rename: return QObject::tr("Rename");
    case Operation::MakeDirectory: return QObject::tr("Create directory");
    case Operation::CreateArchive: return QObject::tr("Create archive");
    case Operation::Recycle: return QObject::tr("Recycle");
    case Operation::Delete: return QObject::tr("Delete permanently");
    }

    return {};
}

QString refusalText(Refusal refusal) {
    switch (refusal) {
    case Refusal::SourceLoading:
        return QObject::tr("The active folder is still loading. Try again when it has finished.");
    case Refusal::SourceUnavailable:
        return QObject::tr("The active folder could not be opened.");
    case Refusal::DestinationLoading:
        return QObject::tr("The destination folder is still loading. Try again when it has finished.");
    case Refusal::DestinationUnavailable:
        return QObject::tr("The destination folder could not be opened.");
    case Refusal::DestinationInArchive:
        return QObject::tr("The destination is inside an archive, which is read-only. Open a folder there instead.");
    case Refusal::HiddenMarks:
        return QObject::tr("Some marks are hidden. Clear the filter or show hidden files to review them before continuing.");
    case Refusal::NothingSelected:
        return QObject::tr("Select a file or directory.");
    case Refusal::MissingItems:
        return QObject::tr("Some selected items are hidden or no longer listed. Review the selection before continuing.");
    }

    return {};
}

QString title(const JobSnapshot& job) {
    auto state = phaseText(job.phase);

    // The usual text for this phase speaks of copying.
    if ((job.phase == Phase::Running) && (job.operation != Operation::Copy)) {
        state = QObject::tr("Running");
    }

    return QObject::tr("Job %1 · %2 · %3").arg(static_cast<qulonglong>(job.id))
        .arg(operationText(job.operation), state);
}
}

CopyPanel::CopyPanel(CopyQueue& queue, Workspace& workspace, Navigator& navigator, QWidget* parent)
    : QWidget(parent), queue_(queue), workspace_(workspace), navigator_(navigator) {
    setObjectName("copyPanel");

    auto* row = new QHBoxLayout(this);
    row->setContentsMargins(0, 0, 0, 0);

    status_ = new QLabel(this);
    status_->setTextFormat(Qt::PlainText);
    status_->setSizePolicy(QSizePolicy::Ignored, QSizePolicy::Preferred);
    row->addWidget(status_, 3);

    progress_ = new QProgressBar(this);
    row->addWidget(progress_, 2);
    auto button = [&](const QString& text) {
        auto* control = new QPushButton(text, this);
        control->setFocusPolicy(Qt::NoFocus);
        row->addWidget(control);
        return control;
    };

    pause_ = button(tr("Pause"));
    pause_->setObjectName("pauseJob");
    cancel_ = button(tr("Cancel job"));
    cancel_->setObjectName("cancelJob");
    auto* viewer = button(tr("Details"));
    dismiss_ = button(tr("Dismiss"));

    connect(pause_, &QPushButton::clicked, this, [this] {
        queue_.pause(current_, !pause_->property("paused").toBool());
        poll();
    });

    connect(cancel_, &QPushButton::clicked, this, [this] { queue_.cancel(current_); });
    connect(viewer, &QPushButton::clicked, this, &CopyPanel::showJobs);
    connect(dismiss_, &QPushButton::clicked, this, &QWidget::hide);

    timer_ = new QTimer(this);
    timer_->setInterval(100);

    connect(timer_, &QTimer::timeout, this, &CopyPanel::poll);
    hide();
}

void CopyPanel::begin(Operation operation, bool within) {
    const auto& tab = workspace_.tab(workspace_.active());
    const bool inArchive = tab.location && !tab.location->local();

    // Archives are read-only, so the only thing to do there is to copy out.
    if (closing_ || (inArchive && (operation != Operation::Copy))) {
        return;
    }

    optional<CopyPlan> plan;

    if (operation == Operation::MakeDirectory) {
        plan = planDirectory();
    }
    else {
        plan = planItems(operation, within);
    }

    if (plan) {
        submit(*plan);
    }
}

optional<CopyPlan> CopyPanel::planDirectory() {
    const auto& tab = workspace_.tab(workspace_.active());
    const auto ready = tab.ready();

    if (!ready) {
        return {};
    }

    // Made before asking, since the tab may move on while the dialog is open.
    CopyPlan plan{tab.id, ready->location(), ready->location(), {}};
    const auto name = QInputDialog::getText(window(), tr("Create directory"), tr("New directory name"));

    if (name.isEmpty()) {
        return {};
    }

    plan.action = MakeDirectoryAction{};
    plan.items.push_back({{}, inputPath(name), {}});
    return plan;
}

optional<CopyPlan> CopyPanel::planItems(Operation operation, bool within) {
    const auto proposal = proposeItems(operation, within);

    if (const auto* refusal = std::get_if<Refusal>(&proposal)) {
        explain(operation, *refusal);
        return {};
    }

    auto plan = std::get<CopyPlan>(proposal);
    plan.action = defaultAction(operation);

    if (!confirm(plan, within)) {
        return {};
    }

    return plan;
}

Proposal CopyPanel::proposeItems(Operation operation, bool within) const {
    if (operation == Operation::CreateArchive) {
        // Prefer the opposite pane, but it may show an archive or an error.
        const auto opposite = workspace_.proposeCopy();

        if (std::holds_alternative<CopyPlan>(opposite)) {
            return opposite;
        }

        return workspace_.proposeCopy(true);
    }

    const bool renaming = operation == Operation::Rename;
    const bool deleting = (operation == Operation::Recycle) || (operation == Operation::Delete);
    return workspace_.proposeCopy(within || renaming || deleting, renaming);
}

void CopyPanel::explain(Operation operation, Refusal refusal) {
    QMessageBox::information(window(), operationText(operation), refusalText(refusal));
}

bool CopyPanel::confirm(CopyPlan& plan, bool within) {
    switch (plan.operation()) {
    case Operation::Rename: return askNewName(plan);
    case Operation::Recycle:
    case Operation::Delete: return confirmRemoval(plan);
    case Operation::CreateArchive: return confirmArchive(window(), plan);
    case Operation::Copy:
    case Operation::Move:
    case Operation::MakeDirectory: break; // planDirectory() has its own dialog.
    }

    return confirmCopy(window(), plan, within);
}

bool CopyPanel::askNewName(CopyPlan& plan) {
    auto& item = plan.items.front();
    const auto original = displayPath(item.name);
    const auto name = QInputDialog::getText(window(), tr("Rename"), tr("New name"), QLineEdit::Normal, original);

    if (name.isEmpty() || (name == original)) {
        return false;
    }

    item.target = inputPath(name);
    return true;
}

bool CopyPanel::confirmRemoval(const CopyPlan& plan) {
    auto message = tr("Permanently delete %1 item(s) from %2, including the contents of selected directories?");

    if (plan.operation() == Operation::Recycle) {
        message = tr("Move %1 item(s) from %2 to the Trash?");
    }

    QStringList names;

    for (const auto& item : plan.items) {
        names.append(displayPath(item.name));
    }

    QMessageBox question(QMessageBox::Question, operationText(plan.operation()),
        message.arg(plan.items.size()).arg(displayPath(plan.source.path)),
        QMessageBox::Yes | QMessageBox::Cancel, window());
    question.setTextFormat(Qt::PlainText);
    question.setDetailedText(names.join('\n'));
    question.setDefaultButton(QMessageBox::Cancel);
    return question.exec() == QMessageBox::Yes;
}

QList<QUrl> CopyPanel::fileUrls() const {
    QList<QUrl> urls;

    const auto proposal = workspace_.proposeCopy(true);

    if (const auto* plan = std::get_if<CopyPlan>(&proposal)) {
        for (const auto& item : plan->items) {
            urls.push_back(QUrl::fromLocalFile(displayPath(plan->source.path / item.name)));
        }
    }

    return urls;
}

void CopyPanel::importFiles(const QList<QUrl>& urls, Side side,
                            const optional<domain::EntryKey>& folder) {
    const auto tab = workspace_.tab(side).readyLocal();

    if (closing_ || !tab) {
        return;
    }

    auto destination = tab->location();

    if (folder) {
        destination.path /= *folder;
    }

    // The files may come from several folders, but a plan has one source.
    std::map<domain::Path, std::set<domain::Path>> sources;

    for (const auto& url : urls) {
        if (!url.isLocalFile()) {
            continue;
        }
        const auto path = domain::localPath(inputPath(url.toLocalFile())).path;
        if (path.is_absolute() && path.has_filename()) {
            sources[path.parent_path()].insert(path.filename());
        }
    }

    vector<CopyPlan> plans;

    for (const auto& [parent, names] : sources) {
        CopyPlan plan{TabId{}, {parent}, destination, {}};
        plan.action = CopyAction{.external = true};
        for (const auto& name : names) {
            plan.items.push_back({name, name, {}});
        }
        if (!confirmCopy(window(), plan, false)) {
            return;
        }
        plans.push_back(std::move(plan));
    }

    for (const auto& plan : plans) {
        submit(plan);
    }
}

void CopyPanel::submit(const CopyPlan& plan) {
    queue_.submit(plan);

    if (plan.operation() != Operation::MakeDirectory) {
        workspace_.acceptCopy(plan);
    }

    selectionChanged();
    timer_->start();
    poll();
}

// Shows the changes at once, without waiting for the directory watch.
void CopyPanel::refreshAffected(const CopyReport& report) {
    for (auto side : {Side::Left, Side::Right}) {
        const auto& tab = workspace_.tab(side);

        // A refresh would cancel a request to open another folder.
        if (!tab.location || !tab.location->local() || tab.failed || (tab.pending && (tab.pending->intent != Intent::Refresh))) {
            continue;
        }
        if (std::ranges::any_of(report.items, [&](const Outcome& item) {
                const bool added = (item.result == Result::Copied) || (item.result == Result::Created) ||
                                   (item.result == Result::Moved);
                const bool removed = (item.result == Result::Moved) || (item.result == Result::Deleted) ||
                                     (item.result == Result::Recycled);
                return (added && (item.target.parent_path() == tab.location->path)) ||
                       (removed && (item.source.parent_path() == tab.location->path));
            })) {
            navigator_.refresh(side);
        }
    }
}

void CopyPanel::poll() {
    const auto jobs = queue_.snapshots();
    refreshFinished(jobs);

    if (viewer_ && viewer_->isVisible()) {
        updateViewer(jobs);
    }

    const auto running = std::ranges::find_if(jobs, &JobSnapshot::live);
    const bool live = running != jobs.end();

    if (!live) {
        timer_->stop();
        if (closing_) {
            QTimer::singleShot(0, window(), &QWidget::close);
        }
    }

    if (jobs.empty()) {
        hide();
        return;
    }

    // Show the job at work, or the last one when all are finished.
    auto job = jobs.back();

    if (live) {
        job = *running;
    }

    current_ = job.id;
    updateConflict(job);

    if (live) {
        showStatus(liveStatus(job, jobs));
    }
    else {
        showStatus(finishedStatus(job, jobs));
    }

    showProgress(job);
    showButtons(job);
    show();
}

// Each finished job refreshes the panes once.
void CopyPanel::refreshFinished(const vector<JobSnapshot>& jobs) {
    for (const auto& job : jobs) {
        if (job.report && processed_.insert(job.id).second) {
            refreshAffected(*job.report);
        }
    }
}

void CopyPanel::updateConflict(const JobSnapshot& job) {
    // Close a dialog that is out of date before opening the next one. Closing
    // answers its own question, which the queue ignores by now.
    if (conflict_ && ((job.id != asked_.first) || !job.conflict)) {
        conflict_->close();
    }

    const std::pair question{job.id, job.question};

    if (job.conflict && (asked_ != question)) {
        asked_ = question;
        conflict_ = askConflict(window(), *job.conflict,
            [queue = &queue_, id = job.id, serial = job.question](Answer answer) {
                queue->answer(id, serial, std::move(answer));
            });
    }
}

QString CopyPanel::liveStatus(const JobSnapshot& job, const vector<JobSnapshot>& jobs) const {
    const auto& progress = job.progress;
    auto text = title(job);

    if (progress.verification && (job.phase == Phase::Running)) {
        text = tr("Job %1 · Verifying SHA-256").arg(static_cast<qulonglong>(job.id));
    }

    if (progress.retry) {
        text += tr(" · Retry %1 of %2").arg(progress.retry).arg(copyRetryLimit);
    }

    const auto count = std::ranges::count_if(jobs, &JobSnapshot::live);

    if (count > 1) {
        text += tr(" · %1 queued").arg(count - 1);
    }

    return text + " · " + displayPath(progress.current.filename());
}

QString CopyPanel::finishedStatus(const JobSnapshot& job, const vector<JobSnapshot>& jobs) const {
    const auto issues = std::ranges::count_if(jobs, [](const JobSnapshot& item) {
        return (item.phase == Phase::Failed) || (item.phase == Phase::Partial);
    });

    if (issues) {
        return title(job) + tr(" · %1 job(s) need review").arg(issues);
    }

    return title(job) + " · " + displayPath(job.destination.path);
}

void CopyPanel::showStatus(const QString& text) {
    status_->setToolTip(text);
    status_->setText(fontMetrics().elidedText(text, Qt::ElideRight, std::max(180, status_->width())));
}

void CopyPanel::showProgress(const JobSnapshot& job) {
    const auto& progress = job.progress;
    auto done = progress.transferred;
    auto total = progress.total;

    // The read-back has a count of its own.
    if (progress.verification) {
        done = progress.verification->checked;
        total = progress.verification->total;
    }

    const bool measured = !progress.planning && total;
    progress_->setVisible(job.live());

    if (measured) {
        progress_->setRange(0, 1000);
        progress_->setValue(int(1000.0 * done / total));
        progress_->setFormat(tr("%1 / %2 · %p%").arg(QLocale().formattedDataSize(done),
                                                     QLocale().formattedDataSize(total)));
    }
    else {
        // An empty range shows a busy bar.
        progress_->setRange(0, 0);
    }
}

void CopyPanel::showButtons(const JobSnapshot& job) {
    const bool paused = job.phase == Phase::Paused;
    pause_->setVisible(job.live());
    cancel_->setVisible(job.live());
    dismiss_->setVisible(!job.live());
    pause_->setEnabled(paused || (job.phase == Phase::Running) || (job.phase == Phase::Planning));
    pause_->setProperty("paused", paused);
    pause_->setText(paused ? tr("Resume") : tr("Pause"));
    cancel_->setEnabled(job.phase != Phase::Cancelling);
}

void CopyPanel::createViewer() {
    viewer_ = new QDialog(window());
    viewer_->setObjectName("copyJobs");
    viewer_->setWindowTitle(tr("File operations"));
    const int em = fontMetrics().height();
    viewer_->resize(46 * em, 28 * em);

    auto* layout = new QVBoxLayout(viewer_);
    jobs_ = new QListWidget;
    details_ = new QPlainTextEdit;
    details_->setObjectName("copyDetails");
    details_->setReadOnly(true);
    layout->addWidget(jobs_, 1);
    layout->addWidget(details_, 2);

    auto* row = new QHBoxLayout;
    cancelSelected_ = new QPushButton(tr("Cancel selected job"));
    auto* clear = new QPushButton(tr("Clear finished"));
    auto* close = new QPushButton(tr("Close"));
    row->addWidget(cancelSelected_);
    row->addWidget(clear);
    row->addStretch();
    row->addWidget(close);
    layout->addLayout(row);

    connect(jobs_, &QListWidget::currentRowChanged, this, [this] {
        displayed_.reset();
        showResult();
    });

    connect(cancelSelected_, &QPushButton::clicked, this, [this] {
        if (jobs_->currentRow() >= 0) {
            queue_.cancel(history_.at(jobs_->currentRow()).id);
        }
    });

    connect(clear, &QPushButton::clicked, this, [this] {
        queue_.clearFinished();
        processed_.clear();
        poll();
    });

    connect(close, &QPushButton::clicked, viewer_, &QDialog::close);
}

void CopyPanel::showJobs() {
    if (!viewer_) {
        createViewer();
    }

    viewer_->show();
    viewer_->raise();
    updateViewer(queue_.snapshots());
    jobs_->setCurrentRow(jobs_->count() - 1);
}

void CopyPanel::updateViewer(const vector<JobSnapshot>& jobs) {
    history_ = jobs;
    const QSignalBlocker block(jobs_);

    if (jobs_->count() != static_cast<int>(jobs.size())) {
        jobs_->clear();
        for (std::size_t i = 0; i < jobs.size(); ++i) {
            jobs_->addItem(QString{});
        }
        jobs_->setCurrentRow(jobs_->count() - 1);
        displayed_.reset();
    }

    for (int i = 0; i < jobs_->count(); ++i) {
        jobs_->item(i)->setText(title(jobs[i]) + " · " + displayPath(jobs[i].destination.path));
    }

    showResult();
}

void CopyPanel::showResult() {
    const auto row = jobs_->currentRow();
    cancelSelected_->setEnabled((row >= 0) && history_[row].live());

    if (row < 0) {
        details_->setPlainText(tr("No jobs in this session."));
        return;
    }

    const auto& job = history_[row];

    if (!job.report) {
        details_->setPlainText(displayPath(job.progress.current));
        return;
    }

    if (displayed_ == job.report) {
        return;
    }

    displayed_ = job.report;
    QStringList lines;

    if (job.report->cancelled) {
        lines << tr("Cancelled. Completed changes were kept.");
    }

    for (const auto& item : job.report->items) {
        auto line = outcomeText(item.result) + "   " + displayPath(item.source);
        if (!item.target.empty()) {
            if (!item.source.empty()) {
                line += " → ";
            }
            line += displayPath(item.target);
        }
        if (!item.detail.empty()) {
            line += "  ·  " + QString::fromLocal8Bit(item.detail.c_str());
        }
        lines.append(line);
    }

    details_->setPlainText(lines.join('\n'));
}

bool CopyPanel::allowClose() {
    const auto jobs = queue_.snapshots();

    if (!anyLive(jobs)) {
        return true;
    }

    if (prompting_ || closing_) {
        return false;
    }

    prompting_ = true;
    QMessageBox question(QMessageBox::Question, tr("File operations in progress"),
        tr("Some file operations are still active. Completed changes will be kept."), QMessageBox::NoButton, window());
    auto* wait = question.addButton(tr("Wait and exit"), QMessageBox::AcceptRole);
    auto* cancel = question.addButton(tr("Cancel jobs and exit"), QMessageBox::DestructiveRole);
    auto* stay = question.addButton(tr("Return to QDC"), QMessageBox::RejectRole);
    question.setDefaultButton(stay);
    question.exec();
    prompting_ = false;

    if (question.clickedButton() == cancel) {
        queue_.cancelAll();
    }
    else if (question.clickedButton() == wait) {
        for (const auto& job : jobs) {
            queue_.pause(job.id, false);
        }
    }
    else {
        return false;
    }

    closing_ = true;
    timer_->start();
    return false;
}
} // namespace qdc::ui

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
