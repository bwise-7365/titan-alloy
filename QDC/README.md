# QDC

A keyboard-first, two-pane file manager written in C++20 with Qt 6 Widgets. Version 0.9 adds tabbed settings for the file panels and fonts. The [architecture document](doc/current/architecture/qdc-architecture.tex) explains how the program is organized and why. The [implementation plan](QDC-implementation-plan.md) is kept as a historical record.

## Windows 11 and CLion

Open this directory as a CMake project. Use a MinGW toolchain matching the Qt installation. On the development machine the toolchain directory is `C:\Qt\Tools\mingw1510_64`. The ignored `CMakeUserPresets.json` provides **qt-debug** and **qt-release** with Qt 6.12.1, that compiler, Ninja and local runtime deployment. Enable the desired profile in CLion's CMake settings, reload CMake and select the **qdc** target.

CLion's own profiles work as well. Each needs only its build type and directory:

| Profile | Build type | Build directory | CMake options |
| --- | --- | --- | --- |
| Debug | Debug | `cmake-build-debug` | |
| Release | Release | `cmake-build-release` | |
| RelWithDebInfo | RelWithDebInfo | `cmake-build-relwithdebinfo` | |
| Static | Release | `cmake-build-static` | `-DQDC_STATIC=ON` |

Static builds a single `qdc.exe` that needs no Qt DLLs. It always uses the compiler in `C:/Qt/Tools`, whatever the CLion toolchain is, and needs a static Qt. See [docs/static-build.md](docs/static-build.md).

Start `qdc` with `--left <dir>` and `--right <dir>` to choose the folders. Both directory arguments are optional. A supplied path replaces the selected tab on that side. Otherwise QDC restores the saved tabs or starts at home.

These PowerShell commands use the same local profiles, including the runtime DLLs and platform plugin next to the executable.

```powershell
cmake --preset qt-debug
cmake --build --preset qt-debug --parallel 8
ctest --preset qt-debug
.\out\qt-debug\bin\qdc.exe --left "$HOME" --right "$env:TEMP"
```

For native Windows x64 builds, CMake also looks under `C:\Qt\6.*` for the selected compiler's kit (`mingw_64` or `msvcYYYY_64`), newest version first. Explicit `Qt6_DIR` and `CMAKE_PREFIX_PATH` settings take precedence. In CMake GUI, use a fresh build directory when switching generators. With only MinGW Qt installed, choose Ninja and specify the MinGW C++ compiler. The Visual Studio generator requires an MSVC Qt kit.

For a fresh checkout, use the portable **debug** or **release** presets. Substitute your own matching Qt and compiler directories where necessary. Windows builds automatically run `windeployqt` from the selected Qt kit after linking. MinGW runtime DLLs come from the selected compiler so that CLion's thread library matches the executable. In the standard CLion Debug profile, the DLLs go beside `cmake-build-debug/bin/qdc.exe` and the plugin goes in `bin/platforms/`. Release uses the same layout. Set `-DQDC_DEPLOY_QT=OFF` to opt out or `-DQDC_DEPLOY_QT=ON` to override an older cached value.

```powershell
$qt = 'C:\Qt\6.12.1\mingw_64'
$compiler = 'C:\Qt\Tools\mingw1510_64\bin'
$env:Path = "$compiler;$qt\bin;C:\Qt\Tools\Ninja;$env:Path"
cmake --preset debug "-DCMAKE_PREFIX_PATH=$qt" "-DCMAKE_CXX_COMPILER=$compiler\g++.exe" -DQDC_DEPLOY_QT=ON
cmake --build --preset debug --parallel 8
ctest --preset debug
.\out\debug\bin\qdc.exe --left "$HOME" --right "$env:TEMP"
```

The first Windows configure downloads pinned libarchive and zlib sources. CMake builds both statically with the selected compiler, so QDC needs no additional archive DLLs.

## Debian

Use CMake 3.24+, Ninja, GCC 12+ with C++20, libarchive 3.6+ and Qt 6.4+ with Widgets, Test and the offscreen platform plugin. The Qt minimum allows the Qt 6.4 packages on Debian 12. This configuration still needs a native Debian test run.

