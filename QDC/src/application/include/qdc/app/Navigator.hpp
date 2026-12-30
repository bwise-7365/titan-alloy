// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#pragma once

#include <qdc/app/Workspace.hpp>
#include <map>

namespace qdc::app {
// Moves the tabs of both panes from place to place. Owner-thread controller.
// The reader outlives the executor and its workers.
class Navigator {
public:
    Navigator(Workspace&, const IDirectoryReader&, IExecutor&);
    ~Navigator();
    Navigator(const Navigator&) = delete;
    Navigator& operator=(const Navigator&) = delete;

    std::function<void(Side)> changed;
    std::function<void(Side)> watchChanged;
    // The current tab's folder is gone, and so is every folder above it.
    std::function<void(Side, const domain::Location&)> driveLost;

    // These act on the side's current tab. The tab shows its old listing until a
    // new one arrives, and goes on showing it if the reading fails.
    void open(Side, domain::Location, std::optional<domain::EntryKey> highlight = {});
    void enter(Side, const domain::Entry&);
    bool enterArchive(Side, const domain::Entry&); // False if it is not an archive.
    void up(Side);
    void back(Side);
    void forward(Side);
    void history(Side, std::size_t);
    void refresh(Side);
    void retry(Side); // Repeats the request that failed.

    void cloneTab(Side);
    void selectTab(Side, std::size_t);
    void closeTab(Side, std::optional<std::size_t> index = {});
    void exchange(); // Swaps the current tabs of the two panes.
    void equalize(Side destination); // Shows the opposite pane's folder here.

private:
    TabState cloneCurrent(Side);
    void notify(Side);
    void reveal(Side);
    void request(Side, domain::Location, Intent, std::size_t historyIndex = 0,
                 std::optional<domain::EntryKey> highlight = {});
    void receive(const Request&, ListResult);
    void readFailed(Side, TabState&, const Request&, FileError);
    Workspace& workspace_;
    const IDirectoryReader& reader_;
    IExecutor& executor_;
    std::map<TabId, std::stop_source> tasks_;
    std::shared_ptr<int> lifetime_ = std::make_shared<int>(); // Its value means nothing.
};
} // namespace qdc::app

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
