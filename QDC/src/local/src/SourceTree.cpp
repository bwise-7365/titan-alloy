// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#include "SourceTree.hpp"
#include "Archive.hpp"
#include "NativeFile.hpp"
#include <stdexcept>

using std::runtime_error;
using std::set;
using std::uintmax_t;
using std::vector;

namespace qdc::local::transfer {
using app::Result;
using domain::Kind;
namespace fs = std::filesystem;

vector<SelectedItem> SourceTree::scanSelection() {
    validateSelection();
    vector<SelectedItem> selection;

    for (const auto& item : job_.plan.items) {
        job_.itemSource = job_.plan.source.path / item.name;
        job_.itemTarget = job_.plan.destination.path / item.target;
        job_.current = job_.itemSource;
        job_.currentTarget = job_.itemTarget;
        const auto before = job_.progress.total;

        try {
            selection.push_back({scanItem(item), job_.itemTarget});
        }
        catch (const std::exception& error) {
            // Scanning may have failed further down the tree. Name that entry.
            job_.progress.total = before;
            auto failedTarget = job_.itemTarget;

            if (job_.current != job_.itemSource) {
                failedTarget /= job_.current.lexically_relative(job_.itemSource);
            }

            job_.add(job_.current, failedTarget, Result::Failed, error.what());
        }
    }

    return selection;
}

void SourceTree::validateSelection() const {
    if (job_.plan.items.empty()) {
        throw runtime_error("No entries selected");
    }

    set<Path> requested;

    for (const auto& item : job_.plan.items) {
        job_.check();
        native::validateName(item.name);
        native::validateName(item.target);

        if (!requested.insert(item.target).second) {
            throw runtime_error("Duplicate destination names in this job");
        }

        if (rules_.avoidDestination && item.expected && (item.expected->kind == Kind::Directory) &&
            contains(*item.expected, job_.plan.destination.path)) {
            throw runtime_error("Cannot copy a directory into itself or a descendant");
        }
    }
}

Node SourceTree::scanItem(const app::CopyItem& item) {
    job_.check();

    if (!item.expected && rules_.requireIdentity) {
        throw runtime_error("Cannot verify identity, or unsupported link or special file");
    }

    job_.checkSourceFolder();
    const FileStamp* expected = nullptr;

    if (item.expected) {
        expected = &*item.expected;
    }

    auto node = scan(job_.itemSource, expected);

    // Items without an identity could not be tested for this before the scan.
    if (rules_.avoidDestination && (node.stamp.kind == Kind::Directory) &&
        contains(node.stamp, job_.itemTarget.parent_path())) {
        throw runtime_error("Cannot copy or move a directory into itself or a descendant");
    }

    return node;
}

Node SourceTree::scan(const Path& source, const FileStamp* expected, unsigned depth) {
    job_.current = source;
    job_.check();
    countEntry(depth);
    job_.progress.current = source;
    job_.showProgress();
    Node node{source, native::required(source), {}};
    const auto& stamp = node.stamp;

    if (rules_.oneVolume) {
        rejectMount(source, stamp);
    }

    if (expected) {
        unchanged(*expected, stamp);
    }

    const bool first = identities_.insert(key(stamp)).second;

    if (stamp.kind == Kind::File) {
        addToTotal(stamp.size);
        node.bytes = stamp.size;
        return node;
    }

    // Files may repeat, as hard links do. A repeated directory is a loop.
    if (!first || (rules_.avoidDestination && stamp.sameObject(job_.destinationRoot))) {
        throw runtime_error("Recursive or repeated directory");
    }

    scanChildren(node, depth);
    return node;
}

void SourceTree::scanChildren(Node& node, unsigned depth) {
    unchanged(node.stamp, native::directory(node.source));

    for (const auto& child : fs::directory_iterator(node.source)) {
        // An error should name the child, or this directory between children.
        job_.current = child.path();
        native::validateName(child.path().filename());
        node.children.push_back(scan(child.path(), nullptr, depth + 1));
        node.bytes += node.children.back().bytes;
        job_.current = node.source;
    }
}

void SourceTree::countEntry(unsigned depth) {
    if (depth > 256) {
        throw runtime_error("Directory tree is too deep");
    }

    ++entries_;

    if (rules_.limitForArchive && ((entries_ > archiveMemberLimit) || (depth >= archivePathDepthLimit))) {
        throw runtime_error("The selection exceeds the archive entry or folder depth limit");
    }
}

void SourceTree::addToTotal(uintmax_t size) {
    job_.addToTotal(size);

    if (rules_.limitForArchive && (job_.progress.total > archiveByteLimit)) {
        throw runtime_error("The selection exceeds 128 GiB of expanded contents");
    }
}

void SourceTree::rejectMount(const Path& path, const FileStamp& stamp) const {
    if ((stamp.volume != job_.sourceRoot.volume) ||
        (job_.sourceMount && (native::mountId(path) != job_.sourceMount))) {
        throw runtime_error("Mounted volumes inside the source are unsupported");
    }
}

void SourceTree::validate(const Node& node) const {
    validateNode(node);
    validateChildren(node, &SourceTree::validate);
}

void SourceTree::validateForRemoval(const Node& node) const {
    validateNode(node);
    native::requirePlainData(node.source);
    validateChildren(node, &SourceTree::validateForRemoval);
}

void SourceTree::validateNode(const Node& node) const {
    job_.check();
    unchanged(node.stamp, native::required(node.source));
    rejectMount(node.source, node.stamp);
}

void SourceTree::validateChildren(const Node& node, void (SourceTree::*check)(const Node&) const) const {
    if (node.stamp.kind != Kind::Directory) {
        return;
    }

    set<Path> names;

    for (const auto& child : fs::directory_iterator(node.source)) {
        names.insert(child.path().filename());
    }

    if (names.size() != node.children.size()) {
        throw runtime_error("Directory contents changed since planning");
    }

    for (const auto& child : node.children) {
        if (!names.contains(child.source.filename())) {
            throw runtime_error("Directory contents changed since planning");
        }

        (this->*check)(child);
    }
}
} // namespace qdc::local::transfer

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
