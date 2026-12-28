# QDC — C++20 and Qt implementation plan

**Planning snapshot** 2026-12-27  
**Destination** `D:\repos\ghub-per\titan-alloy\QDC`  
**Behavioral reference** `D:\repos\ghub-ext\doublecmd` at `3ca516b3172db4ca86e554039e6fcd46cc3fe25f`  
**Deliverable today** This plan only. No build system, sources, binaries, or tests have been created.

## Start here next session

Build a keyboard-first, two-pane desktop file manager. Someone who knows Double Commander should be able to navigate, mark files, copy across panes and reverse direction without learning a new workflow. Use C++20, CMake, Qt 6 Widgets and small libraries with explicit dependencies. Start on Windows x64 and isolate platform services so Linux and macOS can follow.

**First session goal** Complete M0 and M1 below. Launch `qdc.exe --left <dir> --right <dir>`, navigate both real directories independently, switch with Tab, mark with Insert and Space, and verify that late directory listings cannot overwrite newer ones. Stop at a tested read-only browser. Keep mutation commands disabled until their safety tests exist. The complete local file manager is the M5 goal.

1. Open **QDC** as the working directory. Inspect its current files and Git status first. The planning session created only this document. Keep the sibling `qpwdman` project and the Double Commander checkout untouched.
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
- For local paths use `std::filesystem::path` and native wide strings on Windows. Convert at the boundary. Preserve Unicode, UNC share roots, case and literal names. Keep display collation separate from identity. M6 keeps an archive's host path and file identity separate from its internal directory path.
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
- Prefer a same-volume rename for a move. Across volumes, require SHA-256 copy verification before publication and source deletion. Recheck the source and remove only successfully committed originals. Report a partial move if source removal fails. On cancellation clean up only job-owned temporary files. Never promise rollback of already committed items.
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
| **M3.1 — Copy verification** | Hash source bytes with SHA-256 during transfer. Flush and close the staging file, read it back independently and publish only if the digests match. Enable verification by default with a per-job option. Report verification progress and retry a mismatch up to three times with a fresh staging file. | Inject same-size corruption in temporary fixtures. Test successful retry, retry exhaustion, cancellation during verification, preservation of an existing destination and staging cleanup. |
| **M4 — Mutations** | F2, F6, F7, F8, clipboard file URLs, drag/drop via the same planner. | Test case-only rename, same/cross-volume moves, link loops, target races, failed source removal and unavailable trash. Verify cancel always leaves existing data intact for uncommitted items. |
| **M5 — Local feature baseline** | F3 bounded text/hex preview, F4 text editor with safe save and external-editor option, file associations, F9, command history, recursive search, settings, keyboard remapping, packaging. | Complete a keyboard-only browse, view, edit, copy, move, recycle and reopen scenario. Compare with the reference and record deviations in `docs/parity.md`. |
| **M6 — Read-only archives** | Add typed archive locations to the existing pane. Use libarchive for local ZIP, TAR, TGZ and TAR.GZ indexing and streaming. Reuse the F5 queue and require SHA-256 before publishing extracted files. | Double-click into the same pane, browse folders, return to the containing directory, then copy files and folder trees with the usual conflicts and cancellation. Exercise unsafe member paths, stale archives and verification. |
| **M7 — Archive creation** | Add Alt+F5 to create ZIP, TAR, TGZ and TAR.GZ from marked local entries or the cursor. Use the existing transfer queue, conflict handling and verified staged publication. | Create each format, reopen it and copy it back out. Check directory trees, Unicode, empty files and folders, cancellation, preservation of an existing archive, and a destination nested under a source. |
| **M8 — Nested archives** | Open a supported archive contained in another archive in the current tab. Stage inner archive bytes temporarily and use the existing index, navigation and F5 queue. | Open mixed archive formats across several layers, copy a folder out, and return to the enclosing archive with its inner file highlighted. Check unreadable inner archives and the nesting limit. |
| **M9 — Recursive directory comparison** | Compare the local folders in the two panes by relative path. Use sizes and modification times for the quick pass and optional SHA-256 for content comparison. Show read-only results with navigation to either pane. | Detect one-sided entries, type and metadata differences, and different contents with identical size and timestamps. Follow a result to either pane, including hidden files, and verify cancellation and skipped links. |
| **M10 — Configuration** | Expand the Settings popup into the four tabs in section 6. Add the file-panel display controls and file-list font settings. Extend the existing JSON preferences. | Exercise each display option independently, including both grid directions and the active and inactive pane tints in light and dark themes. Verify Apply, OK, Cancel, per-tab defaults, and restoration from existing, edited, and malformed preferences. |

