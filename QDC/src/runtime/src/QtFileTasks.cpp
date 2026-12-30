// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#include <qdc/runtime/QtFileTasks.hpp>

namespace qdc::runtime {
QtFileTasks::QtFileTasks(const app::IFileTools& tools) : tools_(tools) {
    pool_.setMaxThreadCount(3);
}

QtFileTasks::~QtFileTasks() {
    pool_.clear();
    pool_.waitForDone();
}

std::stop_source QtFileTasks::submit(app::FileTask task, Reply reply) {
    std::stop_source stop;
    pool_.start([this, task = std::move(task), reply = std::move(reply), token = stop.get_token()]() mutable {
        auto result = tools_.run(task, token);
        QMetaObject::invokeMethod(this, [reply = std::move(reply), result = std::move(result)]() mutable {
            reply(std::move(result));
        }, Qt::QueuedConnection);
    });

    return stop;
}
} // namespace qdc::runtime

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
