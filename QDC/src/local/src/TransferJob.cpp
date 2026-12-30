// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#include "TransferJob.hpp"
#include "NativeFile.hpp"
#include <limits>
#include <stdexcept>

using std::optional;
using std::runtime_error;
using std::uintmax_t;

namespace qdc::local::transfer {
using domain::Kind;

void unchanged(const FileStamp& expected, const FileStamp& actual) {
    if (!expected.sameObject(actual) || ((expected.kind == Kind::File) && (expected != actual))) {
        throw runtime_error("File or directory changed since it was selected");
    }
}

bool contains(const FileStamp& directory, const Path& path) {
    for (auto current = optional{domain::localPath(path)}; current; current = current->parent()) {
        if (native::required(current->path).sameObject(directory)) {
            return true;
        }
    }

    return false;
}

TransferJob::TransferJob(const CopyPlan& input, app::CopyControl& owner)
    : plan(input), control(owner), itemSource(input.source.path), itemTarget(input.destination.path),
      buffer(256 * 1024) {}

void TransferJob::check() {
    if (!control.checkpoint()) {
        throw Stop{};
    }
}

void TransferJob::endPlanning() {
    progress.planning = false;
    showProgress();
}

void TransferJob::addToTotal(uintmax_t size) {
    if (size > std::numeric_limits<uintmax_t>::max() - progress.total) {
        throw runtime_error("Copy size exceeds the supported range");
    }

    progress.total += size;
}

void TransferJob::add(const Path& source, const Path& target, app::Result result, std::string detail) {
    report.items.push_back({source, target, result, std::move(detail)});
}

void TransferJob::openSourceFolder() {
    sourceRoot = native::directory(plan.source.path);
    sourceMount = native::mountId(plan.source.path);
}

void TransferJob::checkSourceFolder() const {
    unchanged(sourceRoot, native::directory(plan.source.path));
}
} // namespace qdc::local::transfer

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
