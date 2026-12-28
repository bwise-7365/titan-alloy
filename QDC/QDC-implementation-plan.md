# QDC — C++20 and Qt implementation plan

**Planning snapshot** 2026-12-27  
**Destination** `D:\repos\ghub-per\titan-alloy\QDC`  
**Behavioral reference** `D:\repos\ghub-ext\doublecmd` at `3ca516b3172db4ca86e554039e6fcd46cc3fe25f`  
**Deliverable today** This plan only. No build system, sources, binaries, or tests have been created.

## Start here next session

Build a keyboard-first, two-pane desktop file manager. Someone who knows Double Commander should be able to navigate, mark files, copy across panes and reverse direction without learning a new workflow. Use C++20, CMake, Qt 6 Widgets and small libraries with explicit dependencies. Start on Windows x64 and isolate platform services so Linux and macOS can follow.

**First session goal** Complete M0 and M1 below. Launch `qdc.exe --left <dir> --right <dir>`, navigate both real directories independently, switch with Tab, mark with Insert and Space, and verify that late directory listings cannot overwrite newer ones. Stop at a tested read-only browser. Keep mutation commands disabled until their safety tests exist. The complete local file manager is the M5 goal.

1. Open **QDC** as the working directory. Inspect its current files and Git status first. The planning session created only this document. Keep the sibling `fpwdman-qt` project and the Double Commander checkout untouched.
2. Run `git -C D:\repos\ghub-ext\doublecmd rev-parse HEAD`. If it differs, use `git -C D:\repos\ghub-ext\doublecmd show 3ca516b3172db4ca86e554039e6fcd46cc3fe25f:src/uglobs.pas` and the equivalent command for other units to recover this baseline without changing that checkout.
3. Read the walkthrough, module table and M0–M1 tasks before generating files. Track completed milestones, exact build commands, test results and unresolved differences at the end of this document as work proceeds.
4. Implement the behavior in new C++ and use original or suitably licensed artwork. The reference includes `LICENSE.md` (GPL v2) and individual source notices. Preserve provenance and review licensing before reusing code or assets or distributing a build. No QDC distribution license has been selected.

## 1. What the Pascal application does

This was a targeted static review of the local Lazarus/Free Pascal tree. The `src` tree contains 518 Pascal units with the `.pas` suffix and 126 `.lfm` form files. The application was not run. Layout, key bindings and defaults below come from source. Check exact appearance, focus, and context-sensitive behavior against a running, clean-profile reference during implementation.

All paths in this table are relative to Double Commander's `src/` at the commit above. Line numbers are navigation aids.

