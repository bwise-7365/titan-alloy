// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#pragma once

#include <qdc/app/FileTools.hpp>
#include <QObject>
#include <QThreadPool>

namespace qdc::runtime {
// Runs the file tools on threads of their own, so that a long search does not
// keep a folder from opening.
class QtFileTasks final : public QObject, public app::IFileTasks {
public:
    explicit QtFileTasks(const app::IFileTools&);
    ~QtFileTasks() override;
    std::stop_source submit(app::FileTask, Reply) override;

private:
    const app::IFileTools& tools_;
    QThreadPool pool_;
};
} // namespace qdc::runtime

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