### First implementation session checklist

- [x] Build M0. Use `QTemporaryDir` for all test trees and isolate settings. Do not run transfer tests against the home directory or either repository.
- [x] Write pure tests for active side, marked-or-current operands, parent exclusion and returning to the prior child. Test empty, root and inaccessible directories.
- [x] Implement the navigator with a fake reader/executor. Request A then B, deliver B then A. Only B may appear. Repeat after tab close and while the opposite pane is active.
- [x] Connect the local reader, model and two instances of the same pane widget. Exercise `QAbstractItemModelTester`, `QSignalSpy` and Qt key/mouse tests.
- [x] Create fixtures `left/sub/`, `left/a.txt`, `left/b.txt`, a Unicode filename, a zero-byte file and `right/`. Enter `sub`, return with Backspace, and check the cursor. On `a.txt` press Insert then Space. Both files should be marked and the cursor should stay on `b.txt`. Tab twice. Verify independent locations, marks and totals.
- [x] Check that a proposed copy would contain those two files and target `right/` using a pure test or fake command sink. Keep actual Copy disabled. Test a slow listing, a permission error and shutdown during loading. Record results and remaining gaps.

### Follow-on scope

After local parity, add brief/thumbnail modes, quick view, tab locks and favorites, multi-rename, directory synchronization from compare results, editing existing archives, remote sources and plugins in separate milestones. Useful reference units include `fileviews/ubrieffileview.pas`, `fileviews/uthumbfileview.pas`, `uquickviewpanel.pas`, `fmultirename.pas`, `usyncdirsservice.pas`, `filesources/wcxarchive/` and `filesources/wfxplugin/`. Treat binary plugin compatibility, embedded terminals, scripting, and existing profile import as separate design decisions. No full parity claim until tested.

## 6. Configuration (M10)

Expand the existing **Configuration → Settings** popup into a `QDialog` with a `QTabWidget`. Show the current values in editable controls, with one tab per group. Start with the everyday settings below and the controls QDC already ships. These groups represent the most useful subset of Double Commander's options for QDC's current features.

### Reference in Double Commander

These paths are relative to the pinned Double Commander `src/` tree named at the top of this plan.

| Source | What to take from it |
| --- | --- |
| `foptions.pas:347`, `foptions.pas:466` | A settings window delegates to grouped editors. QDC uses four flat tabs. |
| `frames/foptionsfilesviewscomplement.pas:82`, `frames/foptionsfilesviewscomplement.pas:107` | One setting controls system and hidden entries. Keep QDC's existing hidden-entry classification. |
| `frames/foptionscolumnsview.pas:82`, `fileviews/ucolumnsfileview.pas:1457` | Horizontal and vertical grid lines are independent controls. |
| `frames/foptionsfilepanelscolors.pas:138`, `fileviews/ufileview.pas:1371` | The pane has a second row background and a separate inactive appearance. QDC offers theme-based striping and a muted inactive background. |
| `frames/foptionsfonts.pas:183`, `frames/foptionsfonts.pas:197` | Load and save a font choice with a separate size. QDC exposes one font for both file lists. |

### Tabs and controls