| Read in this order | Observed responsibility | QDC design decision |
|---|---|---|
| `doublecmd.lpr:203–251`, `fmain.pas:1120–1296,7378–7409` | Launch parameters, configuration, main form, left/right notebooks, saved tabs and command-line overrides | A single composition root builds services and restores the session. Load just the two visible tabs first. |
| `fmain.lfm:27–603,989–1524`, `uglobs.pas:2031–2078` | Physical arrangement and default component visibility | Compose the window from two instances of the same pane widget. Preserve the compact layout. |
| `fmain.pas:1349–1356,4440–4453,6871–6891`, `umaincommands.pas`, `uhotkeymanager.pas`, `uglobs.pas:1193–1348` | Actions map to `cm_*` commands. Key bindings have form and control scope. Button labels reflect the configured shortcuts. | Typed command IDs, one action per command and a focus-aware dispatcher. Keep compatibility names as data. |
| `ufileviewnotebook.pas:43–130,688–704`, `umaincommands.pas:711–717,849–864,1129–1160,1356–1386` | A page holds a view and lock metadata. New tabs clone a view. Exchange and equalize operate on the current pages. | Store per-tab state independently of the widget. Keep pane identity separate from tab and location. |
| `fileviews/ufileview.pas:1394–1416,2159–2173,3461–3487`, `fileviews/ufileviewhistory.pas:36–80` | Navigation, marked-or-current operands, source/path history and restoring the previous child | Pure navigation and selection rules with tests for each transition. |
| `fileviews/ucolumnsfileview.pas:1187–1253`, `fileviews/ufileviewwithmainctrl.pas:1040–1137,1621–1649` | Insert and Space differ. Mouse selection has an anchor. Rename-only edits the current item. | A thin custom table view translates input. Persistent marks live outside Qt row selection. |
| `fileviews/ufileviewheader.pas:120–199`, `fileviews/ufileviewwithpanels.pas:196–253`, `ucolumns.pas:862–880`, `ufilesorting.pas:647` | Clickable path, selected/total counts and bytes, five default columns and typed comparisons | A breadcrumb/editor, pane footer, table model and sorting/filtering proxy. |
| `fileviews/ufileviewworker.pas:569–630,838,1013`, `filesources/filesystem/ufilesystemlistoperation.pas:60–97` | Cancellable list operation, filtering, parent entry and handoff to the view | Asynchronous directory reads with token-checked delivery. A parent row is navigation only. |
| `filesources/ufilesource.pas:127–190`, `filesources/filesystem/ufilesystemfilesource.pas:801–819,985` | Sources advertise capabilities and construct operations including direct copy and copy-in/out. | Small provider interfaces by function. Implement local storage first. |
| `uoperationsmanager.pas:105,185,646–726`, `filesources/uoperationthread.pas:46`, `filesources/ufilesourceoperation.pas:559–618,829–873,1186` | Queues, operation handles, worker execution, pause/stop and user questions | A job service owns work independently of tabs. Dialogs present decisions on the GUI thread. |
| `fmain.pas:8012–8052`, `umaincommands.pas:4086–4098` | Active directory drives the command prompt and terminal launch | Pass a working directory to each process. Never change process-wide current directory when switching panes. |

### Trace one operation before writing code

For F5, `cm_Copy` in `umaincommands.pas:2477–2489` takes the **inactive** path. `TfrmMain.CopyFiles` in `fmain.pas:4143–4169` clones the active pane's marked entries, falling back to the current valid file. Its other overload at `3813–4019` handles confirmation, destination interpretation, provider choice and queuing. The source clears marks when the operation is accepted. F6 follows `cm_Rename` at `2502–2514` into **MoveFiles** at `fmain.pas:4020–4141,4171–4191`. F2 and Shift+F6 use `cm_RenameOnly` at `umaincommands.pas:3894–3897`.

Preserve that interaction. Split the implementation across operand selection, confirmation, job planning and execution. The Pascal main form and `uglobs.pas` combine many responsibilities that would otherwise be easy to reproduce in a single large Qt window.

## 2. Desktop behavior to preserve

### Window at a glance

```text
 Files   Mark   Commands   Network   Tabs   Favorite Tabs   Show   Configuration   Help
 [compact main toolbar with common commands]
 [left drive buttons]                      | [right drive buttons]
 [drive, free space] [home up root * =]    | [drive, free space] [home up root * =]
 [tab A] [tab B]                           | [tab C]
 [active path / clickable segments]        | [inactive path / clickable segments]
 Name          Ext   Size   Date    Attr   | Name          Ext   Size   Date    Attr
 [..]                                      | [..]
 [folder]                                  | [folder]
 report        txt    420   ...     ...    | ...
 selected / total files, folders, bytes    | selected / total files, folders, bytes
 [operation progress and queue controls when busy]
 active directory > [command line with history                                  ]
 [View] [Edit] [Copy] [Move/Rename] [Directory] [Delete] [Terminal] [Exit]
```

