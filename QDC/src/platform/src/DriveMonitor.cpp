// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#include <qdc/platform/DriveMonitor.hpp>
#include <QDir>
#include <QStorageInfo>

using std::vector;

namespace qdc::platform {
using app::Drive;

namespace {
vector<Drive> drives() {
    vector<Drive> result;
    auto append = [&](const QString& root, const QStorageInfo& disk) {
        Drive drive{domain::localPath(QDir(root).filesystemPath()), {}};
        if (disk.isReady() && (disk.bytesAvailable() >= 0)) {
            drive.available = disk.bytesAvailable();
        }
        result.push_back(std::move(drive));
    };
#ifdef Q_OS_WIN

    // Keep unavailable letters selectable. The reader reports any access error.
    for (const auto& root : QDir::drives()) {
        append(root.filePath(), QStorageInfo(root.filePath()));
    }
#else

    for (const auto& disk : QStorageInfo::mountedVolumes()) {
        if (disk.isRoot() || (disk.isReady() && (disk.bytesTotal() > 0))) {
            append(disk.rootPath(), disk);
        }
    }
#endif

    return result;
}
}

DriveMonitor::DriveMonitor(std::function<void(vector<Drive>)> deliver)
    : deliver_(std::move(deliver)) {
    pool_.setMaxThreadCount(1);
    connect(&timer_, &QTimer::timeout, this, &DriveMonitor::scan);
    timer_.start(30000);
    scan();
}

DriveMonitor::~DriveMonitor() {
    pool_.waitForDone();
}

void DriveMonitor::scan() {
    // A slow drive can hold up a scan. Do not queue another one behind it.
    if (pool_.activeThreadCount()) {
        return;
    }

    pool_.start([this] {
        QMetaObject::invokeMethod(this, [this, list = drives()] { deliver_(list); }, Qt::QueuedConnection);
    });
}
} // namespace qdc::platform

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
