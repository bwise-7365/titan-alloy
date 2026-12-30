// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#pragma once

#include <qdc/app/Ports.hpp>
#include <qdc/domain/Selection.hpp>
#include <array>
#include <memory>
#include <map>
#include <variant>

namespace qdc::app {
enum class Side { Left, Right };
constexpr Side opposite(Side side) {
    if (side == Side::Left) {
        return Side::Right;
    }

    return Side::Left;
}

enum class TabId : std::uint64_t {};
enum class Intent { Open, Refresh, History };

// One request to read a folder for a tab. A tab has at most one at a time.
struct Request {
    TabId tab;
    std::uint64_t generation;
    domain::Location target;
    Intent intent;
    std::size_t historyIndex = 0;
    std::optional<domain::EntryKey> highlight{};
    bool operator==(const Request&) const = default;
};

struct ViewOptions {
    int sortColumn = 0;
    bool descending = false;
    bool showHidden = false;
};

struct SavedTab {
    domain::Location location;
    ViewOptions view;
};

using ColumnWidths = std::array<int, 5>;

struct SavedPane {
    std::vector<SavedTab> tabs;
    std::size_t selected = 0;
    ColumnWidths widths{}; // Zero means the default width.
};

enum class InactiveBackground { PaleOrange, MatchActive, Muted };
enum class FileListFontStyle { Normal, Bold, Italic };

struct FilePanelPreferences {
    bool showHiddenByDefault = false;
    bool horizontalLines = false;
    bool verticalLines = false;
    bool alternatingRows = false;
    InactiveBackground inactiveBackground = InactiveBackground::PaleOrange;

    // Colors are 0xRRGGBB. Empty means that QDC chooses.
    std::optional<std::uint32_t> activeColor{};
    std::optional<std::uint32_t> inactiveColor{};
    bool operator==(const FilePanelPreferences&) const = default;
};

inline constexpr int fileListFontMinPoints = 6;
inline constexpr int fileListFontMaxPoints = 72;

// An empty family or size stands for the system's own.
struct FileListFont {
    std::string family;
    std::optional<int> pointSize;
    FileListFontStyle style = FileListFontStyle::Normal;
    std::optional<std::uint32_t> textColor{};
    bool operator==(const FileListFont&) const = default;
};

struct Preferences {
    domain::Path externalEditor;
    bool preferExternalEditor = false;
    bool rememberCommands = false;
    std::vector<std::string> commandHistory;
    std::map<std::string, std::string> shortcuts;
    FilePanelPreferences filePanels{};
    FileListFont fileListFont{};
};

// Everything that QDC keeps from one run to the next.
struct Session {
    std::array<SavedPane, 2> panes;
    Side active = Side::Left;
    std::vector<domain::Location> hotlist;
    std::string geometry; // Qt's own format.
    bool stacked = false; // One pane above the other.
    bool recycleByDefault = true;
    double split = 0.5; // The first pane's share of the window.
    Preferences preferences;

    void setStart(Side, domain::Location home, std::optional<domain::Location> overridePath = {});
};

struct TabState;

// A tab whose last read succeeded, so its location and listing exist and belong
// together. It refers to the tab, so use it at once and do not store it.
class ReadyTab {
public:
    const domain::Location& location() const;
    const domain::Listing& listing() const;
    bool local() const { return location().local(); }

private:
    friend struct TabState;
    explicit ReadyTab(const TabState& tab) : tab_(&tab) {}
    const TabState* tab_;
};

enum class NotReady { Loading, Unavailable };

struct TabState {
    explicit TabState(TabId id) : id(id) {}
    TabId id;
    std::uint64_t generation = 0; // Counts the requests, so that a late reply is recognized.
    std::optional<Request> pending;
    std::optional<Request> failed; // Set together with the error.
    std::optional<FileError> error;
    std::optional<domain::Location> initial; // Where to start. Cleared by the first listing.
    std::optional<domain::Location> location; // The folder that the listing belongs to.
    std::shared_ptr<const domain::Listing> listing;
    domain::Selection selection;
    std::vector<domain::Location> history;
    std::size_t position = 0; // The current place in the history.
    ViewOptions view;
    std::string filter;
    std::optional<domain::EntryKey> beforeFilter;
    std::optional<domain::EntryKey> scrollAnchor; // The top row, once the user has scrolled.
    std::size_t hiddenMarks = 0; // Marked items that are not on the screen.