- Default to a roughly equal side-by-side `QSplitter`. Support stacked panes and remember divider position. The drawing is schematic. Match proportions at normal and high DPI using font metrics and layout stretch. Avoid fixed pixel geometry.
- Use `QMainWindow`, `QToolBar`, one `PaneWidget` per side, always-visible top `QTabBar`, path header, `QTableView` and a status line per pane. One table per pane can rebind to the selected tab. Never share a cursor or scroll position across tabs. Leave the optional tree, middle toolbar, log and embedded terminal off initially.
- Distinguish the active path, current row, inactive cursor and marked items. Preserve legibility with dark and light palettes, keyboard focus and a non-color mark indicator. Show folder brackets, a right-aligned size and local date/time. Start with column proportions 250/50/70/140/100 from `ucolumns.pas`. Let Name absorb extra width.
- Show a non-markable `..` outside a local root. Parent navigation highlights the directory just left. Clicking an ancestor highlights its immediate child. Right-click the path to edit, Enter to navigate, Esc to abandon. Middle-click or default double-click opens the directory hotlist. The `=` control makes **its own side** match the opposite view.
- Count visible files, directories and known bytes separately, with marked totals. Exclude `..`. Display loading, empty and unreadable states distinctly. Preserve the last good listing if navigation fails and show which requested path failed.
- Default to folders first, case-insensitive sorting and hidden/system files off (`uglobs.pas:1875–1878,1912`). Pin `..` and the folder group even on descending sorts. Compare numeric size and timestamps using raw values. Keep the exact filename including extension for file operations.

### Input contract for the Windows default profile

| Input | Expected effect |
|---|---|
| Tab, click a pane or its tab | Tab changes the active side from a file list. A click activates that side. Changing focus to a toolbar or menu keeps the last active side. |
| Arrows, Home/End, Page Up/Down | Move the cursor independently of marks. Enter or double-click descends or opens the current item. Backspace or Ctrl+PgUp goes up. |
| Insert / Space | Insert toggles a valid mark and advances unless at the last row. Space toggles without advancing by default and requests a background size calculation when marking a directory. |
| Click, Ctrl+click, Shift+click | Plain click on an unmarked row clears marks. Ctrl+click toggles, including the previous valid cursor on the first distinct Ctrl+click. Shift+click selects a range from an anchor. Right-click targets the row for context actions. |
| Ctrl+A, Ctrl+Num−, Num*, Num+, Num− | Mark all, clear all, invert, mark by mask, unmark by mask. Never mark the parent. |
| Typing / Ctrl+S / Ctrl+F | Quick search moves the cursor without hiding rows. Ctrl+F opens quick filter. Esc dismisses the active transient editor first. Alt+F7 is the separate recursive search. |
| Ctrl+R, Ctrl+., Ctrl+F3/F4/F5/F6 | Refresh, toggle hidden/system entries, sort by name/extension/date/size. Header clicks change sort direction. |
| Alt+Left/Right, Ctrl+H, Ctrl+D | Back/forward, directory history, directory hotlist. |
| Ctrl+T, Ctrl+W, Ctrl+Tab, Ctrl+Shift+Tab | Clone current view into a new active tab, close, next, previous within the active side. Keep at least one tab per side. |
| Alt+F1/F2, Ctrl+U, Alt+Z | Left/right drive chooser, exchange the two current views, make the inactive view match the active one. Preserve unrelated tabs. |
| F2 or Shift+F6 | Edit the current item's name in its own folder. A marked group must never turn this into a bulk move. |
| F3 / Shift+F3, F4 / Shift+F4 | View marked files or current file / cursor only. Edit existing / create and edit new. |
| F5 / Shift+F5, F6 | Copy to opposite directory / copy within source directory with a new name. F6 opens move/rename with opposite directory prefilled. |
| F7, F8 or Delete | Create directory in active location. Confirm deletion, defaulting to recycle. Shift+F8 or Shift+Delete reverses the configured trash preference. |
| F9, Alt+X | Launch a terminal at the active local directory, exit via the normal shutdown guard. |
| Ctrl+Enter, Ctrl+P, Alt+F8, Alt+V | Insert filename, insert path, command history, operations viewer. |

**Shortcut caveat.** The final button is named `btnF10`, but the main default hotkey table binds Exit to **Alt+X**. Render captions from actual bindings. Verify bare F10 with a running reference before assigning it. Do not borrow other file managers' defaults.

Scope file-list keys to the list. Handle Tab before normal widget focus traversal there. In editors, Delete edits text, Ctrl+A selects text and Enter commits input. Preserve AltGr and IME input. Use the same actions for menus, toolbar, context menu and bottom buttons. Show only working commands or clearly disable incomplete ones.