| Tab | Settings and defaults |
| --- | --- |
| **File Panels** | **Show hidden files and folders** defaults to off and includes dot names and Windows hidden or system entries. **Horizontal row lines** and **Vertical column lines** are separate checkboxes, both off by default. **Alternate row colors** uses the current theme's two row backgrounds and defaults to off. **Inactive panel background** defaults to **Pale orange**. The active pane uses a subtle teal tint. **Match active pane** also uses teal for the inactive list, and **Muted** uses a subdued neutral tint. |
| **Fonts** | One file-list font for both panes, with a family selector, point size and a **Normal**, **Bold** or **Italic** style. Default to the system font. Show the resolved font when the system default is selected. |
| **Behavior** | Move the existing external-editor path and preference, command-history persistence and Trash default into this tab. |
| **Shortcuts** | Keep the existing shortcut editor and duplicate-key validation. |

**Apply** validates and saves the draft, then updates both panels without a restart. **OK** applies and closes. **Cancel** discards edits since the last successful Apply. **Restore tab defaults** resets the current tab's draft and keeps the other tabs' edits available. A save failure keeps the draft open and the last applied settings active.

Changing **Show hidden files and folders** in Settings updates all open tabs and sets the default for fresh tabs. Ctrl+. still changes the current tab only. Restore any saved per-tab visibility at startup, and copy the current visibility when cloning a tab. Applying unrelated settings preserves these overrides. Use the same display settings for local and archive lists.

### Storage and integration

Keep the existing versioned, pretty-printed UTF-8 `preferences.json` under Qt's application config directory. Group the new keys in `filePanels` and `fileListFont` objects. JSON gives readable keys and values, handles escaping, and reuses QDC's Qt parser and atomic `QSaveFile` writer. Keep current preference keys readable and retain the editor, shortcut, hotlist and command-history data when saving. Window geometry, open tabs, per-tab visibility, sort order and column widths stay in `session.json`.

Example excerpt with default values. An empty family and a null size select the system defaults.

```json
{
  "version": 1,
  "filePanels": {
    "showHiddenByDefault": false,
    "horizontalLines": false,
    "verticalLines": false,
    "alternatingRows": false,
    "inactiveBackground": "paleOrange"
  },
  "fileListFont": {
    "family": "",
    "pointSize": null,
    "style": "normal"
  }
}
```

Add typed display preferences to `qdc_application`, read and write them in `qdc_runtime`, and apply them in `qdc_widgets`. Missing keys use the current defaults. Existing explicit settings are retained according to the background migration below. Validate individual values and fall back to the system font if a stored family is unavailable. Use the existing atomic writer for immediate preference saves from the dialog.

Use the file-table delegate to draw each grid direction independently. Apply row striping and the inactive background through the table palette. The teal and orange tints follow pane focus and blend with the current light or dark theme. The previous `theme` background value maps to the orange default, and `muted` keeps its existing behavior. Keep selected rows and marked-entry indicators legible. Font changes update row height and preserve the chosen family and size when rendering marked entries.

### Acceptance checks

- Open Settings and confirm it shows the effective values in each tab. Toggle each grid direction on its own, then both together, and see the change in both file lists. Toggle row striping on and off.
- Set a different font family and size and exercise all three styles. Switch between the two panes and verify that the teal and orange backgrounds follow focus and remain distinct from alternating rows and the selection highlight.
- Test hidden files and directories, a per-tab Ctrl+. override, a cloned tab, and an existing restored session. Keep active locations, the cursor, and valid marks when applying appearance options.
- Exercise Apply, OK, Cancel, and Restore tab defaults. Restart after saving and verify a round trip. Load an older preferences file and one with invalid option values. Verify the defaults, existing shortcuts and editor settings, and behavior with an unavailable font family.

## Handoff log

- **2026-12-27** — Source review and planning complete. No implementation or runtime comparison yet. Start with M0 and run the M1 checklist.

### 2026-12-28 — M0 and M1 complete on Windows 11 x64

Double Commander HEAD was baa8568332a91600cd8e49eb7b8a2e7b3dbf6754. Used git show at the planned baseline to inspect the reference units. The reference checkout and sibling projects were untouched.