    bool canBack() const { return position > 0; }
    bool canForward() const { return position + 1 < history.size(); }

    // The folder shown, or else the one that the tab is trying to show.
    std::optional<domain::Location> path() const;

    std::variant<ReadyTab, NotReady> readiness() const;
    std::optional<ReadyTab> ready() const;
    std::optional<ReadyTab> readyLocal() const; // Empty for an archive as well.
};

// A pane always has at least one tab.
struct PaneState {
    std::vector<TabState> tabs;
    std::size_t selected = 0;
    TabState& current() { return tabs.at(selected); }
    const TabState& current() const { return tabs.at(selected); }
};

struct CopyItem {
    domain::EntryKey name;
    domain::EntryKey target; // The name at the destination.
    std::optional<domain::FileStamp> expected; // The item as it was when the user chose it.
};

enum class Operation { Copy, Move, Rename, MakeDirectory, Recycle, Delete, CreateArchive };

// Each kind of request holds only the options that apply to it.
struct CopyAction {
    static constexpr auto operation = Operation::Copy;
    bool verify = true;
    bool external = false; // The items come from another program, without stamps.
};
struct MoveAction { static constexpr auto operation = Operation::Move; };
struct RenameAction { static constexpr auto operation = Operation::Rename; };
struct MakeDirectoryAction { static constexpr auto operation = Operation::MakeDirectory; };
struct RecycleAction { static constexpr auto operation = Operation::Recycle; };
struct DeleteAction { static constexpr auto operation = Operation::Delete; };
struct CreateArchiveAction {
    static constexpr auto operation = Operation::CreateArchive;
    domain::Path name{};
};

using Action = std::variant<CopyAction, MoveAction, RenameAction, MakeDirectoryAction,
                            RecycleAction, DeleteAction, CreateArchiveAction>;
Action defaultAction(Operation);

// What the user asked for, frozen at that moment. A job checks the items against
// it, so later changes on the screen or on disk cannot change what is transferred.
struct CopyPlan {
    TabId sourceTab;
    domain::Location source;
    domain::Location destination;
    std::vector<CopyItem> items;
    Action action{};

    Operation operation() const;
};

// Why there is no plan for the selected items.
enum class Refusal { SourceLoading, SourceUnavailable, DestinationLoading, DestinationUnavailable,
                     DestinationInArchive, HiddenMarks, NothingSelected, MissingItems };
using Proposal = std::variant<CopyPlan, Refusal>;

struct Drive {
    domain::Location root;
    std::optional<std::uintmax_t> available; // Free bytes. Empty if unknown.
};

// The state of both panes. It does no file access; the Navigator does that.
class Workspace {
public:
    explicit Workspace(const Session& = {});
    Side active() const { return active_; }
    void activate(Side side) { active_ = side; }
    PaneState& pane(Side side) { return panes_[static_cast<std::size_t>(side)]; }
    const PaneState& pane(Side side) const { return panes_[static_cast<std::size_t>(side)]; }
    TabState& tab(Side side) { return pane(side).current(); }
    const TabState& tab(Side side) const { return pane(side).current(); }

    // Plans a transfer of the chosen items to the other pane, or within the same
    // folder. Only the item under the cursor counts if cursorOnly is set.
    [[nodiscard]] Proposal proposeCopy(bool within = false, bool cursorOnly = false) const;
    void acceptCopy(const CopyPlan&);
    [[nodiscard]] Session snapshot() const;
    std::vector<domain::Location> hotlist;

private:
    friend class Navigator;
    TabId allocateId() { return TabId{nextId_++}; }
    Side active_;
    std::array<PaneState, 2> panes_;
    std::uint64_t nextId_ = 1;
};
} // namespace qdc::app

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