## 3. Module boundaries and ownership

Use a modular desktop executable with CMake libraries. Arrows below mean **may depend on**. Dependencies point inward. No runtime plugin loader is needed to implement the first providers.

```text
qdc (composition root) ──> qdc_widgets, qdc_local, qdc_runtime, qdc_platform
qdc_widgets  ─┐
qdc_local    ─┤
qdc_runtime  ─┼──> qdc_application ──> qdc_domain
qdc_platform ─┘
```

| Target / namespace | Owns | Forbidden dependencies |
|---|---|---|
| `qdc_domain` / `qdc::domain` | Value types, selection rules, history and operation policy. Standard C++20 only. | Qt, live filesystem queries, threads, UI |
| `qdc_application` / `qdc::app` | Workspace, pane and tab state, navigation and command use cases, job state machine and interfaces for outside services | Widgets, OS calls, concrete providers |
| `qdc_local` / `qdc::local` | Local directory reader, identity, metadata, local copy/move and folder creation. Use standard filesystem APIs with explicit error handling and platform-specific helpers where necessary. | Widgets and global UI state |
| `qdc_runtime` / `qdc::runtime` | Qt Core worker scheduling, queued replies, watcher debounce, preferences and session storage | Widgets, decisions about operands or overwrite policy |
| `qdc_platform` / `qdc::platform` | Native trash, open-with, drive discovery, terminal and process launching. Select Windows implementations in CMake. | Pane types or direct mutation of workspace state |
| `qdc_widgets` / `qdc::ui` | Widgets, Qt model/proxy, delegates, action bindings, dialogs, translations, focus and styling | Concrete filesystem providers, raw filesystem actions, worker ownership |
| `qdc` / `qdc::bootstrap` | `main.cpp` creates Qt, concrete services, controllers and window in lifetime order. | Business logic |

Expose only public headers in each module. Use target-specific includes, no global `using namespace` in headers, and no service locator. Prefer value types and constructor injection. Use Qt parent ownership for widgets, RAII for services and jobs, and explicit lifetime guards for queued callbacks. A controller runs on the GUI thread but has no dependency on Qt Widgets. Make its behavior testable with fake ports.

### Proposed tree

```text
QDC/
  QDC-implementation-plan.md
  CMakeLists.txt       CMakePresets.json       .gitignore       README.md
  src/
    domain/       include/qdc/domain/{Entry,Location,Selection,History}.hpp
                  src/{Selection,History}.cpp
    application/  include/qdc/app/{Workspace,Navigator,Commands,Ports}.hpp
                  src/{Workspace,Navigator,Commands}.cpp
    local/        include/qdc/local/LocalDirectoryReader.hpp   src/...
    runtime/      include/qdc/runtime/QtExecutor.hpp           src/...
    platform/     include/qdc/platform/...                     src/{win,unix}/...
    widgets/      include/qdc/ui/MainWindow.hpp
                  src/{PaneWidget,FileTableView,EntryModel,EntryProxy,ActionBinder}.*
    bootstrap/    main.cpp
  resources/      icons/     translations/
  tests/          domain/    application/    local/    widgets/    fixtures/
  docs/           parity.md
```

Give each implemented module a `CMakeLists.txt`. Introduce platform, job, and advanced feature files when first used. Keep build output under ignored `out/`. Do not create dozens of empty classes up front.

### State and port contracts

The following is design notation. Settle exact signatures alongside the first tests.

```text
Workspace     = { activeSide, left: PaneState, right: PaneState }
PaneState     = { orderedTabs, currentTabId }
TabState      = { id, location, history, cursorKey?, anchorKey?, markedKeys,
                  sortSpec, filter, scrollAnchor?, viewMode, generation,
                  pendingRequest?, listing, error? }
Location      = { sourceId, providerPath }
Entry         = { key, exactName, kind, linkInfo, size?, modified?, attributes }
ListRequest   = { tabId, generation, requestedLocation, navigationIntent }
ListReply     = { request, result: Listing | FileError | Cancelled }
OperationPlan = { jobId, kind, sourceTabId, sourceLocation, sourceEntries,
                  destination?, conflictPolicy, deletionMode? }
```

