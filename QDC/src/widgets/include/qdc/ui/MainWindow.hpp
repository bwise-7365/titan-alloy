#pragma once

#include <qdc/app/Navigator.hpp>
#include <qdc/app/Copy.hpp>
#include <qdc/app/FileTools.hpp>
#include <QMainWindow>
#include <functional>
#include <memory>

namespace qdc::ui {
class MainWindow final : public QMainWindow {
public:
    using PreferencesSaver = std::function<bool(const app::Session&)>;
    MainWindow(app::Workspace&, app::Navigator&, domain::Location left, domain::Location right);
    MainWindow(app::Workspace&, app::Navigator&, const app::Session&, app::CopyQueue* copies = nullptr,
               app::IFileTasks* files = nullptr, app::ILauncher* launcher = nullptr,
               PreferencesSaver savePreferences = {});
    ~MainWindow() override;
    void setDrives(const std::vector<app::Drive>&);
    [[nodiscard]] app::Session session() const;

protected:
    void closeEvent(QCloseEvent*) override;

private:
    struct Impl;
    std::unique_ptr<Impl> impl_;
};
} // namespace qdc::ui
