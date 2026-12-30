// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#include <qdc/local/LocalCopy.hpp>
#include "ArchiveCreation.hpp"
#include "Extraction.hpp"
#include "Move.hpp"
#include "NativeFile.hpp"
#include "Removal.hpp"
#include "TreeCopy.hpp"
#include <stdexcept>

using std::runtime_error;

namespace qdc::local {
using namespace transfer;
using app::Operation;
using app::Result;

namespace {
void makeDirectory(TransferJob& job) {
    if ((job.plan.source != job.plan.destination) || (job.plan.items.size() != 1)) {
        throw runtime_error("Create directory requires one name in the current folder");
    }

    const auto& name = job.plan.items.front().target;
    native::validateName(name);
    const auto target = job.plan.destination.path / name;
    job.progress.current = job.currentTarget = target;
    job.endPlanning();
    job.check();
    unchanged(job.destinationRoot, native::directory(target.parent_path()));

    if (std::filesystem::create_directory(target)) {
        job.add({}, target, Result::Created);
    }
    else {
        job.add({}, target, Result::Failed, "Directory already exists");
    }
}

// Starts the operation that the plan asks for. A new kind of action does not
// compile until it has a function here.
struct Start {
    TransferJob& job;
    const app::ITrash* trash;

    void operator()(const app::CopyAction& action) const { copyItems(job, action); }
    void operator()(const app::MoveAction&) const { moveItems(job); }
    void operator()(const app::RenameAction&) const { renameItem(job); }
    void operator()(const app::MakeDirectoryAction&) const { makeDirectory(job); }
    void operator()(const app::RecycleAction&) const { recycleItems(job, trash); }
    void operator()(const app::DeleteAction&) const { deleteItems(job); }
    void operator()(const app::CreateArchiveAction& action) const { createArchive(job, action.name); }
};

void perform(TransferJob& job, const app::ITrash* trash, const LocalDirectoryReader* reader) {
    job.check();

    if (!job.plan.destination.local()) {
        throw runtime_error("Archives are read-only destinations");
    }

    job.destinationRoot = native::directory(job.plan.destination.path);

    if (job.plan.source.archive) {
        const auto* copying = std::get_if<app::CopyAction>(&job.plan.action);

        if (!copying || copying->external) {
            throw runtime_error("Only copying out selected members is supported");
        }

        extractItems(job, reader);
        return;
    }

    job.openSourceFolder();

    std::visit(Start{job, trash}, job.plan.action);
}

// Names the file in progress if it is known, or else the whole item.
void reportCurrent(TransferJob& job, Result result, std::string detail) {
    auto source = job.current;
    auto target = job.currentTarget;

    if (source.empty()) {
        source = job.itemSource;
    }

    if (target.empty()) {
        target = job.itemTarget;
    }

    job.add(source, target, result, std::move(detail));
}
}

app::CopyReport LocalCopy::run(const app::CopyPlan& plan, app::CopyControl& control) const {
    TransferJob job(plan, control);

    try {
        perform(job, trash_, reader_);
    }
    catch (const Stop&) {
        job.report.cancelled = true;
        reportCurrent(job, Result::Cancelled, {});
    }
    catch (const std::exception& error) {
        if (plan.operation() == Operation::CreateArchive) {
            reportCurrent(job, Result::Failed, error.what());
        }
        else {
            job.add(job.itemSource, job.itemTarget, Result::Failed, error.what());
        }
    }

    return std::move(job.report);
}
} // namespace qdc::local

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
