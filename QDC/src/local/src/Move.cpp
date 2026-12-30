// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#include "Move.hpp"
#include "NativeFile.hpp"
#include "Removal.hpp"
#include "TreeCopy.hpp"
#include <algorithm>
#include <stdexcept>

using std::runtime_error;

namespace qdc::local::transfer {
using app::Collision;
using app::Result;

namespace {
// Renames each item if it stays on its volume. Otherwise copies it, verifies
// the copy and then removes the source.
class Move : public TreeCopy {
public:
    Move(TransferJob& job, TransferSource& source, const SourceTree& tree)
        : TreeCopy(job, source, tree.identities(), true), tree_(tree) {}

protected:
    // A move replaces files but does not merge directories.
    bool mayOverwrite(Collision type) const override { return type == Collision::File; }

    bool onlyCaseDiffers(const Node& node, const Destination& destination) const override {
        return node.stamp.sameObject(*destination.existing) && native::caseAlias(node.source, destination.path);
    }

    void place(const Node& node, const Destination& destination, const FileStamp& parent) override {
        const bool replace = destination.existing && !destination.caseOnly;

        if ((node.stamp.volume == parent.volume) && native::rename(node.source, destination.path, replace)) {
            job_.progress.transferred += node.bytes;
            addOutput(node.stamp);
            job_.add(node.source, destination.path, Result::Moved);
        }
        else {
            crossVolumes(node, destination, parent);
        }
    }

    virtual void crossVolumes(const Node& node, const Destination& destination, const FileStamp& parent) {
        const auto before = job_.report.items.size();
        copied_.clear();
        tree_.validateForRemoval(node);
        copyContents(node, destination, parent);

        // Keep the entire source if any of it was not copied.
        const auto failed = [](const app::Outcome& item) { return item.result == Result::Failed; };

        if (!std::any_of(job_.report.items.begin() + static_cast<std::ptrdiff_t>(before),
                         job_.report.items.end(), failed)) {
            removeSource(node, destination.path);
        }
    }

    // The copied tree is new, so nothing else should be in it.
    void copyChild(const Node& child, const Path& target, const FileStamp& parent) override {
        attempt(child, target, [&](Destination& destination) {
            job_.check();
            unchanged(parent, native::directory(target.parent_path()));

            if (native::inspect(target)) {
                throw runtime_error("An item appeared inside the new destination tree");
            }

            checkPaths(child, destination, parent);
            copyContents(child, destination, parent);
            return true;
        });
    }

    void written(const Path& target, const FileStamp& stamp) override {
        TreeCopy::written(target, stamp);
        copied_.emplace(target, stamp);
    }

private:
    void removeSource(const Node& node, const Path& target) {
        try {
            // Do not delete a source that changed after it was copied.
            job_.checkSourceFolder();
            tree_.validateForRemoval(node);

            for (const auto& [path, stamp] : copied_) {
                job_.check();
                unchanged(stamp, native::required(path));
            }

            job_.progress.verification.reset();
            job_.progress.retry = 0;
            const VerifiedCopy copy{target, copied_};
            removeTree(job_, tree_, node, &copy);
        }
        catch (const std::exception& error) {
            job_.add(job_.current, target, Result::Failed,
                     std::string("Copy published, source removal incomplete: ") + error.what());
        }
    }

    const SourceTree& tree_;
    std::map<Path, FileStamp> copied_;
};

// Gives one item a new name in the same folder, and never replaces another.
class Rename final : public Move {
public:
    using Move::Move;

private:
    bool mayOverwrite(Collision) const override { return false; }

    void crossVolumes(const Node&, const Destination&, const FileStamp&) override {
        throw runtime_error("Rename cannot cross volumes");
    }
};

template <typename Operation>
void relocate(TransferJob& job) {
    SourceTree tree(job, {});
    const auto items = tree.scanSelection();
    job.endPlanning();
    LocalSource source(job);
    Operation(job, source, tree).copyAll(items);
}
}

void moveItems(TransferJob& job) {
    relocate<Move>(job);
}

void renameItem(TransferJob& job) {
    if ((job.plan.source.path != job.plan.destination.path) || (job.plan.items.size() != 1)) {
        throw runtime_error("Rename requires one item in the same directory");
    }

    relocate<Rename>(job);
}
} // namespace qdc::local::transfer

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
