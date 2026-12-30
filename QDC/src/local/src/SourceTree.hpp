// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#pragma once

#include "TransferJob.hpp"
#include <set>

namespace qdc::local::transfer {
using Identity = std::pair<std::uint64_t, std::uint64_t>;

// Two paths with the same key are one item, as hard links are.
inline Identity key(const FileStamp& stamp) { return {stamp.volume, stamp.index}; }

// A source file or directory as the scan found it.
struct Node {
    Path source;
    FileStamp stamp;
    std::vector<Node> children;
    std::uintmax_t bytes = 0; // Including everything below.
    std::optional<std::size_t> archiveOrdinal{}; // Only for a member of an archive.
};

struct SelectedItem {
    Node node;
    Path target;
};

// What an operation demands of its source.
struct ScanRules {
    bool oneVolume = true;           // Reject volumes mounted inside the source.
    bool avoidDestination = true;    // Reject a destination inside the source.
    bool requireIdentity = true;     // Reject items without a stamp from the listing.
    bool limitForArchive = false;
};

// Scans the selected items before anything on disk is changed, and checks
// later that they are still the same.
class SourceTree {
public:
    SourceTree(TransferJob& job, ScanRules rules) : job_(job), rules_(rules) {}

    // One bad name or target rejects the whole job. An item that cannot be read
    // is reported and left out.
    std::vector<SelectedItem> scanSelection();
    Node scan(const Path& source, const FileStamp* expected) { return scan(source, expected, 0); }

    void validate(const Node&) const;
    // Also rejects data that a copy would lose, such as alternate streams.
    void validateForRemoval(const Node&) const;
    void rejectMount(const Path&, const FileStamp&) const;

    // Every file and directory that the scan found.
    const std::set<Identity>& identities() const { return identities_; }

private:
    void validateSelection() const;
    Node scanItem(const app::CopyItem&);
    Node scan(const Path& source, const FileStamp* expected, unsigned depth);
    void scanChildren(Node&, unsigned depth);
    void countEntry(unsigned depth);
    void addToTotal(std::uintmax_t size);
    void validateNode(const Node&) const;
    void validateChildren(const Node&, void (SourceTree::*check)(const Node&) const) const;

    TransferJob& job_;
    ScanRules rules_;
    std::set<Identity> identities_;
    std::size_t entries_ = 0;
};
} // namespace qdc::local::transfer

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
