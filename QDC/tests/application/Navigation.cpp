// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#include "../Check.hpp"
#include <qdc/app/Navigator.hpp>
#include <deque>

using namespace qdc::domain;
using namespace qdc::app;

namespace {
struct Reader final : IDirectoryReader {
    bool unplugged = false;
    ListResult list(const Location& location, std::stop_token) const override {
        if (unplugged) {
            return FileError{"Open directory", location.path,
                             std::make_error_code(std::errc::no_such_file_or_directory)};
        }

        if (location.path.filename() == "denied") {
            return FileError{"Open directory", location.path, std::make_error_code(std::errc::permission_denied)};
        }

        Listing result;

        for (const auto* name : {"sub", "a.txt", "b.txt", ".secret"}) {
            Entry entry;
            entry.name = name;
            entry.hidden = entry.name == ".secret";
            if (entry.name == "sub") {
                entry.kind = Kind::Directory;
            }
            result.push_back(entry);
        }

        return result;
    }
};

struct Executor final : IExecutor {
    struct Task {
        Work work;
        Reply reply;
        std::stop_source handle;
        // Simulate a slow backend that can complete successfully even after cancellation.
        void finish() { reply(work(handle.get_token())); }
    };
    std::deque<Task> tasks;
    std::stop_source submit(Work work, Reply reply) override {
        tasks.push_back({std::move(work), std::move(reply), {}});
        return tasks.back().handle;
    }
    void finish() { tasks.back().finish(); }
};
}

namespace {
bool refused(const Proposal& proposal, Refusal reason) {
    const auto* refusal = std::get_if<Refusal>(&proposal);
    return refusal && (*refusal == reason);
}

bool notReady(const TabState& tab, NotReady reason) {
    const auto state = tab.readiness();
    const auto* problem = std::get_if<NotReady>(&state);
    return problem && (*problem == reason) && !tab.ready() && !tab.readyLocal();
}

// Each state of the two tabs gives its own reason.
void checkReadinessAndRefusals() {
    constexpr auto left = Side::Left, right = Side::Right;
#ifdef _WIN32
    const auto root = localPath("C:/");
#else
    const auto root = localPath("/");
#endif
    const Location a{root.path / "A"}, denied{root.path / "denied"};
    Workspace state;
    Reader reader;
    Executor executor;
    Navigator nav(state, reader, executor);
    auto& source = state.tab(left);
    auto& destination = state.tab(right);

    CHECK(notReady(source, NotReady::Unavailable));
    CHECK(refused(state.proposeCopy(), Refusal::SourceUnavailable));
    nav.open(left, a);
    CHECK(notReady(source, NotReady::Loading));
    CHECK(refused(state.proposeCopy(), Refusal::SourceLoading));
    executor.finish();
    CHECK(source.readyLocal() && (source.ready()->location() == a));
    CHECK(&source.ready()->listing() == source.listing.get());

    CHECK(refused(state.proposeCopy(), Refusal::DestinationUnavailable));
    CHECK(refused(state.proposeCopy(true), Refusal::NothingSelected));
    nav.open(right, root);
    CHECK(refused(state.proposeCopy(), Refusal::DestinationLoading));
    executor.finish();
    CHECK(refused(state.proposeCopy(), Refusal::NothingSelected));
    source.selection.moveTo("..");
    CHECK(refused(state.proposeCopy(), Refusal::NothingSelected));

    source.selection.moveTo("a.txt");
    CHECK(std::holds_alternative<CopyPlan>(state.proposeCopy()));
    source.selection.toggle(".secret");
    CHECK(refused(state.proposeCopy(), Refusal::MissingItems));
    source.hiddenMarks = 1;
    CHECK(refused(state.proposeCopy(), Refusal::HiddenMarks));
    source.selection.moveTo("a.txt");
    CHECK(std::holds_alternative<CopyPlan>(state.proposeCopy(false, true))); // Marks do not matter here.
    source.selection.marks.clear();
    source.hiddenMarks = 0;

    // An archive can be copied from but not into.
    Entry archive;
    archive.name = "x.zip";
    archive.kind = Kind::File;
    CHECK(nav.enterArchive(right, archive));
    CHECK(!nav.enterArchive(right, archive)); // Still loading.
    executor.finish();
    CHECK(destination.ready() && !destination.readyLocal());
    CHECK(refused(state.proposeCopy(), Refusal::DestinationInArchive));

    // A failed read leaves the old listing in place, but the tab is not ready.
    nav.open(left, denied);
    executor.finish();
    CHECK(source.location && source.listing);
    CHECK(notReady(source, NotReady::Unavailable));
    CHECK(refused(state.proposeCopy(), Refusal::SourceUnavailable));
}
}