```sh
sudo apt update
sudo apt install build-essential cmake ninja-build libarchive-dev qt6-base-dev qt6-qpa-plugins
cmake --preset debug
cmake --build --preset debug --parallel
ctest --preset debug
./out/debug/bin/qdc --left "$HOME" --right /tmp
```

Use `release` in place of `debug` for an optimized build. CTest sets the offscreen backend only for the widget suites. A normal launch requires a graphical desktop. Change build directories when changing compilers or Qt kits.

## Getting around

| Input | Effect |
| --- | --- |
| Tab or click a pane | Change the active side. Its path is blue. |
| Arrows, Home, End, Page Up and Page Down | Move the cursor independently of marks. |
| Enter or double-click a directory | Descend. The synthetic `..` goes up. |
| Backspace or Ctrl+Page Up | Return to the parent and highlight the child just left. |
| Alt+Left / Alt+Right / Alt+Home | Back, forward or home. |
| Ctrl+T / Ctrl+W | Clone the current tab / close it. One tab always remains. |
| Ctrl+Tab / Ctrl+Shift+Tab | Cycle tabs in the active pane. |
| Click a path segment | Go to an ancestor and highlight the child just left. |
| Right-click the path or press Ctrl+L | Edit a path relative to this pane or enter an absolute path. Enter commits and Esc cancels. |
| Insert / Space | Toggle a mark and advance / toggle in place. Green checks and bold text indicate marks. |
| Ctrl+click / Shift+click | Toggle items / mark a range. |
| Ctrl+A / Ctrl+keypad minus | Mark visible items / clear marks. |
| Keypad * / + / − | Invert visible marks / mark or unmark by mask. Combine patterns with `;`, e.g. `*.cpp;*.hpp`. |
| Type or press Ctrl+S | Find a name without hiding rows. Up and Down cycle matches. |
| Ctrl+F | Filter the current tab by name. Enter returns focus to the list. Esc clears the filter. |
| Ctrl+H / Ctrl+D | Directory history / shared hotlist. Middle-click or double-click the path for the hotlist. |
| Alt+F1 / Alt+F2 | Pick a drive on the left / right. |
| Ctrl+U / Alt+Z | Exchange the current views / copy the active view to the other pane. The = button matches its own side to the opposite one. |
| Ctrl+F3 / Ctrl+F4 / Ctrl+F5 / Ctrl+F6 | Sort by name, extension, date or numeric size. Repeat to reverse. |
| Ctrl+R / Ctrl+. | Refresh or retry / toggle hidden entries. |
| Column header | Sort. Parent and directory groups stay first in both directions. |
| F3 / Shift+F3 | View marked files or the current file / view only the current file. |
| F4 / Shift+F4 | Edit the current text file / create a new text file when saved. |
| Alt+F7 | Search the active directory tree with a filename mask. |
| Shift+F2 | Compare the local directory trees in the two panes. |
| F9 | Open a terminal in the active directory. |
| Ctrl+Shift+P | Focus the command line. Enter runs the typed command. |
| Ctrl+Enter / Ctrl+P | Insert a quoted file name / directory path in the command line. |
| Alt+F8 | Recall a command into the prompt. |
| F5 / Shift+F5 | Copy into the opposite directory / copy under new names in the current directory. |
| Alt+F5 | Create an archive from selected local files or folders. |
| F6 / F2 | Move to the opposite pane / rename the current item in place. Shift+F6 also renames in place. |
| F7 | Create a directory in the active pane. |
| F8 or Delete | Confirm sending selected items to Trash. Shift+F8 or Shift+Delete uses the alternate deletion mode. |
| Ctrl+C / Ctrl+V | Put selected local file URLs on the clipboard / confirm a copy into the active pane. |
| Drag and drop | Confirm copying local files to the pane or to the directory under the pointer. |
| Alt+V | Review file operations and per-item results, or cancel a queued job. |
| Alt+X | Exit. Active jobs offer wait, cancel or return. |

The footer shows marked and visible counts, then known file bytes. Folder sizes are excluded. A failed navigation leaves the last successful listing visible. Use Retry, edit the path or choose Home to recover. No pane changes the process working directory.

## Copying files and folders

