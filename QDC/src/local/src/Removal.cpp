// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#include "Removal.hpp"
#include "NativeFile.hpp"
#include <functional>
#include <optional>
#include <stdexcept>

using std::runtime_error;

namespace qdc::local::transfer {
using app::Result;

namespace {
void requireIntact(const VerifiedCopy& copy) {
    native::directory(copy.target.parent_path());
    unchanged(copy.outputs.at(copy.target), native::required(copy.target));
}

// Removes the items one by one. A failure is reported and does not stop the others.
void removeItems(TransferJob& job, const std::function<void(const SourceTree&, const Node&)>& remove) {
    SourceTree tree(job, {.avoidDestination = false});
    const auto items = tree.scanSelection();
    job.endPlanning();

    for (const auto& item : items) {
        job.itemSource = item.node.source;
        job.itemTarget = item.target;
        job.current = item.node.source;
        job.currentTarget.clear();

        try {
            job.checkSourceFolder();
            tree.validate(item.node);
            remove(tree, item.node);
        }
        catch (const std::exception& error) {
            job.add(job.current, {}, Result::Failed, error.what());
        }
    }
}

void recycle(TransferJob& job, const Node& node, const app::ITrash* trash) {
    if (!trash) {
        throw runtime_error("The trash service is unavailable");
    }

    job.check();
    job.checkSourceFolder();
    unchanged(node.stamp, native::required(node.source));
    trash->recycle(node.source);

    // The service may not report every failure, so make sure that the item left.
    if (const auto remaining = native::inspect(node.source); remaining && remaining->sameObject(node.stamp)) {
        throw runtime_error("The original item is still present after the trash operation");
    }

    job.add(node.source, {}, Result::Recycled);
}
}

void removeTree(TransferJob& job, const SourceTree& tree, const Node& node, const VerifiedCopy* copy) {
    // Children go first, since only an empty directory can be removed.
    for (const auto& child : node.children) {
        if (copy) {
            const VerifiedCopy childCopy{copy->target / child.source.filename(), copy->outputs};
            removeTree(job, tree, child, &childCopy);
        }
        else {
            removeTree(job, tree, child);
        }
    }

    job.current = job.progress.current = node.source;
    job.showProgress();
    job.check();

    if (copy) {
        requireIntact(*copy);
    }

    job.checkSourceFolder();
    native::directory(node.source.parent_path());
    tree.rejectMount(node.source, node.stamp);

    if (copy) {
        native::requirePlainData(node.source);
    }

    native::remove(node.source, node.stamp);

    if (copy) {
        job.add(node.source, copy->target, Result::Moved);
    }
    else {
        job.add(node.source, {}, Result::Deleted);
    }
}

void deleteItems(TransferJob& job) {
    removeItems(job, [&job](const SourceTree& tree, const Node& node) { removeTree(job, tree, node); });
}

void recycleItems(TransferJob& job, const app::ITrash* trash) {
    removeItems(job, [&job, trash](const SourceTree&, const Node& node) { recycle(job, node, trash); });
}
} // namespace qdc::local::transfer

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
