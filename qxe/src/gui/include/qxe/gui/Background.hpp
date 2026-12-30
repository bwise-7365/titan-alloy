#pragma once

#include <QFuture>
#include <QPromise>
#include <QThreadPool>
#include <memory>
#include <type_traits>
#include <utility>

namespace qxe::gui {
// Runs the work in another thread. It must not throw, and needs its own copy
// of all that it uses, as whoever asked may be gone before it ends.
template <typename Work>
QFuture<std::invoke_result_t<Work&>> inBackground(Work work) {
    // QThreadPool needs something it can copy.
    auto promise = std::make_shared<QPromise<std::invoke_result_t<Work&>>>();
    auto future = promise->future();
    promise->start();
    QThreadPool::globalInstance()->start([promise, work = std::move(work)]() mutable {
        promise->addResult(work());
        promise->finish();
    });
    return future;
}
} // namespace qxe::gui