- Use strongly typed, never-recycled tab and job IDs. An `EntryKey` identifies a named child within a source and parent. Distinct hard-link names remain distinct. Never store a proxy row number, display text or `QModelIndex` as file identity. Use an additional native identity check before destructive work when available.
- For local paths use `std::filesystem::path` and native wide strings on Windows. Convert at the boundary. Preserve Unicode, UNC share roots, case and literal names. Keep display collation separate from identity. A future archive can supply a provider-specific path without treating it as a host path.
- Keep the parent row synthetic. Use separate predicates for navigation, marking and mutation. A file operation resolves **marks if present, otherwise the valid cursor**. When a filter hides marked entries, show the hidden count and require explicit review before including them. Never silently expand an operation or substitute the cursor for hidden marks.
- `IDirectoryReader::list(location, stop_token)` is blocking and worker-only. Return an explicit result, for example `std::variant<Listing, FileError, Cancelled>`. Use `std::error_code` and retain the failed operation and path. No C++23 requirement.
- `IExecutor` schedules work and returns cancellable handles. Completion is posted to the owner thread. A deterministic fake can deliver results out of order. Later introduce `IFileMutations`, `ITrash`, `ILauncher`, `ISessionStore` and `IChangeFeed`. Expose capabilities such as list, read, rename, write, recycle and execute. The UI and use cases both check capability.
- Use an `EntryModel : QAbstractTableModel` over an immutable listing, with roles for key, kind, size, modification time and mark state. A `QSortFilterProxyModel` handles visible order. Map to source keys before dispatching. Rebind the cursor by key after reset. No filesystem access from `data()`, paint or sort callbacks. A custom model provides the same contract for local, archive and search-result listings.

### Navigation and background work

1. The view emits an intent such as `GoParent(tabId)`. The navigator computes a target and optional child to highlight. Cancel the previous request, increment that tab's generation, and mark it loading. Disable operations that might address a stale location.
2. A bounded worker pool runs the reader. Check cancellation between entries. Keep slow directory reads separate from long transfer jobs. Do not recursively scan for folder sizes during a normal listing or synchronously fetch shell icons for every row.
3. On the owner thread, accept a result only if the tab still exists and both generation and target match its pending request. A hidden tab may update its own state without changing the active view. Closing a tab invalidates pending work before destroying widgets.
4. On success commit path, rows, history and cursor together. Back and forward move a history index. A new navigation drops the forward branch. Refresh preserves history and intersects marks with surviving keys. On failure retain the last good state and offer retry.
5. Watch visible local folders, coalesce bursts and rescan on change. Watch events are hints. Explicit refresh and job completion must work independently. Recheck a removed or unavailable directory. Ignore stale callbacks after navigation.
6. Cap update frequency and profile large folders. Start with a single immutable result. If measurements justify batching, give every batch the same generation check and a final completion marker.

### Job lifecycle and file safety

- Route `QAction → CommandId → workspace snapshot → confirmation → immutable OperationPlan → job queue → result → targeted refresh`. Capture both locations and exact operands before opening a dialog. Changing tabs later must never redirect a job. Show destination, count and editable target name. Clear submitted marks only on acceptance. Keep failed or skipped items available for review.
- Begin with one FIFO transfer queue. Use explicit queued, planning, running, awaiting-decision, paused, cancelling, completed, partial, failed and cancelled states. Jobs outlive tabs. Track current item, totals if known, transferred bytes and per-item outcomes. A worker posts a conflict request. A GUI decision resumes that job by ID. Cancellation must also release waiting or paused jobs.
- Check source existence and identity, same-file aliases, invalid names, recursive destinations, collisions and permissions. Handle links and Windows junctions explicitly. Do not silently traverse reparse points during recursion. Reject unsupported cases with an explanation until tested.
- Offer skip, rename, overwrite and cancel. Scope “apply to all” to the job. Stage a copy under a unique name in the destination directory, check write/close results, and publish using a platform primitive that respects the selected replacement policy. Recheck conflicts at commit time. Never truncate an existing destination in anticipation of a successful copy.
- Prefer a same-volume rename for a move. Across volumes, finish and verify the copy, recheck the source, then remove only successfully committed originals. Report a partial move if source removal fails. On cancellation clean up only job-owned temporary files. Never promise rollback of already committed items.
- Confirm recycle and permanent deletion with distinct wording. Never fall back silently to permanent deletion. Use a fake trash service in automated tests. On exit with live jobs, offer wait, cancel jobs, or return to QDC. Drain workers before destroying services.
- Use separate executable, argument vector and working directory for launches. Keep deliberate shell commands confined to the command line. Do not interpolate filenames into shell strings. Never execute a restored history item on startup.

