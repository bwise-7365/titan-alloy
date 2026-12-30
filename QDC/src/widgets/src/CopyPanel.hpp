// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#pragma once

#include <qdc/app/Copy.hpp>
#include <qdc/app/Navigator.hpp>
#include <QPointer>
#include <QWidget>
#include <QUrl>
#include <set>

class QDialog;
class QLabel;
class QListWidget;
class QPlainTextEdit;
class QProgressBar;
class QPushButton;
class QTimer;

namespace qdc::ui {
// Starts file operations and shows how they are doing. It asks the queue for its
// state ten times a second while a job is live, and never waits for a job.
class CopyPanel final : public QWidget {
public:
    CopyPanel(app::CopyQueue&, app::Workspace&, app::Navigator&, QWidget* parent);
    void begin(app::Operation operation, bool within = false);
    QList<QUrl> fileUrls() const;
    void importFiles(const QList<QUrl>&, app::Side, const std::optional<domain::EntryKey>& folder = {});
    void showJobs();
    bool allowClose(); // Asks the user first if a job is live.
    std::function<void()> selectionChanged;

private:
    // Ask the user for what a job still needs. Empty or false means no job.
    std::optional<app::CopyPlan> planDirectory();
    std::optional<app::CopyPlan> planItems(app::Operation, bool within);
    app::Proposal proposeItems(app::Operation, bool within) const;
    void explain(app::Operation, app::Refusal);
    bool confirm(app::CopyPlan&, bool within);
    bool askNewName(app::CopyPlan&);
    bool confirmRemoval(const app::CopyPlan&);

    void submit(const app::CopyPlan&);
    void poll();
    void refreshFinished(const std::vector<app::JobSnapshot>&);
    void refreshAffected(const app::CopyReport&);
    void updateConflict(const app::JobSnapshot&);
    QString liveStatus(const app::JobSnapshot&, const std::vector<app::JobSnapshot>&) const;
    QString finishedStatus(const app::JobSnapshot&, const std::vector<app::JobSnapshot>&) const;
    void showStatus(const QString&);
    void showProgress(const app::JobSnapshot&);
    void showButtons(const app::JobSnapshot&);
    void createViewer();
    void updateViewer(const std::vector<app::JobSnapshot>&);
    void showResult();

    app::CopyQueue& queue_;
    app::Workspace& workspace_;
    app::Navigator& navigator_;
    QLabel* status_;
    QProgressBar* progress_;
    QPushButton* pause_;
    QPushButton* cancel_;
    QPushButton* dismiss_;
    QTimer* timer_;
    QPointer<QDialog> conflict_;
    std::pair<app::JobId, std::uint64_t> asked_{};
    std::set<app::JobId> processed_; // Finished jobs that the panes already show.
    app::JobId current_{};
    bool closing_ = false;
    bool prompting_ = false;
    QDialog* viewer_ = nullptr;
    QListWidget* jobs_ = nullptr;
    QPlainTextEdit* details_ = nullptr;
    QPushButton* cancelSelected_ = nullptr;
    std::vector<app::JobSnapshot> history_;
    std::shared_ptr<const app::CopyReport> displayed_;
};
} // namespace qdc::ui

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
