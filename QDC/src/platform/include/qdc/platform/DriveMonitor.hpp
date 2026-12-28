#pragma once

#include <qdc/app/Workspace.hpp>
#include <QObject>
#include <QThreadPool>
#include <QTimer>

namespace qdc::platform {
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
