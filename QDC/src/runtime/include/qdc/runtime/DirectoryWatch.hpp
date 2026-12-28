#pragma once

#include <qdc/app/Navigator.hpp>
#include <QFileSystemWatcher>
#include <QTimer>

namespace qdc::runtime {
class DirectoryWatch {
public:
    DirectoryWatch(app::Workspace&, app::Navigator&);
    ~DirectoryWatch();

private:
    struct Channel {
        QFileSystemWatcher watcher;
        QTimer debounce;
        QTimer retry;
        QString path;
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