int main() {
    checkReadinessAndRefusals();
    constexpr auto left = Side::Left, right = Side::Right;
#ifdef _WIN32
    const auto root = localPath("C:/");
#else
    const auto root = localPath("/");
#endif
    const Location a{root.path / "A"}, b{root.path / "B"}, sub{b.path / "sub"};
    Workspace state;
    Reader reader;
    Executor executor;
    auto& tab = state.tab(left);
    CHECK(state.active() == left);
    CHECK(refused(state.proposeCopy(), Refusal::SourceUnavailable));
    int changes = 0;
    {
        Navigator nav(state, reader, executor);
        nav.changed = [&](Side) { ++changes; };
        nav.open(left, a);
        nav.open(left, b);
        CHECK(executor.tasks.front().handle.stop_requested());
        state.activate(right);
        executor.finish();
        int accepted = changes;
        executor.tasks.front().finish();
        CHECK(changes == accepted);
        CHECK((tab.location == b) && (tab.history.size() == 1));
        CHECK((state.active() == right) && !state.tab(right).location);
        nav.open(right, root);
        executor.finish();
        CHECK(state.tab(right).listing->front().kind != Kind::Parent);
        CHECK(tab.listing->front().kind == Kind::Parent);
        state.activate(left);

        nav.enter(left, tab.listing->at(1));
        executor.finish();
        CHECK(tab.location == sub);
        nav.up(left);
        executor.finish();
        CHECK((tab.location == b) && (tab.selection.cursor == "sub"));
        nav.back(left);
        executor.finish();
        CHECK((tab.location == sub) && tab.canForward());
        nav.forward(left);
        executor.finish();
        CHECK((tab.location == b) && !tab.canForward());
        nav.back(left);
        executor.finish();
        nav.open(left, a);
        executor.finish();
        CHECK(!tab.canForward());

        tab.selection.moveTo("a.txt");
        const auto single = std::get<CopyPlan>(state.proposeCopy());
        CHECK((single.items.size() == 1) && (single.items[0].name == "a.txt"));
        tab.selection.toggle("a.txt");
        tab.selection.toggle("b.txt");
        tab.selection.moveTo("sub");
        const auto plan = std::get<CopyPlan>(state.proposeCopy());
        CHECK((plan.source == a) && (plan.destination == root));
        CHECK((plan.items.size() == 2) && (plan.items[0].name == "a.txt") &&
              (plan.items[1].name == "b.txt"));
        CHECK(std::get<CopyPlan>(state.proposeCopy(true)).destination == a);
        tab.selection.toggle(".secret");
        CHECK(refused(state.proposeCopy(), Refusal::MissingItems));
        tab.selection.toggle(".secret");
        tab.selection.toggle("deleted");
        const auto history = tab.history;
        nav.refresh(left);
        CHECK(refused(state.proposeCopy(), Refusal::SourceLoading));
        executor.finish();
        CHECK((tab.history == history) && (tab.selection.marks.size() == 2));
        const auto listing = tab.listing;
        nav.open(left, {root.path / "denied"});
        executor.finish();
        CHECK((tab.location == a) && (tab.listing == listing) && (tab.history == history));
        CHECK(tab.error && (tab.error->code == std::errc::permission_denied));
        CHECK((tab.selection.cursor == "sub") && (tab.selection.marks.size() == 2));
        nav.retry(left);
        CHECK(tab.pending && !tab.error);
        executor.tasks.back().reply(Cancelled{});
        CHECK(!tab.pending && !tab.error && (tab.location == a));

        nav.open(left, b);
        auto& firstB = executor.tasks.back();
        nav.open(left, b);
        firstB.finish();
        CHECK(tab.pending && (tab.location == a));
        executor.finish();
        CHECK(tab.location == b);

        const auto original = tab.id;
        const auto originalHistory = tab.history;
        nav.closeTab(left);
        CHECK(state.tab(left).id == original);
        nav.cloneTab(left);
        executor.finish();
        const auto clone = state.tab(left).id;
        CHECK((clone != original) && (state.tab(left).history == originalHistory));
        nav.open(left, sub);
        auto& parked = executor.tasks.back();
        nav.selectTab(left, 0);
        executor.finish();
        int before = changes;
        parked.finish();
        CHECK((changes == before) && (state.tab(left).id == original));
        CHECK(state.pane(left).tabs[1].location == sub);
        CHECK(state.tab(left).history == originalHistory);
        nav.selectTab(left, 1);
        executor.finish();
        nav.history(left, 0);
        executor.finish();
        CHECK((state.tab(left).position == 0) && state.tab(left).canForward());

        nav.open(left, a);
        auto& inFlight = executor.tasks.back();
        nav.exchange();
        inFlight.finish();
        CHECK((state.tab(right).id == clone) && (state.tab(right).location == a));
        CHECK((state.tab(left).location == root) && (state.pane(left).tabs[0].id == original));
        state.tab(right).view = {2, true, true};
        state.tab(right).selection.moveTo("b.txt");
        nav.equalize(left);
        executor.finish();
        CHECK(state.tab(left).history == state.tab(right).history);
        CHECK(state.tab(left).view.descending && (state.tab(left).view.sortColumn == 2));
        CHECK(state.tab(left).selection.cursor == "b.txt");
        state.tab(left).selection.toggle("b.txt");
        CHECK(state.tab(right).selection.marks.empty());
        CHECK((state.tab(left).location == a) && (state.pane(left).tabs[0].location == b));
        nav.open(left, sub);
        auto& late = executor.tasks.back();
        nav.closeTab(left);
        CHECK((state.tab(left).id == original) && late.handle.stop_requested());
        executor.finish();
        const int afterClose = changes;
        late.finish();
        CHECK((state.tab(left).location == b) && (changes == afterClose));

        // With the whole drive gone there is nowhere to go, so report it once.
        int lost = 0;
        nav.driveLost = [&](Side side, const Location& place) { lost += (side == left) && (place == b); };
        reader.unplugged = true;
        nav.refresh(left);
        while (state.tab(left).pending) {
            executor.finish();
        }
        CHECK((state.tab(left).location == b) && state.tab(left).error && (lost == 1));
        CHECK(state.tab(left).failed->target == b);
        reader.unplugged = false;
        const auto visited = state.tab(left).history;
        nav.retry(left);
        executor.finish();
        CHECK((state.tab(left).location == b) && !state.tab(left).error);
        CHECK(state.tab(left).history == visited);
        nav.open(left, sub);
    }
    CHECK(executor.tasks.back().handle.stop_requested());
    int atShutdown = changes;
    executor.finish();
    CHECK(changes == atShutdown);
}

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
