// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#include <qdc/runtime/QtExecutor.hpp>

namespace qdc::runtime {
QtExecutor::QtExecutor() {
    pool_.setMaxThreadCount(4);
}

QtExecutor::~QtExecutor() {
    // The controller has already requested stop. Keep the QObject alive until
    // every running worker has finished posting, then Qt drops undelivered events.
    pool_.clear();
    pool_.waitForDone();
}

std::stop_source QtExecutor::submit(Work work, Reply reply) {
    std::stop_source source;
    pool_.start([this, work = std::move(work), reply = std::move(reply),
                 token = source.get_token()]() mutable {
        app::ListResult result = app::Cancelled{};

        // The request may have been withdrawn while it waited for a thread.
        if (!token.stop_requested()) {
            result = work(token);
        }

        QMetaObject::invokeMethod(this, [reply = std::move(reply), result = std::move(result)]() mutable {
            reply(std::move(result));
        }, Qt::QueuedConnection);
    });
    return source;
}
} // namespace qdc::runtime

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
