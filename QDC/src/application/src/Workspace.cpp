#include <qdc/app/Workspace.hpp>
#include <algorithm>
#include <stdexcept>

namespace qdc::app {
void Session::setStart(Side side, domain::Location home, std::optional<domain::Location> overridePath) {
    auto& pane = panes.at(static_cast<std::size_t>(side));

    if (pane.selected >= pane.tabs.size()) {
        pane.selected = 0;
    }

    if (pane.tabs.empty()) {
        ViewOptions view;
        view.showHidden = preferences.filePanels.showHiddenByDefault;
        pane.tabs.push_back({std::move(home), view});
    }

    if (overridePath) {
        pane.tabs[pane.selected].location = std::move(*overridePath);
    }
}

std::optional<domain::Location> TabState::path() const {
    if (location) {
        return location;
    }

    if (pending) {
        return pending->target;
    }

    if (failed) {
        return failed->target;
    }

    return initial;
}

Workspace::Workspace(const Session& session) : hotlist(session.hotlist), active_(session.active) {
    for (std::size_t i = 0; i < panes_.size(); ++i) {
        auto& dest = panes_[i];
        const auto& source = session.panes[i];
        for (const auto& saved : source.tabs) {
            auto& tab = dest.tabs.emplace_back(allocateId());
            tab.initial = saved.location;
            tab.view = saved.view;
        }
        if (dest.tabs.empty()) {
            dest.tabs.emplace_back(allocateId()).view.showHidden = session.preferences.filePanels.showHiddenByDefault;
        }
        if (source.selected < dest.tabs.size()) {
            dest.selected = source.selected;
        }
    }
}

Session Workspace::snapshot() const {
    Session result;
    result.active = active_;
    result.hotlist = hotlist;

    for (std::size_t i = 0; i < panes_.size(); ++i) {
        const auto& source = panes_[i];
        auto& dest = result.panes[i];
        for (const auto& tab : source.tabs) {
            if (auto location = tab.path()) {
                if (source.current().id == tab.id) {
                    dest.selected = dest.tabs.size();
                }

                // A session stores only folders. For an archive, save the one that holds it.
                const auto saved = location->local() ? *location : domain::localPath(location->path.parent_path());
                dest.tabs.push_back({saved, tab.view});
            }
        }
    }

    return result;
}

Action defaultAction(Operation operation) {
    switch (operation) {
    case Operation::Copy: return CopyAction{};
    case Operation::Move: return MoveAction{};
    case Operation::Rename: return RenameAction{};
    case Operation::MakeDirectory: return MakeDirectoryAction{};
    case Operation::Recycle: return RecycleAction{};
    case Operation::Delete: return DeleteAction{};
    case Operation::CreateArchive: return CreateArchiveAction{};
    }

    throw std::invalid_argument("Unknown file operation");
}

Operation CopyPlan::operation() const {
    return std::visit([](const auto& chosen) { return chosen.operation; }, action);
}

std::optional<CopyPlan> Workspace::proposeCopy(bool within, bool cursorOnly) const {
    const auto& from = tab(active_);
    const auto& to = within ? from : tab(opposite(active_));

    if (!from.location || !to.location || !to.location->local() || from.pending || to.pending || from.error || to.error ||
        (!cursorOnly && from.hiddenMarks)) {
        return {};
    }

    const auto names = cursorOnly
        ? domain::Selection{from.selection.cursor, {}, {}}.operands()
        : from.selection.operands();

    if (names.empty()) {
        return {};
    }

    CopyPlan plan{from.id, *from.location, *to.location, {}};

    for (const auto& entry : *from.listing) {
        if (entry.markable() && (!entry.hidden || from.view.showHidden) &&
            std::ranges::binary_search(names, entry.name)) {
            plan.items.push_back({entry.name, entry.name, entry.stamp});
        }
    }

    // Refuse rather than silently leave out a marked item.
    if (plan.items.size() != names.size()) {
        return {};
    }

    std::ranges::sort(plan.items, {}, &CopyItem::name);
    return plan;
}

void Workspace::acceptCopy(const CopyPlan& plan) {
    for (auto& pane : panes_) {
        for (auto& tab : pane.tabs) {
            if ((tab.id != plan.sourceTab) || (tab.location != plan.source)) {
                continue;
            }

            // A rename uses the cursor, not the marks, so keep them.
            if (plan.operation() == Operation::Rename) {
                return;
            }
            for (const auto& item : plan.items) {
                tab.selection.marks.erase(item.name);
            }
        }
    }
}
} // namespace qdc::app
