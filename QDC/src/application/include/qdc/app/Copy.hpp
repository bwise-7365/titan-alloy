#pragma once

#include <qdc/app/Workspace.hpp>

namespace qdc::app {
enum class JobId : std::uint64_t {};
enum class Phase { Queued, Planning, Running, AwaitingDecision, Paused, Cancelling,
                   Completed, Partial, Failed, Cancelled };
enum class Choice { Skip, Rename, Overwrite, Cancel };
enum class Collision { File, Directory, DifferentKind };

struct Conflict {
    domain::Path source;
    domain::Path target;
    Collision type;
    bool allowOverwrite = true;
};

struct Answer {
    Choice choice = Choice::Cancel;
    domain::Path newName;
    bool applyAll = false;
};

inline constexpr unsigned copyRetryLimit = 3;

struct VerificationProgress {
    std::uintmax_t checked = 0;
    std::uintmax_t total = 0;
};

struct Progress {
    domain::Path current;
    std::uintmax_t transferred = 0;
    std::uintmax_t total = 0;
    bool planning = true;
    std::optional<VerificationProgress> verification{};
    unsigned retry = 0;
};

enum class Result { Copied, Moved, Created, Deleted, Recycled, Merged, Skipped, Failed, Cancelled };
struct Outcome {
    domain::Path source;
    domain::Path target;
    Result result;
    std::string detail;
};

struct CopyReport {
    std::vector<Outcome> items;
    bool cancelled = false;
    Phase phase() const;
};

// Only the transfer worker calls these. checkpoint() may wait for resume.
struct CopyControl {
    virtual ~CopyControl() = default;
    virtual bool checkpoint() = 0;
    virtual void progress(const Progress&) = 0;
    virtual Answer decide(const Conflict&) = 0;
};

struct ITrash {
    virtual ~ITrash() = default;
    virtual void recycle(const domain::Path&) const = 0;
};

struct ICopyEngine {
    virtual ~ICopyEngine() = default;
    virtual CopyReport run(const CopyPlan&, CopyControl&) const = 0;
};

struct JobSnapshot {
    JobId id{};
    Operation operation = Operation::Copy;
    Phase phase = Phase::Queued;
    domain::Location destination;
    Progress progress;
    std::uint64_t question = 0;
    std::optional<Conflict> conflict;
    std::shared_ptr<const CopyReport> report;
    bool live() const { return !report; }
};

// One independent FIFO worker. Clients obtain immutable snapshots, so Qt
// never invokes a worker callback or waits on filesystem work to redraw.
class CopyQueue {
public:
    explicit CopyQueue(const ICopyEngine&);
    ~CopyQueue();
    CopyQueue(const CopyQueue&) = delete;
    CopyQueue& operator=(const CopyQueue&) = delete;

    JobId submit(CopyPlan);
    std::vector<JobSnapshot> snapshots() const;
    bool pause(JobId, bool);
    bool cancel(JobId);
    void cancelAll();
    bool answer(JobId, std::uint64_t question, Answer);
    void clearFinished();

private:
    struct Impl;
    std::unique_ptr<Impl> impl_;
};
} // namespace qdc::app
