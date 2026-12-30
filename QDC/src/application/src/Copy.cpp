#include <qdc/app/Copy.hpp>
#include <algorithm>
#include <condition_variable>
#include <deque>
#include <mutex>
#include <thread>
#include <utility>

using std::lock_guard;

namespace qdc::app {
Phase CopyReport::phase() const {
    bool committed = false, failed = false, skipped = false;

    for (const auto& item : items) {
        committed |= (item.result == Result::Copied) || (item.result == Result::Created) ||
                     (item.result == Result::Moved) || (item.result == Result::Deleted) || (item.result == Result::Recycled);
        failed |= item.result == Result::Failed;
        skipped |= item.result == Result::Skipped;
    }

    if (cancelled) {
        return committed ? Phase::Partial : Phase::Cancelled;
    }

    if (failed && !committed) {
        return Phase::Failed;
    }

    return failed || skipped ? Phase::Partial : Phase::Completed;
}

struct CopyQueue::Impl {
    struct Job final : CopyControl {
        Impl& queue;
        std::unique_ptr<const CopyPlan> plan;
        JobSnapshot status;
        std::optional<Answer> answer;

        Job(Impl& owner, JobId id, CopyPlan input)
            : queue(owner), plan(std::make_unique<const CopyPlan>(std::move(input))) {
            status.id = id;
            status.operation = plan->operation();
            status.destination = plan->destination;
        }

        bool checkpoint() override {
            std::unique_lock lock(queue.mutex);
            queue.wake.wait(lock, [&] { return status.phase != Phase::Paused; });
            return status.phase != Phase::Cancelling;
        }

        void progress(const Progress& value) override {
            lock_guard lock(queue.mutex);
            status.progress = value;
            if ((status.phase == Phase::Planning) && !value.planning) {
                status.phase = Phase::Running;
            }
        }

        Answer decide(const Conflict& conflict) override {
            std::unique_lock lock(queue.mutex);
            queue.wake.wait(lock, [&] { return status.phase != Phase::Paused; });

            if (status.phase == Phase::Cancelling) {
                return {};
            }

            ++status.question;
            status.conflict = conflict;
            status.phase = Phase::AwaitingDecision;
            queue.wake.wait(lock, [&] { return answer || (status.phase == Phase::Cancelling); });
            status.conflict.reset();

            if (status.phase == Phase::Cancelling) {
                return {};
            }

            status.phase = Phase::Running;
            return *std::exchange(answer, std::nullopt);
        }

        // Called with the queue mutex held.
        void finish(CopyReport report) {
            status.phase = report.phase();
            status.report = std::make_shared<const CopyReport>(std::move(report));
            status.conflict.reset();
            plan.reset();
        }

        void cancel() {
            if (status.phase == Phase::Queued) {
                finish({{}, true});
            }
            else if (status.live()) {
                status.phase = Phase::Cancelling;
            }
        }
    };

    const ICopyEngine& engine;
    std::mutex mutex;
    std::condition_variable wake;
    std::deque<std::shared_ptr<Job>> jobs;
    std::uint64_t next = 1;
    bool stopping = false;
    std::jthread worker;

    explicit Impl(const ICopyEngine& engine) : engine(engine), worker([this] { run(); }) {}

    ~Impl() {
        lock_guard lock(mutex);
        stopping = true;

        for (auto& job : jobs) {
            job->cancel();
        }

        wake.notify_all();
        // worker is destroyed first and joins after this lock is released.
    }

    Job* find(JobId id) {
        for (const auto& job : jobs) {
            if (job->status.id == id) {
                return job.get();
            }
        }

        return nullptr;
    }

    void run() {
        std::unique_lock lock(mutex);

        while (!stopping) {
            auto pending = std::ranges::find_if(jobs, [](const auto& job) {
                return job->status.phase == Phase::Queued;
            });
            if (pending == jobs.end()) {
                wake.wait(lock);
                continue;
            }
            auto job = *pending;
            job->status.phase = Phase::Planning;

            // Work without the lock, so that the window can still read the progress.
            lock.unlock();
            CopyReport result;
            try {
                result = engine.run(*job->plan, *job);
            }
            catch (const std::exception& e) {
                result.items.push_back({job->plan->source.path, job->plan->destination.path,
                                        Result::Failed, e.what()});
            }
            lock.lock();
            job->finish(std::move(result));
        }
    }
};

CopyQueue::CopyQueue(const ICopyEngine& engine) : impl_(std::make_unique<Impl>(engine)) {}
CopyQueue::~CopyQueue() = default;

JobId CopyQueue::submit(CopyPlan plan) {
    lock_guard lock(impl_->mutex);
    const JobId id{impl_->next++};
    impl_->jobs.push_back(std::make_shared<Impl::Job>(*impl_, id, std::move(plan)));
    impl_->wake.notify_all();
    return id;
}

std::vector<JobSnapshot> CopyQueue::snapshots() const {
    lock_guard lock(impl_->mutex);
    std::vector<JobSnapshot> result;

    for (const auto& job : impl_->jobs) {
        result.push_back(job->status);
    }

    return result;
}

bool CopyQueue::pause(JobId id, bool pause) {
    lock_guard lock(impl_->mutex);
    auto* job = impl_->find(id);

    if (!job) {
        return false;
    }

    auto& status = job->status;

    if (pause && ((status.phase == Phase::Planning) || (status.phase == Phase::Running))) {
        status.phase = Phase::Paused;
    }
    else if (!pause && (status.phase == Phase::Paused)) {
        status.phase = status.progress.planning ? Phase::Planning : Phase::Running;
    }
    else {
        return false;
    }

    impl_->wake.notify_all();
    return true;
}

bool CopyQueue::cancel(JobId id) {
    lock_guard lock(impl_->mutex);
    auto* job = impl_->find(id);

    if (!job || !job->status.live()) {
        return false;
    }

    job->cancel();
    impl_->wake.notify_all();
    return true;
}

void CopyQueue::cancelAll() {
    lock_guard lock(impl_->mutex);
    for (auto& job : impl_->jobs) {
        job->cancel();
    }
    impl_->wake.notify_all();
}

bool CopyQueue::answer(JobId id, std::uint64_t question, Answer answer) {
    lock_guard lock(impl_->mutex);
    auto* job = impl_->find(id);

    if (!job || (job->status.phase != Phase::AwaitingDecision) ||
        (job->status.question != question) || job->answer) {
        return false;
    }

    job->answer = std::move(answer);
    impl_->wake.notify_all();
    return true;
}

void CopyQueue::clearFinished() {
    lock_guard lock(impl_->mutex);
    std::erase_if(impl_->jobs, [](const auto& job) { return !job->status.live(); });
}
} // namespace qdc::app
