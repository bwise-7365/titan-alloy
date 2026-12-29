#include <qdc/runtime/DirectoryWatch.hpp>
#include <QDir>

namespace qdc::runtime {
using app::Side;

DirectoryWatch::DirectoryWatch(app::Workspace& workspace, app::Navigator& navigator)
    : workspace_(workspace), navigator_(navigator) {
    navigator_.watchChanged = [this](Side side) { sync(side); };

    for (auto side : {Side::Left, Side::Right}) {
        auto& ch = channel(side);

        // One copy can cause many changes. Wait until they settle, then refresh once.
        ch.debounce.setSingleShot(true);
        ch.debounce.setInterval(180);
        ch.retry.setInterval(2500);
        QObject::connect(&ch.watcher, &QFileSystemWatcher::directoryChanged, &ch.debounce,
                         [&ch](const QString& path) {
            if (path == ch.path) {
                ch.debounce.start();
            }
        });
        QObject::connect(&ch.debounce, &QTimer::timeout, &ch.watcher, [this, side] { rescan(side); });
        QObject::connect(&ch.retry, &QTimer::timeout, &ch.watcher, [this, side] { rescan(side); });
        sync(side);
    }
}

DirectoryWatch::~DirectoryWatch() {
    navigator_.watchChanged = {};
}

void DirectoryWatch::sync(Side side) {
    auto& ch = channel(side);
    const auto& tab = workspace_.tab(side);
    const auto target = tab.location ? tab.location : tab.path();
    const QString path = target && target->local() ? QDir(target->path).path() : QString{};

    if ((ch.id != tab.id) || (ch.path != path)) {
        ch.debounce.stop();
        ch.retry.stop();
        if (!ch.watcher.directories().isEmpty()) {
            ch.watcher.removePaths(ch.watcher.directories());
        }
        ch.id = tab.id;
        ch.path = path;
    }

    if (tab.pending || path.isEmpty()) {
        return;
    }

    if (tab.failed) {
        if (tab.failed->target == target) {
            ch.retry.start();
        }
        else {
            ch.retry.stop();
        }
        return;
    }

    // A deleted directory loses its native watch. Attach again after recovery.
    if (!ch.watcher.directories().contains(path) && !ch.watcher.addPath(path)) {
        ch.retry.start();
    }
    else {
        ch.retry.stop();
    }
}

void DirectoryWatch::rescan(Side side) {
    const auto& tab = workspace_.tab(side);
    auto& ch = channel(side);

    if ((ch.id != tab.id) || ch.path.isEmpty()) {
        return;
    }

    // A refresh now would cancel the read in progress, so try again later.
    if (tab.pending) {
        ch.debounce.start();
        return;
    }

    if (tab.failed) {
        if (QDir(tab.failed->target.path).path() == ch.path) {
            navigator_.retry(side);
        }
    } else if (tab.location && (QDir(tab.location->path).path() == ch.path)) {
        navigator_.refresh(side);
    }
}
} // namespace qdc::runtime
