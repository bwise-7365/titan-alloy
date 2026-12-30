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

const domain::Location& ReadyTab::location() const {
    return *tab_->location;
}

const domain::Listing& ReadyTab::listing() const {
    return *tab_->listing;
}

std::variant<ReadyTab, NotReady> TabState::readiness() const {
    if (pending) {
        return NotReady::Loading;
    }

    // After an error, the location and listing are those of an earlier read.
    if (error || !location || !listing) {
        return NotReady::Unavailable;
    }

    return ReadyTab(*this);
}

std::optional<ReadyTab> TabState::ready() const {
    const auto state = readiness();

    if (const auto* tab = std::get_if<ReadyTab>(&state)) {
        return *tab;
    }

    return {};
}

std::optional<ReadyTab> TabState::readyLocal() const {
    const auto tab = ready();

    if (tab && tab->local()) {
        return tab;
    }

    return {};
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

Proposal Workspace::proposeCopy(bool within, bool cursorOnly) const {
    const auto& from = tab(active_);
    const auto& to = within ? from : tab(opposite(active_));
    const auto sourceState = from.readiness();
    const auto destinationState = to.readiness();

    if (const auto* problem = std::get_if<NotReady>(&sourceState)) {
        return *problem == NotReady::Loading ? Refusal::SourceLoading : Refusal::SourceUnavailable;
    }

    if (const auto* problem = std::get_if<NotReady>(&destinationState)) {
        return *problem == NotReady::Loading ? Refusal::DestinationLoading : Refusal::DestinationUnavailable;
    }

    const auto& source = std::get<ReadyTab>(sourceState);
    const auto& destination = std::get<ReadyTab>(destinationState);

    if (!destination.local()) {
        return Refusal::DestinationInArchive;
    }

    if (!cursorOnly && from.hiddenMarks) {
        return Refusal::HiddenMarks;
    }

    const auto names = cursorOnly
        ? domain::Selection{from.selection.cursor, {}, {}}.operands()
        : from.selection.operands();

    if (names.empty()) {
        return Refusal::NothingSelected;
    }

    CopyPlan plan{from.id, source.location(), destination.location(), {}};

    for (const auto& entry : source.listing()) {
        if (entry.markable() && (!entry.hidden || from.view.showHidden) &&
            std::ranges::binary_search(names, entry.name)) {
            plan.items.push_back({entry.name, entry.name, entry.stamp});
        }
    }

    // Refuse rather than silently leave out a marked item.
    if (plan.items.size() != names.size()) {
        return Refusal::MissingItems;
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
