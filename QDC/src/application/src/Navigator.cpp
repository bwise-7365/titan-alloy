// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#include <qdc/app/Navigator.hpp>
#include <algorithm>

using std::optional;
using std::size_t;

namespace qdc::app {
using namespace domain;

Navigator::Navigator(Workspace& workspace, const IDirectoryReader& reader, IExecutor& executor)
    : workspace_(workspace), reader_(reader), executor_(executor) {}

Navigator::~Navigator() {
    // Replies may still arrive. They check this before they use the navigator.
    lifetime_.reset();
    for (auto& [id, task] : tasks_) {
        task.request_stop();
    }
}

void Navigator::notify(Side side) {
    if (changed) {
        changed(side);
    }

    if (watchChanged) {
        watchChanged(side);
    }
}

void Navigator::open(Side side, Location target, optional<EntryKey> highlight) {
    const auto& tab = workspace_.tab(side);
    auto intent = Intent::Open;

    // Reading the same folder again keeps the marks and adds no history.
    if (tab.location == target) {
        intent = Intent::Refresh;
    }

    request(side, target, intent, 0, std::move(highlight));
}

void Navigator::enter(Side side, const Entry& entry) {
    const auto& tab = workspace_.tab(side);

    if (!tab.location || !entry.navigable()) {
        return;
    }

    if (entry.kind == Kind::Parent) {
        up(side);
    }
    else {
        open(side, tab.location->child(entry.name));
    }
}

bool Navigator::enterArchive(Side side, const Entry& entry) {
    const auto tab = workspace_.tab(side).ready();

    if (!tab || (entry.kind != Kind::File) || !supportedArchive(entry.name)) {
        return false;
    }

    auto target = tab->location();

    if (target.archive) {
        auto& position = *target.archive;
        position.containers.push_back(position.directory / entry.name);
        position.directory.clear();
    }
    else {
        target.path /= entry.name;
        target.archive = ArchivePosition{{}, entry.stamp};
    }

    open(side, std::move(target));
    return true;
}

void Navigator::up(Side side) {
    const auto& tab = workspace_.tab(side);

    if (tab.location) {
        if (auto parent = tab.location->parent()) {
            open(side, *parent);
        }
    }
}

void Navigator::back(Side side) {
    const auto& tab = workspace_.tab(side);
    if (tab.canBack()) {
        history(side, tab.position - 1);
    }
}

void Navigator::forward(Side side) {
    const auto& tab = workspace_.tab(side);
    if (tab.canForward()) {
        history(side, tab.position + 1);
    }
}

void Navigator::history(Side side, size_t index) {
    const auto& tab = workspace_.tab(side);
    if ((index < tab.history.size()) && (index != tab.position)) {
        request(side, tab.history[index], Intent::History, index);
    }
}

void Navigator::refresh(Side side) {
    if (auto location = workspace_.tab(side).location) {
        request(side, *location, Intent::Refresh);
    }
}

void Navigator::retry(Side side) {
    if (auto failed = workspace_.tab(side).failed) {
        request(side, failed->target, failed->intent, failed->historyIndex, failed->highlight);
    }
}

TabState Navigator::cloneCurrent(Side side) {
    // The listing is immutable and can be shared. All mutable view state is
    // copied by value. Outstanding reads always belong to the original tab.
    auto clone = workspace_.tab(side);
    clone.id = workspace_.allocateId();
    clone.generation = 0;
    clone.initial = clone.path();
    clone.pending.reset();
    clone.failed.reset();
    clone.error.reset();

    return clone;
}

void Navigator::cloneTab(Side side) {
    auto& pane = workspace_.pane(side);
    auto clone = cloneCurrent(side);
    pane.tabs.insert(pane.tabs.begin() + pane.selected + 1, std::move(clone));
    ++pane.selected;
    reveal(side);
}

void Navigator::selectTab(Side side, size_t index) {
    auto& pane = workspace_.pane(side);

    if (index >= pane.tabs.size()) {
        return;
    }

    if ((index == pane.selected) && (pane.current().pending || pane.current().location)) {
        return;
    }

    pane.selected = index;
    reveal(side);
}

void Navigator::reveal(Side side) {
    const auto& tab = workspace_.tab(side);

    if (tab.pending || tab.error) {
        notify(side);
    }
    else if (tab.location) {
        refresh(side); // A parked tab may have missed changes.
    }
    else if (tab.initial) {
        open(side, *tab.initial);
    }
    else {
        notify(side);
    }
}

void Navigator::closeTab(Side side, optional<size_t> index) {
    auto& pane = workspace_.pane(side);
    const auto closing = index.value_or(pane.selected);

    if ((pane.tabs.size() == 1) || (closing >= pane.tabs.size())) {
        return;
    }

    if (auto task = tasks_.extract(pane.tabs[closing].id)) {
        task.mapped().request_stop();
    }

    pane.tabs.erase(pane.tabs.begin() + closing);

    if (closing == pane.selected) {
        pane.selected = std::min(pane.selected, pane.tabs.size() - 1);
        reveal(side);
    }
    else {
        // The tabs after the closed one move up by one.
        if (closing < pane.selected) {
            --pane.selected;
        }
        notify(side);
    }
}

void Navigator::exchange() {
    std::swap(workspace_.tab(Side::Left), workspace_.tab(Side::Right));
    notify(Side::Left);
    notify(Side::Right);
}

void Navigator::equalize(Side destination) {
    const auto source = opposite(destination);

    if (!workspace_.tab(source).location) {
        return;
    }

    auto& target = workspace_.tab(destination);

    if (auto task = tasks_.extract(target.id)) {
        task.mapped().request_stop();
    }

    target = cloneCurrent(source);
    reveal(destination);
}

void Navigator::request(Side side, Location target, Intent intent, size_t index,
                        optional<EntryKey> highlight) {
    auto& tab = workspace_.tab(side);

    if (auto task = tasks_.extract(tab.id)) {
        task.mapped().request_stop();
    }

    // The new generation makes a late reply to an older request recognizable.
    Request req{tab.id, ++tab.generation, std::move(target), intent, index, std::move(highlight)};
    tab.pending = req;
    tab.error.reset();
    tab.failed.reset();
    tasks_.emplace(tab.id, executor_.submit(
        [reader = &reader_, location = req.target](std::stop_token token) {
            return reader->list(location, token);
        },
        [this, guard = std::weak_ptr(lifetime_), req](ListResult result) {
            if (!guard.expired()) {
                receive(req, std::move(result));
            }
        }));
    notify(side);
}

namespace {
// Puts a new listing into its tab. The marks survive only a refresh.
void commit(TabState& tab, const Request& req, Listing entries) {
    if (req.target.parent()) {
        Entry parent;
        parent.name = "..";
        parent.kind = Kind::Parent;
        entries.insert(entries.begin(), std::move(parent));
    }

    if (req.intent == Intent::Refresh) {
        tab.selection.retain(entries);
    }
    else {
        tab.selection = {};
        tab.filter.clear();
        tab.beforeFilter.reset();
        tab.scrollAnchor.reset();
        tab.hiddenMarks = 0;

        // After going up, put the cursor on the folder that we came from.
        if (tab.location) {
            if (auto key = req.target.childToward(*tab.location)) {
                tab.selection.moveTo(*key);
            }
        }
        if (req.intent == Intent::History) {
            tab.position = req.historyIndex;
        }
        else {
            // Opening a folder after going back drops the old way forward.
            if (!tab.history.empty()) {
                tab.history.resize(tab.position + 1);
            }
            tab.history.push_back(req.target);
            tab.position = tab.history.size() - 1;
        }
    }

    if (req.highlight) {
        tab.selection.moveTo(*req.highlight);
        tab.scrollAnchor.reset();
    }

    tab.initial.reset();
    tab.location = req.target;
    tab.listing = std::make_shared<const Listing>(std::move(entries));
}

// The tab's own folder, if the request found that it, or a parent of it, is gone.
optional<Location> deletedFolder(const TabState& tab, const Request& req, const FileError& error) {
    auto place = tab.location;

    if (!place) {
        place = tab.initial;
    }

    if (place && (error.code == std::errc::no_such_file_or_directory) &&
        ((req.target == *place) || req.target.childToward(*place))) {
        return place;
    }

    return {};
}
}

void Navigator::receive(const Request& req, ListResult result) {
    // The tab may have moved to the opposite pane since submission.
    for (auto side : {Side::Left, Side::Right}) {
        auto& pane = workspace_.pane(side);
        auto it = std::ranges::find(pane.tabs, req.tab, &TabState::id);

        // Drop the reply if the tab is gone or has asked for something else.
        if ((it == pane.tabs.end()) || (it->pending != req)) {
            continue;
        }

        tasks_.erase(req.tab);
        it->pending.reset();
        if (auto entries = std::get_if<Listing>(&result)) {
            commit(*it, req, std::move(*entries));
        }
        else if (auto error = std::get_if<FileError>(&result)) {
            readFailed(side, *it, req, std::move(*error));
            return;
        }
        if (pane.current().id == req.tab) {
            notify(side);
        }
        return;
    }
}

void Navigator::readFailed(Side side, TabState& tab, const Request& req, FileError error) {
    const bool current = workspace_.tab(side).id == req.tab;
    const auto place = deletedFolder(tab, req, error);
    const auto parent = req.target.parent();

    if (place && parent && current) {
        // Go up until a folder still exists.
        request(side, *parent, Intent::Open);
        return;
    }

    tab.failed = req;
    tab.error = std::move(error);

    if (place) {
        tab.failed->target = *place;
        tab.failed->intent = Intent::Open;

        if (tab.location) {
            tab.failed->intent = Intent::Refresh;
        }
    }

    if (current) {
        notify(side);
        if (place && driveLost) {
            // This may close the tab, so the tab must not be used afterwards.
            driveLost(side, *place);
        }
    }
}
} // namespace qdc::app

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