### Session storage

Use a separate QDC configuration directory from `QStandardPaths::AppConfigLocation`. Store versioned preferences and a session document using atomic writes. Restore window geometry, splitter, active side, per-side selected tab, paths, column sizes and sort state. Keep transient marks, jobs and partially entered commands out of the saved session. Validate restored data. A missing location should show a recoverable error or a home fallback. Startup precedence is explicit command-line paths, saved session, then home. Never write Double Commander's configuration. Consider read-only import as a later feature.

## 4. CMake and Windows build recipe

The proposed baseline uses CMake 3.24+, C++20 with extensions off, Qt 6 Widgets, Qt Core and Qt Test, Ninja, and one matching compiler/Qt kit. Local paths for Qt 6.12.1 MinGW x64, MinGW 15.1, Ninja, Qt Test, the offscreen plugin and `windeployqt` were present at review time. `cmake --version` reported 4.5.2. These are observations, not a completed kit compatibility test.

Use this root CMake outline in M0. Create the named subdirectories and targets together. Add `platform` before `bootstrap` when introducing platform services.

```cmake
cmake_minimum_required(VERSION 3.24)
project(QDC VERSION 0.1.0 LANGUAGES CXX)
set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)
include(CTest)
find_package(Qt6 6.5 REQUIRED COMPONENTS Core Widgets)
foreach(module IN ITEMS domain application local runtime widgets bootstrap)
  add_subdirectory(src/${module})
endforeach()
if(BUILD_TESTING)
  find_package(Qt6 REQUIRED COMPONENTS Test)
  add_subdirectory(tests)
endif()
```

- Create `qdc_domain`, `qdc_application`, `qdc_local`, `qdc_runtime` and `qdc_widgets` as static libraries. Use `PUBLIC` only for dependencies exposed by headers. Give each module its own public `include` and private `src`. Enable `AUTOMOC` on Qt targets that need it and list headers containing `Q_OBJECT` explicitly. Avoid applying Qt code generation to the domain.
- In `src/bootstrap` use `qt_add_executable(qdc WIN32 main.cpp)` and link the concrete targets and `Qt6::Widgets` privately. Put executables in `${CMAKE_BINARY_DIR}/bin`. Set warning flags per target. Use `add_test` for each test executable, with Qt Test for input and model checks. Keep third-party downloads out of the first build.
- Commit portable configure/build/test presets for Ninja Debug and Release. Keep absolute machine paths in environment variables or ignored `CMakeUserPresets.json`. Match CLion's compiler to the Qt kit. Reconfigure in a fresh build directory when changing toolchains.

Once M0 files exist, run from PowerShell. The following direct commands also work as a diagnostic path independent of presets.

```powershell
Set-Location -LiteralPath 'D:\repos\ghub-per\titan-alloy\QDC'
$qt = 'C:\Qt\6.12.1\mingw_64'
$compiler = 'C:\Qt\Tools\mingw1510_64\bin'
$env:Path = "$compiler;$qt\bin;C:\Qt\Tools\Ninja;$env:Path"
cmake -S . -B out/debug -G Ninja -DCMAKE_BUILD_TYPE=Debug -DBUILD_TESTING=ON "-DCMAKE_PREFIX_PATH=$qt" "-DCMAKE_CXX_COMPILER=$compiler\g++.exe"
cmake --build out/debug --parallel
ctest --test-dir out/debug --output-on-failure
.\out\debug\bin\qdc.exe --left "$HOME" --right "$env:TEMP"
```

