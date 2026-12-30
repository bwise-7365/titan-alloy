// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#pragma once

#include <qdc/app/Navigator.hpp>
#include <qdc/app/Copy.hpp>
#include <qdc/app/FileTools.hpp>
#include <QMainWindow>
#include <functional>
#include <memory>

namespace qdc::ui {
// The window with the two panes, the menus and the command line. It leaves out
// the features whose service is null.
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

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
