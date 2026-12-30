// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#pragma once

#include "FileCopier.hpp"
#include <array>
#include <functional>

namespace qdc::local::transfer {
// Copies items into the destination, merging directories and asking about
// conflicts. A move and an extraction change some of the steps.
class TreeCopy {
public:
    TreeCopy(TransferJob&, TransferSource&, const std::set<Identity>& sources, bool verify);
    virtual ~TreeCopy() = default;
    TreeCopy(const TreeCopy&) = delete;
    TreeCopy& operator=(const TreeCopy&) = delete;

    void copyAll(const std::vector<SelectedItem>&);

protected:
    // Where an item goes, once any conflict there is settled.
    struct Destination {
        Path path;
        std::optional<FileStamp> existing{};
        bool caseOnly = false; // A rename that changes only upper and lower case.
    };

    void copy(const Node&, const Path& target, const FileStamp& parent);

    // Reports the result of one item. The step returns false for a skipped item.
    void attempt(const Node&, const Path& target, const std::function<bool(Destination&)>& step);
    void checkPaths(const Node&, const Destination&, const FileStamp& parent) const;
    void copyContents(const Node&, const Destination&, const FileStamp& parent);
    FileStamp copyBytes(const Node&, const Destination&, const FileStamp& parent);
    void addOutput(const FileStamp& stamp) { outputs_.insert(key(stamp)); }

    virtual bool mayOverwrite(app::Collision) const;
    virtual bool onlyCaseDiffers(const Node&, const Destination&) const { return false; }
    virtual void place(const Node&, const Destination&, const FileStamp& parent);
    virtual void copyFile(const Node&, const Destination&, const FileStamp& parent);
    virtual void copyChild(const Node&, const Path& target, const FileStamp& parent);
    virtual void written(const Path&, const FileStamp& stamp) { addOutput(stamp); }

    TransferJob& job_;
    TransferSource& source_;

private:
    bool chooseDestination(const Node&, const FileStamp& parent, Destination&);
    app::Answer resolve(const Node&, const Destination&);
    void protectSources(const Node&, const FileStamp& existing) const;
    void rename(Destination&, const Path& newName);

    const std::set<Identity>& sources_;
    FileCopier files_;
    std::set<Identity> outputs_;
    std::array<std::optional<app::Choice>, 3> rules_{};
};

void copyItems(TransferJob&, const app::CopyAction&);
} // namespace qdc::local::transfer

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