Set `QT_QPA_PLATFORM=offscreen` on headless widget tests only. Also exercise native focus, drives, drag/drop, recycle and HiDPI on an interactive Windows desktop. For a release, stage the executable, run the matching `windeployqt` on the staged file and smoke-test on a machine without a development kit.

## 5. Delivery sequence and acceptance tests

| Milestone | Implement | Evidence required before moving on |
|---|---|---|
| **M0 — Build** | Create the root and module targets, presets, test harness and two-pane shell. Parse `--left` and `--right`. | Clean configure, build and CTest pass. Both lists and a movable splitter appear. Domain builds without linking Qt. |
| **M1 — Read-only browser** | Implement state, fake and local listings, asynchronous navigation, five columns, cursor/marks, status and focus. Build the menu, toolbar and bottom action strip. | Pass the walkthrough below. No file mutations, process launches or writes to source directories. |
| **M2 — Daily navigation** | Tabs, breadcrumbs, drives, history, refresh/watchers, sorting, filter/search, masks, equalize/exchange, hotlist and session restore. | Tabs keep independent history. Filtering and descending sort preserve identity. Switching sides updates prompt. Unavailable drives and corrupt session data recover. |
| **M3 — Copy** | Queue, confirmations, progress, conflict decisions, recursive F5 and Shift+F5. Start with ordinary files then directory trees. | Verify contents in temporary fixtures. Test same-file, nested target, existing file, access denied, interrupted copy, cancel while paused and partial success. |
| **M4 — Mutations** | F2, F6, F7, F8, clipboard file URLs, drag/drop via the same planner. | Test case-only rename, same/cross-volume moves, link loops, target races, failed source removal and unavailable trash. Verify cancel always leaves existing data intact for uncommitted items. |
| **M5 — Local feature baseline** | F3 bounded text/hex preview, F4 text editor with safe save and external-editor option, file associations, F9, command history, recursive search, settings, keyboard remapping, packaging. | Complete a keyboard-only browse, view, edit, copy, move, recycle and reopen scenario. Compare with the reference and record deviations in `docs/parity.md`. |

### First implementation session checklist

- [ ] Build M0. Use `QTemporaryDir` for all test trees and isolate settings. Do not run transfer tests against the home directory or either repository.
- [ ] Write pure tests for active side, marked-or-current operands, parent exclusion and returning to the prior child. Test empty, root and inaccessible directories.
- [ ] Implement the navigator with a fake reader/executor. Request A then B, deliver B then A. Only B may appear. Repeat after tab close and while the opposite pane is active.
- [ ] Connect the local reader, model and two instances of the same pane widget. Exercise `QAbstractItemModelTester`, `QSignalSpy` and Qt key/mouse tests.
- [ ] Create fixtures `left/sub/`, `left/a.txt`, `left/b.txt`, a Unicode filename, a zero-byte file and `right/`. Enter `sub`, return with Backspace, and check the cursor. On `a.txt` press Insert then Space. Both files should be marked and the cursor should stay on `b.txt`. Tab twice. Verify independent locations, marks and totals.
- [ ] Check that a proposed copy would contain those two files and target `right/` using a pure test or fake command sink. Keep actual Copy disabled. Test a slow listing, a permission error and shutdown during loading. Record results and remaining gaps.

### Follow-on scope

After local parity, add brief/thumbnail modes, quick view, tab locks and favorites, multi-rename, directory comparison/synchronization, archive browsing, remote sources and plugins in separate milestones. Useful reference units include `fileviews/ubrieffileview.pas`, `fileviews/uthumbfileview.pas`, `uquickviewpanel.pas`, `fmultirename.pas`, `usyncdirsservice.pas`, `filesources/wcxarchive/` and `filesources/wfxplugin/`. Treat binary plugin compatibility, embedded terminals, scripting, and existing profile import as separate design decisions. No full parity claim until tested.

## Handoff log

- **2026-12-27** — Source review and planning complete. No implementation or runtime comparison yet. Start with M0 and run the M1 checklist.
