// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#include "TreeCopy.hpp"
#include "NativeFile.hpp"
#include <stdexcept>

using std::runtime_error;
using std::vector;

namespace qdc::local::transfer {
using app::Answer;
using app::Choice;
using app::Collision;
using app::Result;
using domain::Kind;

namespace {
Collision collisionType(Kind source, Kind existing) {
    if (source != existing) {
        return Collision::DifferentKind;
    }

    if (existing == Kind::Directory) {
        return Collision::Directory;
    }

    return Collision::File;
}
}

TreeCopy::TreeCopy(TransferJob& job, TransferSource& source, const std::set<Identity>& sources, bool verify)
    : job_(job), source_(source), sources_(sources), files_(job, source, verify) {}

void TreeCopy::copyAll(const vector<SelectedItem>& items) {
    for (const auto& item : items) {
        job_.itemSource = item.node.source;
        job_.itemTarget = item.target;
        copy(item.node, item.target, job_.destinationRoot);
    }
}

void TreeCopy::copy(const Node& node, const Path& target, const FileStamp& parent) {
    attempt(node, target, [&](Destination& destination) {
        if (!chooseDestination(node, parent, destination)) {
            return false;
        }

        checkPaths(node, destination, parent);
        place(node, destination, parent);
        return true;
    });
}

void TreeCopy::attempt(const Node& node, const Path& target, const std::function<bool(Destination&)>& step) {
    job_.current = job_.progress.current = source_.shown(node);
    job_.currentTarget = target;
    job_.progress.verification.reset();
    job_.progress.retry = 0;
    job_.showProgress();

    // Declared outside the try block, so that a failure names the new
    // target when the user chose one.
    Destination destination{target};

    try {
        if (!step(destination)) {
            job_.add(source_.shown(node), destination.path, Result::Skipped);
        }
    }
    catch (const std::exception& error) {
        job_.add(source_.shown(node), destination.path, Result::Failed, error.what());
    }
}

void TreeCopy::checkPaths(const Node& node, const Destination& destination, const FileStamp& parent) const {
    job_.check();
    files_.checkPaths(node, destination.path, parent, destination.existing);
}

void TreeCopy::place(const Node& node, const Destination& destination, const FileStamp& parent) {
    copyContents(node, destination, parent);
}

void TreeCopy::copyContents(const Node& node, const Destination& destination, const FileStamp& parent) {
    if (node.stamp.kind == Kind::File) {
        copyFile(node, destination, parent);
        return;
    }

    const auto& target = destination.path;

    if (!destination.existing && !std::filesystem::create_directory(target)) {
        throw runtime_error("A directory appeared at the destination");
    }

    const auto directory = native::directory(target);
    auto result = Result::Created;

    if (destination.existing) {
        unchanged(*destination.existing, directory);
        result = Result::Merged;
    }

    written(target, directory);
    job_.add(source_.shown(node), target, result);

    for (const auto& child : node.children) {
        copyChild(child, target / child.source.filename(), directory);
    }
}

void TreeCopy::copyFile(const Node& node, const Destination& destination, const FileStamp& parent) {
    written(destination.path, copyBytes(node, destination, parent));
    job_.add(source_.shown(node), destination.path, Result::Copied);
}

FileStamp TreeCopy::copyBytes(const Node& node, const Destination& destination, const FileStamp& parent) {
    return files_.copy(node, destination.path, parent, destination.existing);
}

void TreeCopy::copyChild(const Node& child, const Path& target, const FileStamp& parent) {
    copy(child, target, parent);
}

// Ask about conflicts until the target is free or may be replaced. False
// means that the user skipped the item.
bool TreeCopy::chooseDestination(const Node& node, const FileStamp& parent, Destination& destination) {
    for (;;) {
        job_.check();
        unchanged(parent, native::directory(destination.path.parent_path()));
        destination.existing = native::inspect(destination.path);

        if (!destination.existing) {
            return true;
        }

        destination.caseOnly = onlyCaseDiffers(node, destination);

        if (destination.caseOnly) {
            return true;
        }

        protectSources(node, *destination.existing);
        const auto answer = resolve(node, destination);

        switch (answer.choice) {
        case Choice::Cancel:
            throw Stop{};
        case Choice::Skip:
            return false;
        case Choice::Overwrite:
            return true;
        case Choice::Rename:
            rename(destination, answer.newName);
            break; // The new name may be taken as well, so look again.
        }
    }
}

// Never offer to replace something that this job reads or has written.
void TreeCopy::protectSources(const Node& node, const FileStamp& existing) const {
    if (sources_.contains(key(existing)) || node.stamp.sameObject(existing)) {
        throw runtime_error("Destination is a source item or an alias of one");
    }

    if (outputs_.contains(key(existing))) {
        throw runtime_error("Destination already used by this job");
    }

    if ((existing.kind == Kind::Directory) && contains(existing, job_.plan.source.path)) {
        throw runtime_error("Destination contains the source");
    }
}

Answer TreeCopy::resolve(const Node& node, const Destination& destination) {
    const auto type = collisionType(node.stamp.kind, destination.existing->kind);
    const bool allowOverwrite = mayOverwrite(type);
    auto& rule = rules_[static_cast<std::size_t>(type)];

    if (rule && ((*rule != Choice::Overwrite) || allowOverwrite)) {
        return {*rule, {}, false};
    }

    auto answer = job_.control.decide({source_.shown(node), destination.path, type, allowOverwrite});
    const bool overwrite = answer.choice == Choice::Overwrite;

    if (overwrite && !allowOverwrite) {
        throw runtime_error("This operation cannot replace the existing item");
    }

    // A new name suits only one item, so it never becomes a rule.
    if (answer.applyAll && (overwrite || (answer.choice == Choice::Skip))) {
        rule = answer.choice;
    }

    return answer;
}

// Overwriting a directory merges the two.
bool TreeCopy::mayOverwrite(Collision type) const {
    return type != Collision::DifferentKind;
}

void TreeCopy::rename(Destination& destination, const Path& newName) {
    native::validateName(newName);

    if (newName == destination.path.filename()) {
        throw runtime_error("The new name is unchanged");
    }

    destination.path = destination.path.parent_path() / newName;
    job_.currentTarget = destination.path;
}

void copyItems(TransferJob& job, const app::CopyAction& action) {
    SourceTree tree(job, {.oneVolume = false, .requireIdentity = !action.external});
    const auto items = tree.scanSelection();
    job.endPlanning();
    LocalSource source(job);
    TreeCopy(job, source, tree.identities(), action.verify).copyAll(items);
}
} // namespace qdc::local::transfer

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