Implemented the five static libraries, composition root, two-pane browser and tests. File operations and launches remain disabled. Basic sorting, hidden visibility, path editing, history and refresh are available. Next milestone is M2. See [parity notes](docs/parity.md) for remaining differences, including fixed single tabs, recursive folder sizes and session restore.

CMake 4.5.2, Ninja, Qt 6.12.1 and MinGW 15.1.0 were used with the ignored local CMakeUserPresets.json. The [README](README.md) has the equivalent portable presets and Debian commands. The project accepts Qt 6.4 for Debian compatibility. Commands from QDC in PowerShell follow.

```powershell
cmake --preset qt-debug --fresh
cmake --build --preset qt-debug --parallel 8
ctest --preset qt-debug
cmake --preset qt-release --fresh
cmake --build --preset qt-release --parallel 8
ctest --preset qt-release
.\out\qt-release\bin\qdc.exe --left "$HOME" --right "$env:TEMP"

$env:Path = "C:\Qt\Tools\mingw1510_64\bin;C:\Qt\6.12.1\mingw_64\bin;C:\Qt\Tools\Ninja;$env:Path"
$env:QDC_TEST_SCREENSHOT = "$PWD\out\qt-debug\native.png"
.\out\qt-debug\bin\widget_tests.exe -platform windows -o out/qt-debug/native.txt,txt
```

- Both local configurations and the portable Debug recipe passed 4/4 CTest suites after correcting MinGW UNC share roots and resolving the offscreen plugin from the kit. Native Windows Qt Test reported 4 passes including setup and cleanup. The staged Release window opened and closed with exit code 0 without adding the kit to PATH.
- Tests use temporary fixtures and fake ports. Covered reversed and same-target replies, tab replacement, inactive panes, simulated permission denial, shutdown during a slow read, cursor restoration, exact operands and destination, Unicode and empty directories, counts, editor focus, mouse ranges, sorting and hidden visibility. No transfer ran.
- Tested the presets through CMake. The CLion UI was not used to build. Debian was not run because WSL and Linux container tools were unavailable. Live UNC, large-directory performance, a clean-machine deployment and a running Double Commander comparison remain unverified.

### 2026-12-28 — M2 daily navigation complete on Windows 11 x64

- Added independent tabs, lazy tab restore, clickable ancestors, drive selection and free space, history and hotlist menus, a read-only active path prompt, keyboard sorting, quick search and filtering, masks, equalize and exchange. The pinned reference's `DoTransferPath` and `TFileView.CloneTo` informed view cloning. Unrelated tabs remain intact. Replies follow the original tab ID even across pane exchanges.
- Added the `qdc_platform` volume monitor and runtime support for debounced directory watches, retry and atomic versioned settings. Only visible directories load on startup. Path arguments override the selected tab on each supplied side. The session keeps the layout, selected tabs, paths, sort and hidden settings. Marks, filters and history are transient. The hotlist is stored separately.
- Verified with CLion's CMake 4.4.2, Ninja, bundled MinGW GCC 15.2 and Qt 6.12.1. Existing Windows build directories use automatic runtime deployment. Both Debug and Release passed 5/5 CTest suites. The native Windows daily navigation suite passed all six cases plus setup and cleanup. The M1 walkthrough also passed with the new layout.

Commands from the QDC directory, using the existing CLion caches:

```powershell
$ide = "$env:LOCALAPPDATA\Programs\CLion"
$tools = "$ide\plugins\cmake\bin\cmake\win\x64\bin"
$env:Path = "C:\Qt\6.12.1\mingw_64\bin;$ide\bin\mingw\bin;$ide\bin\ninja\win\x64;$env:Path"
& "$tools\cmake.exe" --build cmake-build-debug --parallel 8
& "$tools\ctest.exe" --test-dir cmake-build-debug --output-on-failure
& "$tools\cmake.exe" --build cmake-build-release --parallel 8
& "$tools\ctest.exe" --test-dir cmake-build-release --output-on-failure
.\cmake-build-debug\bin\widget_tests.exe -platform windows -o out/debug/m2.txt,txt
.\cmake-build-debug\bin\daily_tests.exe -platform windows -v1 -o cmake-build-debug/daily-true.log,txt
```