1. Mark entries with Insert or Space, or leave all marks clear to copy the current item. Hidden marks block submission until you review them. A selected directory includes its hidden children.
2. Press **F5**. Check the existing destination folder and edit the proposed names if needed. **Shift+F5** fixes the destination to the current directory and suggests new names. Cancelling this dialog keeps your marks. Accepting it clears only the submitted marks.
3. The queue processes one job at a time. You can keep browsing, exchange panes or close the original tab. Pause, resume or cancel from the progress row. **Alt+V** shows the session's jobs and their outcomes.
4. On conflict, skip, rename, overwrite a file, merge a directory or cancel the job. Applying a decision to similar conflicts lasts only for this job. Merging preserves unrelated files and asks separately about file overwrites.

By default, QDC calculates SHA-256 while reading the source and checks it against an independent read-back of the flushed staging file. A mismatch triggers up to three retries per file. If verification still fails, QDC leaves the existing destination intact and reports the failure. You can turn verification off for an individual job in the confirmation dialog.

A copy stages each file in its destination directory before publishing. Cancellation retains already published files and newly created directories. A failed or skipped entry is listed in **Details**. This is a content copy. It does not clone permissions, ACLs, timestamps, alternate streams or links. The backend rejects links, junctions, special files, self-copies, recursive targets and unsafe names. See [copy limits](docs/parity.md) before relying on it on shared or actively changing storage.

## Browsing archives

Double-click a ZIP, TAR, TGZ or TAR.GZ file, or select it and press Enter, to open it in the current pane. Navigate and mark entries as you would in a local directory. Backspace at the archive root returns to its containing folder and highlights the archive. Double-click a supported archive inside another archive to browse it in the same pane. Backspace at the inner root returns to the enclosing archive.

To extract files or folders, leave the opposite pane on a local directory, select the archive entries and press **F5**. QDC uses the standard copy dialog, conflict handling and queue. Each extracted file must pass SHA-256 verification before publication. Empty directories are copied too. F5 on the inner archive's file row copies the archive file itself. Opening it first lets you select and copy the files inside. Archive panes are read-only and skip linked, special and encrypted entries. For the system file association, use **Files → Open with default application** while the archive file is selected in a local pane.

Nested browsing supports up to four archive layers, with a 1 GiB total limit on temporary inner archive files. The temporary files are cleaned up when each read or copy job ends.

## Creating archives

Mark local files or directories, or select one with the cursor, then press **Alt+F5** or choose **Files → Create archive**. Enter the full output path. Use `.zip` for a compressed ZIP, `.tar` for an uncompressed TAR, or `.tgz` or `.tar.gz` for a gzip-compressed TAR. The dialog starts in the opposite local pane's directory when available.

QDC includes directory trees and empty folders. It keeps the source files in place and verifies the staged archive with SHA-256 before publishing it. If the destination already exists, the queue asks how to handle it.

## Comparing directories

Put a local folder in each pane, then press **Shift+F2** or choose **Commands → Compare directories**. The dialog shows the two roots and compares their trees by relative path, including hidden entries. The quick comparison uses file size and modification time. Select **Compare contents with SHA-256** to compare equal-size files by content even when their timestamps match or differ.

Select a result and choose **Go to left** or **Go to right** to highlight that entry in its pane. The dialog keeps the results available after a jump. It reports entries present on one side, size, timestamp, type or content differences, and entries it could not compare. Links and special files appear as skipped results. The scan runs in the background and can be stopped.

## Moving, renaming and deleting

F6 moves marked items or the current item. F2 renames just the current item. Same-volume moves use an operating-system rename. Cross-volume moves require SHA-256 verification, then recheck the source and destination before removal. A source removal failure is reported in **File operations** and the verified copy remains available. Existing directories in a move can be skipped or given a different target name.

**Files → Use Trash by default** controls the normal delete shortcut. QDC confirms recycling and permanent deletion separately. An unavailable Trash reports an error. Clipboard and drag-and-drop use confirmed copy jobs, including when receiving local file URLs from another application.

## Viewer, editor and commands

The viewer reads up to 256 KiB of UTF-8 text and offers a 16 KiB hex view for binary or text files. The editor handles UTF-8 files up to 4 MiB. Ctrl+S checks the original file identity, size and write time, then publishes a flushed temporary file in the same directory. If the original changed, your edits remain available in the editor. Shift+F4 asks for a new name and creates the file only when you save.

