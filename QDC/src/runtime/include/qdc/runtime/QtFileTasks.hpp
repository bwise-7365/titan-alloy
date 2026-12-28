#pragma once

#include <qdc/app/FileTools.hpp>
#include <QObject>
#include <QThreadPool>

namespace qdc::runtime {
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