The tests used temporary directories for session restoration, malformed JSON, path precedence and watcher recovery. Windows Qt logged a native watch warning when the test deliberately removed the watched folder. The reader detected the deletion, recovered after recreation and observed a subsequent new file. Unavailable drive navigation used a missing temporary target. No removable drive was unplugged. Debian, live shares and a live reference comparison remain unverified.

Next milestone is M3. F5 remains disabled pending copy planning, queue and safety tests. See [the controls](README.md) and [remaining parity notes](docs/parity.md).

### 2026-12-28 — M3 local copies complete on Windows 11 x64

Staged the work through M2 first with `git add -- .gitignore CMakeLists.txt CMakePresets.json README.md QDC-implementation-plan.md docs src tests`. The M2 index fingerprint was checked before and after M3. M3 is separate in the working tree.

F5 confirms marked-or-current copies to the other directory. Shift+F5 suggests new names in the source directory. Both support directory trees. The new application queue owns immutable plans, a single transfer worker, job and decision IDs, progress, cancellation and per-item reports. The local engine checks file identities, rejects unsafe paths and links, stages bytes in the target directory and checks for conflicts again before publication. Alt+V shows jobs. Exit offers wait, cancel jobs or return. See [copy behavior and limits](docs/parity.md) for the content-only semantics and remaining race limitations.

Both CLion Debug and Release passed 7/7 CTest suites. The copy engine suite reported 12 passes including setup and cleanup, with no skips. The native Windows copy workflow suite reported 6 passes including setup and cleanup. Tests used QTemporaryDir fixtures for all copies. They covered Unicode, binary and zero-byte content, hidden files, empty directories, recursive copies, hard-link aliases, junction loops, invalid and nested paths, read-only targets, partial completion, scoped conflict choices, interrupted writes, late destination changes, real staging pause/cancel/resume, queued cancellation and stale replies. UI checks covered confirmation cancellation, clear-on-accept marks, refresh without watchers, tab changes during conflict and each exit choice.

The CLion compiler needs a newer MinGW thread DLL than the Qt kit supplies. Windows deployment now sources the three compiler runtime DLLs from the selected MinGW compiler when available. Qt deployment still supplies Qt and its platform plugin.

Commands from QDC using the existing CLion caches:

```powershell
$ide = "$env:LOCALAPPDATA\Programs\CLion"
$tools = "$ide\plugins\cmake\bin\cmake\win\x64\bin"
$env:Path = "C:\Qt\6.12.1\mingw_64\bin;$ide\bin\mingw\bin;$ide\bin\ninja\win\x64;$env:Path"
& "$tools\cmake.exe" --build cmake-build-debug --parallel 8
& "$tools\ctest.exe" --test-dir cmake-build-debug --output-on-failure
& "$tools\cmake.exe" --build cmake-build-release --parallel 8
& "$tools\ctest.exe" --test-dir cmake-build-release --output-on-failure
.\cmake-build-debug\bin\copy_tests.exe -o cmake-build-debug/copy_tests.log,txt
.\cmake-build-debug\bin\copy_ui_tests.exe -platform windows -o cmake-build-debug/copy_ui_tests.log,txt
```

The Debian backend has not been run here. Live network volumes and external process races during the final OS rename remain unverified. M4 is next. Move, standalone rename, create-directory and deletion commands remain disabled.

### 2026-12-28 — M3.1 copy verification complete on Windows 11 x64

F5 and Shift+F5 enable SHA-256 verification by default. The confirmation dialog offers a per-job opt-out. The worker hashes source bytes during the copy, flushes and closes the staging file, then reopens it to calculate the second digest. The queue displays read-back and retry progress. A mismatch causes up to three retries after the initial attempt. Each retry creates a fresh staging file and rechecks the source and destination. If verification fails on the last attempt, the job reports the failure and preserves any existing destination.

