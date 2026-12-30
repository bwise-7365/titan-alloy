// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#pragma once

#include <qdc/app/Copy.hpp>

namespace qdc::local::transfer {
using app::CopyPlan;
using domain::FileStamp;
using domain::Path;

// Thrown when the user cancels.
struct Stop {};

// Throws if a file, or a folder's identity, is not what was seen before.
void unchanged(const FileStamp& expected, const FileStamp& actual);

// Whether the path is the directory or something below it.
bool contains(const FileStamp& directory, const Path& path);

// What every file operation shares: the request, its progress and its report.
struct TransferJob {
    TransferJob(const CopyPlan&, app::CopyControl&);

    const CopyPlan& plan;
    app::CopyControl& control;
    app::CopyReport report;
    app::Progress progress;

    // The file in progress. The target is empty during a deletion.
    Path current, currentTarget;

    // The selected item being handled, or the two folders before the first one.
    // Reports fall back on these when the paths above are empty or do not apply.
    Path itemSource, itemTarget;
    FileStamp sourceRoot{}, destinationRoot{};
    std::optional<std::uint64_t> sourceMount;
    std::vector<char> buffer;

    void check();
    void showProgress() { control.progress(progress); }
    void endPlanning();
    void addToTotal(std::uintmax_t size);
    void add(const Path& source, const Path& target, app::Result, std::string detail = {});
    void openSourceFolder();
    void checkSourceFolder() const;
};
} // namespace qdc::local::transfer

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
