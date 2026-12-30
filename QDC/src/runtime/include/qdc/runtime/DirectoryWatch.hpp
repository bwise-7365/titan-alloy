// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#pragma once

#include <qdc/app/Navigator.hpp>
#include <QFileSystemWatcher>
#include <QTimer>

namespace qdc::runtime {
// Refreshes a pane when its folder changes on disk, and tries again now and then
// while the folder cannot be read. Only the current tab of each pane is watched.
class DirectoryWatch {
public:
    DirectoryWatch(app::Workspace&, app::Navigator&);
    ~DirectoryWatch();

private:
    struct Channel {
        QFileSystemWatcher watcher;
        QTimer debounce;
        QTimer retry;
        QString path; // What the watcher is meant to watch. Empty for nothing.
        app::TabId id{};
    };
    void sync(app::Side);
    void rescan(app::Side);
    Channel& channel(app::Side side) { return channels_[static_cast<std::size_t>(side)]; }
    std::array<Channel, 2> channels_;
    app::Workspace& workspace_;
    app::Navigator& navigator_;
};
} // namespace qdc::runtime

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