Using the CLion Debug and Release commands above, both builds passed 7/7 CTest suites. The copy tests injected same-size corruption, verified recovery on the last retry, and checked cancellation, retry exhaustion, preservation of existing destinations and staging cleanup. The native Windows copy workflow also passed and verified that both copy dialogs start with verification enabled. Debian verification remains open. M4 cross-volume moves will require verification before removing the source.

### 2026-12-28 — M4 local file operations complete on Windows 11 x64

Staged all QDC work through M3.1 before starting M4. The M4 changes are in the working tree for review.

F6 moves marked items or the cursor item through the existing queue. F2 and Shift+F6 rename only the cursor item. F7 creates one directory. F8 and Delete use the saved Trash preference. The shifted shortcuts use the alternate mode. Both deletion modes confirm the selected paths. Alt+V shows progress, conflicts and per-item results. Ctrl+C and Ctrl+V exchange local file URLs, and drops use the same copy confirmation and planning path as paste.

Same-volume moves use an atomic native rename. Cross-volume moves require SHA-256 read-back verification. They recheck the planned source and verified destination before each source removal. A partial move retains the verified destination and reports any source items it could not remove. Move collisions with existing directories offer skip or rename. Cross-volume moves can change metadata and reject alternate data streams on Windows or extended attributes on Linux.

Both CLion builds passed all seven CTest suites using the Debug and Release commands in the M3 entry. The engine tests used real C: and D: temporary fixtures for cross-volume moves. They covered case-only rename, target races, junction loops, a locked source, required verification with injected corruption, alternate streams, cancellation, and unavailable Trash. The native Windows Qt workflow passed the keyboard and synthetic drop cases. Clipboard automation uses Qt's offscreen clipboard. Trash tests use a fake service. Debian, the live Recycle Bin and dragging between separate applications remain unverified. Clipboard cut and drag-to-move are outside this implementation. See [parity notes](docs/parity.md) for the remaining filesystem limits.

M5 is next.

### 2026-12-28 — M5 local feature baseline complete on Windows 11 x64

Staged the completed M4 snapshot first. The QDC index was verified against that snapshot after M5. M5 changes are in the working tree.

QDC 0.5 includes bounded F3 text and hex viewing, F4 editing and Shift+F4 creation with checked atomic saves, an external editor option, system file associations, F9 terminal launch, a command prompt and optional saved history. Alt+F7 runs cancellable recursive filename search. Settings support keyboard remaps with duplicate detection and keep existing preference data compatible. The file tools use a separate worker pool and the editor shares same-directory staging with copies.

Both CLion builds passed 8/8 CTest suites. The native Windows Qt walkthrough covered viewing, editing and saving, cross-pane copy and move, recycling through a fake service, reopening a result, and creating a text file. It checked file and command launch requests through a fake launcher and confirmed that recalling history does not execute it. A save fixture deliberately changed the source on disk and confirmed that QDC preserved those external edits.

The installed Double Commander 1.2.13 was launched with a fresh profile and fixture directories under ignored output. Its generated defaults confirmed the principal preview, edit, terminal, search and command-history bindings. Compared the command implementation with the pinned source and recorded feature and binding differences in [parity notes](docs/parity.md).

Commands from the existing CLion builds:

```powershell
cmake --build cmake-build-debug --parallel 8
ctest --test-dir cmake-build-debug --output-on-failure
cmake --build cmake-build-release --parallel 8
ctest --test-dir cmake-build-release --output-on-failure
.\cmake-build-debug\bin\local_features_tests.exe -platform windows -o cmake-build-debug/m5-native.txt,txt
cpack --config cmake-build-release/CPackConfig.cmake -C Release -B out/packages
```

The Windows ZIP includes Qt and the selected MinGW runtime. Its extracted executable reported `QDC 0.5.0` on a clean PATH. Debian packaging is configured. Native Debian, real external-editor and terminal launch interactions, and the real Recycle Bin remain unverified. No external distribution license was selected.

