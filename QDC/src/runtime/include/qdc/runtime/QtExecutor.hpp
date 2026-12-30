// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#pragma once

#include <qdc/app/Ports.hpp>
#include <QObject>
#include <QThreadPool>

namespace qdc::runtime {
// Reads folders on up to four threads, so that one slow drive does not hold up
// the other pane. Replies arrive on the thread that owns this object.
class QtExecutor final : public QObject, public app::IExecutor {
public:
    QtExecutor();
    ~QtExecutor() override;
    std::stop_source submit(Work, Reply) override;

private:
    QThreadPool pool_;
};
} // namespace qdc::runtime

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
