// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#pragma once

#include <qdc/app/Workspace.hpp>
#include <QObject>
#include <QThreadPool>
#include <QTimer>

namespace qdc::platform {
// Reports the drives and their free space at the start and every 30 seconds. It
// looks on a thread of its own, since a network drive may take long to answer.
class DriveMonitor final : public QObject {
public:
    explicit DriveMonitor(std::function<void(std::vector<app::Drive>)>);
    ~DriveMonitor() override;

private:
    void scan();
    std::function<void(std::vector<app::Drive>)> deliver_;
    QThreadPool pool_;
    QTimer timer_;
};
} // namespace qdc::platform

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