### 2026-12-28 — M6 read-only archives complete on Windows 11 x64

Staged M5 before starting M6. QDC 0.6 opens ZIP, TAR, TGZ and TAR.GZ archives in the current tab. The location stores the native archive file, its identity and the current member directory. The normal pane and navigator use the archive index for listings, and backing out highlights the archive in its containing folder. Session restore opens that folder for each archive tab.

F5 snapshots the selected members and queues them for copy-out to a local directory. Files stream in archive order through the existing conflict handling, staging and SHA-256 read-back. Entries with unsafe paths or ambiguous names reject the archive. Nested browsing and archive writes are follow-on work. Links, special entries and encrypted entries are skipped.

Both CLion Windows profiles passed all nine CTest suites. The native Windows archive workflow tests double-click navigation and F5 extraction. Archive fixtures cover Unicode paths, empty archives, empty folders, cancellation during verification, unsafe paths and changes to the archive after opening it. The `QDC-0.6.0-win64.zip` executable reported `QDC 0.6.0` on a clean PATH. The package includes license notices for the statically linked libarchive and zlib. Debian uses system `libarchive-dev` and still needs a native build and test run.

### 2026-12-28 — M7 archive creation

Alt+F5 and Files → Create archive pack the marked local entries or the current entry. The output extension selects ZIP, TAR or gzip-compressed TAR. The normal queue handles progress, conflicts and cancellation. QDC verifies the staged archive with SHA-256 before publication and retains an existing file if verification fails or the job is cancelled. It checks source identities and prevents an archive from being created inside its own source tree. The Windows tests created and reopened all four filename variants and compared the extracted data, including Unicode names and empty folders.

### 2026-12-28 — M8 nested archives

QDC 0.7 opens supported inner archives in the same tab and uses F5 to copy selected files and folders to disk. The location tracks the outer file identity and the inner archive path at each layer. Inner files are staged temporarily on demand. Browsing allows up to four layers including the archive on disk and limits inner archive staging to 1 GiB per job. Up at an inner archive root highlights that archive in its enclosing folder.

The Windows workflow test navigates ZIP → TGZ → TAR and copies a folder out. It also checks invalid inner data, the depth limit and a changed outer file. All nine CTest suites passed in the CLion Debug and Release profiles. Native Debian validation remains open.

### 2026-12-28 — M9 recursive directory comparison

QDC 0.8 opens a read-only comparison from Commands → Compare directories or Shift+F2. The dialog snapshots the two local folder paths and scans on the background file task pool. The quick pass compares size and modification time. SHA-256 mode compares equal-size files by content regardless of timestamp. Results include one-sided entries, differing file types, differences under the selected mode, and paths that could not be compared. The dialog can stop a scan and jump to either pane while keeping its results available.

Both Windows CLion profiles passed all ten CTest suites. The native Windows comparison tests verified Unicode paths, detection of a late-byte change with identical size and timestamps, skipped junctions, jumps to hidden results on both sides, and cancellation with a late reply. Debian validation remains open.

### 2026-12-28 — M10 configuration

Staged M9 and the configuration plan before starting M10. QDC 0.9 provides File Panels, Fonts, Behavior and Shortcuts tabs in Configuration → Settings. Apply and OK atomically save the panel and font groups in the existing `preferences.json` and apply them to the two file lists. Cancel discards the pending draft. The hidden-files preference updates open tabs when changed, and individual tab overrides can still be saved in the session. The default file lists use teal for the active pane and pale orange for the inactive pane. The tints follow focus and adapt when the theme changes. The old `theme` value loads the new orange default, and `muted` preserves the neutral inactive background.

Both Windows CLion profiles passed all eleven CTest suites. The native Settings tests verified JSON compatibility, independent separators, row striping, font settings, hidden visibility, and save failure behavior. The tint tests covered focus changes, switching between light and dark palettes, and text and selection contrast. M10 completes the scheduled Windows implementation milestones. Native Debian validation remains open.
