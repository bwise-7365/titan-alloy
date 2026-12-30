#pragma once

#include <qdc/app/Ports.hpp>
#include <qdc/domain/Selection.hpp>
#include <array>
#include <memory>
#include <map>
#include <variant>

namespace qdc::app {
enum class Side { Left, Right };
constexpr Side opposite(Side side) { return side == Side::Left ? Side::Right : Side::Left; }
enum class TabId : std::uint64_t {};
enum class Intent { Open, Refresh, History };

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
    ColumnWidths widths{};
};

enum class InactiveBackground { PaleOrange, MatchActive, Muted };
enum class FileListFontStyle { Normal, Bold, Italic };

struct FilePanelPreferences {
    bool showHiddenByDefault = false;
    bool horizontalLines = false;
    bool verticalLines = false;
    bool alternatingRows = false;
    InactiveBackground inactiveBackground = InactiveBackground::PaleOrange;
    std::optional<std::uint32_t> activeColor{};
    std::optional<std::uint32_t> inactiveColor{};
    bool operator==(const FilePanelPreferences&) const = default;
};

inline constexpr int fileListFontMinPoints = 6;
inline constexpr int fileListFontMaxPoints = 72;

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

struct Session {
    std::array<SavedPane, 2> panes;
    Side active = Side::Left;
    std::vector<domain::Location> hotlist;
    std::string geometry;
    bool stacked = false;
    bool recycleByDefault = true;
    double split = 0.5;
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
    std::uint64_t generation = 0;
    std::optional<Request> pending;
    std::optional<Request> failed;
    std::optional<FileError> error;
    std::optional<domain::Location> initial;
    std::optional<domain::Location> location;
    std::shared_ptr<const domain::Listing> listing;
    domain::Selection selection;
    std::vector<domain::Location> history;
    std::size_t position = 0;
    ViewOptions view;
    std::string filter;
    std::optional<domain::EntryKey> beforeFilter;
    std::optional<domain::EntryKey> scrollAnchor;
    std::size_t hiddenMarks = 0;

    bool canBack() const { return position > 0; }
    bool canForward() const { return position + 1 < history.size(); }
    std::optional<domain::Location> path() const;

    std::variant<ReadyTab, NotReady> readiness() const;
    std::optional<ReadyTab> ready() const;
    std::optional<ReadyTab> readyLocal() const; // Empty for an archive as well.
};

struct PaneState {
    std::vector<TabState> tabs;
    std::size_t selected = 0;
    TabState& current() { return tabs.at(selected); }
    const TabState& current() const { return tabs.at(selected); }
};

struct CopyItem {
    domain::EntryKey name;
    domain::EntryKey target;
    std::optional<domain::FileStamp> expected;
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
    std::optional<std::uintmax_t> available;
};

class Workspace {
public:
    explicit Workspace(const Session& = {});
    Side active() const { return active_; }
    void activate(Side side) { active_ = side; }
    PaneState& pane(Side side) { return panes_[static_cast<std::size_t>(side)]; }
    const PaneState& pane(Side side) const { return panes_[static_cast<std::size_t>(side)]; }
    TabState& tab(Side side) { return pane(side).current(); }
    const TabState& tab(Side side) const { return pane(side).current(); }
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