**Configuration → Settings** lets you choose an external editor executable and remap shortcuts. The selected editor receives the file path as an argument. **Files → Edit in external program** opens the current file in it, and another setting makes F4 do the same. Enter on an ordinary local file uses the system's default association. Recursive search accepts masks such as `*.txt` and jumps to the selected match. It stops after 1,000 matches or 250,000 entries.

On Windows the command line uses PowerShell. On Debian it uses `/bin/sh` through a supported terminal emulator such as `x-terminal-emulator`. Commands run in the active directory. Command history is kept for the session. You can enable persistence in Settings, where commands are saved as plain text. Recalling a command fills the prompt for review.

## Display settings

Open **Configuration → Settings**. **File Panels** controls hidden entries, horizontal and vertical grid lines, alternate row colors, and the inactive-pane background. File lists default to a subtle teal tint for the active pane and pale orange for the inactive pane, blended with the light or dark theme. **Fonts** applies a family, point size and Normal, Bold or Italic style to both file lists. **Behavior** and **Shortcuts** hold the editor, command history, Trash and keyboard settings.

**Apply** saves the current tab and updates QDC immediately. **Cancel** restores and saves that tab's settings from when the dialog opened. **Default** restores and saves that tab's defaults. **Dismiss** closes the dialog and discards any unsaved edits. Changing the hidden-files setting updates the open tabs and sets the default for fresh tabs. **Ctrl+.** still toggles hidden entries in the current tab.

## Build a local package

Build the Release profile in CLion, then run this from the project directory with CPack on PATH.

```powershell
cpack --config cmake-build-release/CPackConfig.cmake -C Release -B out/packages
```

If your profile uses `out/qt-release`, use its `CPackConfig.cmake`. Extract the Windows ZIP and run `bin/qdc.exe` inside it. It includes Qt and the selected compiler runtime. Debian uses the same CPack command with the Debian Release build directory and produces a TGZ that uses the system Qt packages. `cmake --install <build-dir> --prefix <path>` stages an unpackaged install for either platform.

## Session and refresh

Use **Show → Stack panes** to change the orientation. On normal exit QDC saves geometry, splitter, active pane, selected tabs, locations, sort options, hidden visibility and column widths in `session.json`. The hotlist lives in `preferences.json`. Both use atomic writes under Qt's application config directory (normally `%LOCALAPPDATA%\QDC` on Windows and `~/.config/QDC` on Debian). Marks, filters and navigation histories are in-memory only.

Only the two selected directories load on startup. QDC watches them for changes and refreshes a parked tab when you select it. An open archive is watched through the folder that holds it. Ctrl+R is available if a filesystem misses a notification. If the open folder or archive is deleted, its tab moves up to the nearest folder that still exists. If its whole drive or network share is gone, the tab closes and a message explains why. The only tab in a pane goes to your home folder instead. Archive tabs restore to their containing folders on the next launch. If an open archive changes on disk, return to its containing directory and open it again. The working directory displayed next to the command field follows the active pane.

## Source and tests

- `qdc_domain` owns local and archive locations, entry identity and selection rules. It uses only standard C++.
- `qdc_application` owns the workspace, navigation, immutable copy plans and a dedicated FIFO transfer worker. Ports allow tests to reorder listing completions and control copy checkpoints.
- `qdc_local` reads disk directories and archive indexes, copies files through staging files and creates archives. It also searches and compares directory trees and reads and saves text files. `qdc_runtime` runs background work, monitors folders and stores session data. `qdc_platform` discovers volumes and free space off the GUI thread, sends items to the Trash and starts other programs.
- `qdc_widgets` owns the reusable panes, table model, sorting proxy, input and shared actions. `src/bootstrap/main.cpp` wires the services together.
- `tests/` includes isolated fixtures for the reader, navigation, copy engine, worker and UI. No copy tests use your home directory or repositories as source or destination. For native Windows checks run `widget_tests.exe`, `daily_tests.exe`, `copy_ui_tests.exe`, `local_features_tests.exe`, `archive_tests.exe`, `comparison_tests.exe` and `settings_tests.exe`, each with `-platform windows` and with the Qt kit on PATH.

See [parity notes](docs/parity.md) for limitations and the pinned behavioral reference. No distribution license has been selected.
