# Plan: QRaser, a standalone C++20 secure-erase tool derived from Eraser 6.2

Prepared for Dr. Wise, 2026-12-29.
Status: planning only. No implementation has started.
Basis: the `gtrant/eraser` GitHub mirror, commit `a3f34d2` (version 6.2.0.2998).

## 1. Summary

- **Allowed:** yes. For private use the GPL sets no conditions; duties begin if anyone else receives a copy (section 2).
- **Feasible:** yes. About 87% of the original's code is one nearly unused numerical library. The part that erases data is small.
- **Decided:** private use on your own computers, while meeting all GPL conditions anyway; a new Qt 6 interface; all defects in section 4 fixed; SSDs and hard disks; Windows 11 only for real erasing; destructive tests in a virtual machine.
- **Build:** one CMake project that builds on Windows, Linux, and macOS. Only the code that touches real drives is Windows-only (section 6.10).
- **Approach:** port the behavior, not the structure. One tested engine serves both the window and the command line. Drop the plugin system, resident scheduler, crash uploader, and updater.
- **Do not port line by line.** The original appears to have several defects that leave data unerased (section 4).
- **Main limit:** no overwriting tool, old or new, can promise to erase an individual file on an SSD. The new tool should say so instead of reporting success.

What I can and cannot do: I can write the code, run the platform-independent tests, and cross-compile Windows programs. I cannot test against real NTFS volumes or disks here. You would run those tests in the virtual machine described in section 8.1.

## 2. Staying within the rules

I am not a lawyer. Use is private, on your own computers and data. The GPL does not require the steps in 2.2 for that, but the project will follow them from the start so that a later release needs no repair.

### 2.1 What the GPL requires

The result will be a derivative work, even if the original is called a "template." GPLv3 section 2 nevertheless lets you make and run versions that you do not "convey" without conditions. To convey means to let another party make or receive a copy.

| Action | Conveying? |
|---|---|
| Building, changing, and running it on your own computers | No |
| Keeping backups or a private repository that only you can read | Generally no |
| Giving the program or source to a colleague, friend, or relative | **Yes** |
| Making a repository public, or adding other people to a private one | **Yes**, or likely |
| Installing it on an employer's or client's computers | **Possibly**; ask first |
| Selling or giving away a computer with it installed | **Possibly**; remove it first |

If you ever convey it: license the whole under GPLv3 or later, provide complete source, keep all notices, and state that you changed it and when.

### 2.2 GPL conditions followed from the start

These are requirements of the project, checked at M0 and at each release:

1. Include `LICENSE` (GPLv3) from the first commit.
2. Keep "Copyright 2008-2021 The Eraser Project" and the named authors in each file with ported logic, with a dated note that it was translated and changed.
3. Maintain `NOTICE.md` (origins and libraries) and `CHANGES.md`.
4. Use a different name and icon.
5. Copy no code from sources without a compatible license, including SDelete, whose documentation I use only for facts.
6. Show the license and "no warranty" notice in the About box and in `--version` output.
7. Keep everything needed to rebuild each release: source, CMake files, exact library versions, and the options used to build static Qt.

### 2.3 Other licenses

| Component | Position |
|---|---|
| pugixml (MIT), Catch2 (BSL-1.0) | GPL-compatible |
| Qt 6 (Core, Gui, Widgets) | Available under GPLv3 or LGPLv3; both are compatible with this project. Static linking is acceptable because the whole program is GPLv3. If you ever distribute it, the matching Qt source must be available too |
| Visual Studio (optional, section 6.10) | Community edition permits an individual to develop their own applications. Work for a large organization is restricted. Read the current terms when installing |
| Windows in the virtual machine | Needs its own valid license or an evaluation copy; check the terms that apply |

### 2.4 Rules that are not about copyright

These are easier to break by accident than the GPL:

- Erase only data and devices that you own or are authorized to erase.
- Do not erase anything subject to a legal hold, tax or records-retention duty, or contract.
- Do not use this tool on employer, client, or government data unless the owner approves it. Such data often requires specified or certified sanitization tools, and this tool will have no certification.

### 2.5 AI authorship

The US Copyright Office's position is that AI output is protected only where a human contributed enough expression. Your own claim to some new code may be weak. This matters little for private use, and it does not remove the obligations inherited from the original.

## 3. What is in the original

Line counts include comments and blank lines and exclude generated form files.

| Component | Lines | Disposition |
|---|---:|---|
| ALGLIB numerical library | 287,462 | Drop |
| Everything else | 43,283 | Port selectively |

All of ALGLIB is there for one call: an inverse Student-t value used in the progress-speed estimate. An exponentially weighted average replaces it.

| Original part | New form |
|---|---|
| Overwrite methods (12 built-in, plus user-defined) | Data table; custom methods defined in XML |
| First/last 16 KB method | Separate region policy, labeled partial erasure |
| File, folder, recycle bin, secure move | Keep |
| Unused space, cluster tips, old directory entries | Keep; later milestone |
| Whole volume and physical drive | Keep; last milestone, separately guarded |
| NTFS, FAT12/16/32, exFAT support | NTFS and exFAT/FAT file erase first; FAT directory cleaning later |
| Plugin host and signature checks | Drop; methods are data |
| Resident scheduler, service, named pipe | Drop; use Windows Task Scheduler |
| `BinaryFormatter` messages and settings | Drop (unsafe deserialization design) |
| Explorer extension DLL | Registry verb first; DLL only if needed |
| .NET Windows Forms interface | New design in Qt 6 Widgets (section 6.9) |
| Crash uploader and updater | Drop; the tool makes no network connections |
| Forced closing of other programs' handles | Drop; name the program holding the file |
| Decoy files ("plausible deniability") | Drop unless you want it |
| TortoiseSVN version stamping | CMake plus Git revision |
| Translations | English only at first |

## 4. Apparent defects that must be fixed

These are release requirements. A milestone is not complete until the tests for its defects pass.

I found them by reading the code, not by running it. Where practical, the same test should be run against the original to confirm the finding.

| # | Finding | Location | Required behavior |
|---|---|---|---|
| D1 | **Unused-space erase may never finish or cover the disk.** The asynchronous version deletes each temporary file inside the loop that waits for free space to reach zero. This is the version that runs. It is new in the 2998 commit; 2995 lacks it. | `UnusedSpaceErasureTarget.cs`, `EraseUnusedSpaceAsync` | Keep all fill files until the volume is full, then delete |
| D2 | **Compressed, encrypted, and sparse files are deleted without being overwritten.** An error is logged, but control returns normally and deletion follows. Also present in 2995. | `FileSystemObjectErasureTarget.cs` | Never delete silently. See 4.1 |
| D3 | **Alternate data streams appear never to be found.** The enumeration loop tests a field that is still zero, so its body never runs. The code dates from 2010. | `ExtensionMethods/IO.cs`, `GetADSes` | Enumerate with `FindFirstStreamW` |
| D4 | **Fixing D3 alone would expose a worse fault.** Streams are listed before the main file, and finishing any stream deletes the whole file, before its main content is overwritten. | `EraseStream` | Overwrite every stream, then delete once |
| D5 | **Hard links are not detected.** The check covers only reparse points, although the message says "hard link." Overwriting destroys the content seen through every other name. | `TryEraseStream` | Check the link count; refuse unless explicitly allowed |
| D6 | **First/last 16 KB sizes are wrong for multi-pass methods.** The region is multiplied by the pass count, so small files can cause a seek before the start of the file. | `FirstLast16KB.cs` | Compute regions independently of passes |
| D7 | **Pass shuffling is biased.** The last element is never chosen as the swap partner. | `ErasureMethodBase.cs`, `ShufflePasses` | Fisher-Yates with unbiased integers |
| D8 | **No SSD detection** anywhere in the code. | n/a | Detect, warn, and report a weaker result |

### 4.1 Compressed, encrypted, and sparse files (D2)

These need a different procedure, not only a corrected check. According to Microsoft's SDelete documentation, NTFS writes changes to such files into newly allocated clusters, so ordinary overwriting leaves the old data on the disk.

| Option | Pro | Con |
|---|---|---|
| Refuse and explain | Simple; cannot mislead | The user still has the file |
| Delete, then overwrite all free space | Uses only ordinary file operations | Slow; needs administrator rights; temporarily fills the disk |
| Map the file's clusters and overwrite them directly | Fast; the approach SDelete describes | Most dangerous code in the project; current Windows restricts raw writes to a mounted volume |

**Plan:** refuse by default, and offer the second option as an explicit choice once free-space erasing exists (M6). If the free-space step finishes, the result is reported as best effort; otherwise it is reported as not erased. The third option is excluded unless you ask for it.

### 4.2 Method tables

Some method tables also need checking against published descriptions. For example, "Schneier 7 pass" writes byte `0x01` where the usual description calls for all ones (`0xFF`).

## 5. Scope (decided)

Included: engine, command line, a new graphical interface, an Explorer menu entry, and fixes for D1 to D8.

Excluded: plugins, resident scheduler, crash uploader, updater, and any imitation of Eraser's layout, icons, or wording.

## 6. Design

### 6.1 Principle

Keep decisions pure and put side effects at the edges:

```
request -> inspect -> plan -> execute -> verify -> remove -> report
           (reads)    (pure)  (writes)   (reads)   (deletes)
```

- `plan` is a pure function from observed facts to a list of steps. `--dry-run` prints that list.
- `remove` runs only if `execute` and `verify` succeed. This rule prevents D2 and D4.
- Every item ends with an explicit outcome. Nothing logs an error and then continues as if successful.

### 6.2 Core types (sketch)

```cpp
struct RandomPass {};
struct PatternPass { std::array<std::byte, 3> bytes; std::uint8_t length; };
using Pass = std::variant<RandomPass, PatternPass>;

enum class PassOrder { fixed, shuffled };

struct Method {
    std::string_view  id;
    std::string_view  title;
    std::vector<Pass> passes;
    PassOrder         order;
};

struct FileFacts {              // everything the planner may consider
    FileSystem    fileSystem;
    MediaKind     media;        // rotating, solidState, unknown
    std::uint64_t length;
    std::uint64_t allocated;
    std::uint32_t linkCount;
    bool compressed, encrypted, sparse, reparsePoint;
    std::vector<StreamFacts> streams;
};

enum class Assurance { overwrittenInPlace, bestEffort, partial, none };

struct Refusal { RefusalReason reason; std::string detail; };
using  PlanResult = std::variant<ErasePlan, Refusal>;

PlanResult planFile(const FileFacts&, const Method&, const Policy&);  // pure
```

Dynamic bytes, as in the DoD variants, are drawn from an injected random source when the plan is made.

### 6.3 Source layout

```
CMakeLists.txt, CMakePresets.json
LICENSE, NOTICE.md, CHANGES.md
src/core/      methods, planner, regions, progress, report   any OS
src/xml/       job and report reading and writing            any OS
src/sim/       simulated drives and files                    any OS
src/win/       real file, volume, and disk access            Windows only
src/cli/       argument parsing, commands                    any OS
src/gui/       Qt views and a presenter; no erase logic      any OS
tests/unit/    any OS
tests/volume/  Windows only, uses virtual disks
```

Each directory is a separate CMake target. Only `src/gui` may include Qt headers, and only `src/win` may include Windows headers. The compiler enforces this because the other targets are not linked to them.

House rules: short functions, files under about 300 lines, no global mutable state, RAII for all handles, errors returned as values in the core, warnings treated as errors.

### 6.4 Dependencies

| Need | Choice |
|---|---|
| Build | CMake with Ninja |
| Reference compiler | MinGW-w64 15.1 (GCC), matching your installed Qt kit |
| Interface | Qt 6 Widgets |
| Random data | Windows `BCryptGenRandom` |
| XML | pugixml (MIT) |
| Unit tests | Catch2 (BSL-1.0) |

The core uses no Qt types, so the command line and tests build without Qt.

### 6.5 File erase sequence on NTFS

1. Open without following reparse points. Collect the facts above.
2. Divert compressed, encrypted, and sparse files to 4.1. Refuse multiply linked files and unsupported file systems.
3. Record the file's cluster locations (`FSCTL_GET_RETRIEVAL_POINTERS`).
4. For very small files, first overwrite the exact length, because the data may sit inside the MFT record.
5. Extend each stream to its cluster boundary. Run all passes with write-through, flushing after each pass.
6. Compare cluster locations with step 3. If existing data moved, report that the old clusters were not overwritten.
7. After all streams succeed: truncate, reset times, rename several times, delete.

Step 6 is an improvement on the original, which assumes overwriting happened in place.

### 6.6 Media policy

You have both kinds of drive, so the decision is made **per item, from the drive that holds it**, not by one global setting. A single job may contain both.

| Media | Files and folders | Free space | Whole drive |
|---|---|---|---|
| Hard disk | One random pass by default; result "overwritten in place" if section 6.5 confirms it | Fill and overwrite | Overwrite |
| SSD | One pass, delete, then TRIM where supported; result **best effort** | TRIM request by default; filling is optional and adds wear | Device sanitize command where available |
| Unknown (many USB adapters, RAID, network, virtual) | As SSD: best effort | Fill, reported as best effort | Overwrite, reported as best effort |

- Detection asks Windows whether the drive has a seek penalty and supports TRIM. USB adapters may hide the answer; the tool then says "unknown" and never guesses "hard disk."
- You may override "unknown" for a specific drive. The report records the override.
- **Secure move** is judged by the source drive, because that is where the old copy remains.
- **Shingled hard disks** relocate data internally, so an in-place overwrite cannot be confirmed for them. The tool cannot always detect them, and the documentation will say so.
- For compressed files on an SSD, the delete-then-fill option in 4.1 becomes delete-then-TRIM.
- Multi-pass methods remain available. The help text will say they add wear and time with little practical benefit on modern drives.

**Sanitize command caution:** Microsoft's documentation says Windows hands the erasure to the drive and gives no guarantee of the result. Support varies by drive, connection, and Windows version. The report will say "drive reported success," not "verified."

**Better protection for SSDs:** full-volume encryption, such as BitLocker, enabled before sensitive files are stored. Retiring the drive then depends on destroying the key as well as on erasing. No file-erasing tool gives an SSD equivalent protection.

### 6.7 Known residue, stated in the documentation

Shadow copies, backups, cloud synchronization, the NTFS journals, the page and hibernation files, thumbnails, search indexes, and application caches can all retain data.

### 6.8 Command line

```
tool erase   <path>... [--method random] [--recurse] [--dry-run] [--report out.xml]
tool move    <source> <destination>
tool recycle
tool free    <volume> [--tips] [--entries]
tool drive   <disk> --confirm <serial-number>
tool run     <job.xml>
tool methods | inspect <path>
```

Exit codes distinguish success, best effort, refused, partial failure, and error. Scheduling is `schtasks` calling `tool run job.xml`.

### 6.9 Graphical interface

**Central idea:** show what will happen before it happens, and afterward show what actually happened. The window displays the same plan and report objects that the command line prints.

```
+------------------------------------------------------------------+
| [Add files] [Add folder] [Free space...] [Drive...]              |
+------------------------------------------------------------------+
| Item                   Size     Expected result                  |
| D:\old\report.docx     84 KB    Overwritten in place             |
| C:\tmp\notes.txt       2 KB     Best effort: solid-state drive   |
| D:\old\archive.log     1.2 GB   Refused: compressed  [Options]   |
+------------------------------------------------------------------+
| Method: [One random pass v]       2 ready, 1 refused             |
|                                   [Save as job...]  [Erase 2]    |
+------------------------------------------------------------------+
```

- **Three states in one window:** plan, running, results. During a run the same rows show progress; afterward they show the actual outcome.
- **Drag and drop**, plus the Explorer entry, both add to the plan. Neither starts erasing.
- **Confirmation** names the number of items and total size. The default button is Cancel.
- **Drives** use a separate dialog that requires typing the serial number.
- **Color never carries meaning alone;** every state also has text. The window supports the keyboard and high-resolution displays.
- **Schedules:** "Save as job" writes the XML file and shows the Task Scheduler command.

**Structure:** the engine runs on a worker thread and sends immutable progress records to the window. Cancellation uses `std::stop_token`. A presenter turns plan and report values into row text and can be unit tested without a window.

Progress records cross to the window thread through a queued Qt signal, which is the only place Qt meets the engine.

**Administrator rights:** the window normally runs without them. Free-space and drive operations open a second, elevated copy, which displays the plan and asks for confirmation again. It does not trust the job file it was handed.

**Toolkit (decided): Qt 6 Widgets.** Widgets suit a table-and-buttons desktop window better than Qt Quick, which would add QML files and a second language for no gain here.

**Explorer entry:** on Windows 11, a simple registry entry appears under "Show more options." Placing it in the short menu needs a packaged extension. The plan uses the simple entry.

### 6.10 Build

**Principle:** the same commands work on every system. All logic is in CMake, with no shell, batch, or PowerShell scripts.

```
cmake --preset dev
cmake --build --preset dev
ctest --preset dev
```

| Part | Windows | Linux, macOS |
|---|---|---|
| Core, XML, simulated engine, unit tests | Built | Built |
| Window and command line | Real or simulated engine | Simulated engine only, clearly labeled |
| `src/win`, volume tests | Built | Skipped |

- **CLion** opens the folder directly and reads `CMakePresets.json`. No IDE project files are stored.
- **Machine-specific paths**, such as the Qt location, go in `CMakeUserPresets.json`, which is not committed.
- **Libraries:** Qt is found with `find_package`. pugixml and Catch2 are downloaded by CMake at fixed versions with checksums; an option uses local copies for offline builds.
- **Options:** `BUILD_GUI`, `BUILD_VOLUME_TESTS` (off by default), and `USE_SIMULATED_ENGINE`.
- **Volume tests** never run under plain `ctest`. They need their own preset and refuse to start outside the marked virtual machine.
- **Qt version:** the code uses only features present since Qt 6.4, so that I can build the window here on Linux as well as you can on 6.12.1.

**What is on your computer** (folder names only; I opened no files)

| Found | Consequence |
|---|---|
| `C:\Qt\6.12.1\mingw_64` | Your shared Qt is built for MinGW. Visual C++ cannot link to it |
| `C:\Qt\Tools\mingw1510_64` | The matching compiler. Select this toolchain in CLion, rather than CLion's bundled MinGW |
| `C:\Qt\6.12.1-static` | A static Qt. Its compiler is not visible from the folder names; it must also be MinGW 15.1 |
| `Microsoft Visual Studio\18` | Appears to be Visual Studio 2026, not 2022. Not needed for this project |

**Therefore MinGW replaces Visual C++ as the reference compiler.** This uses what you already have and avoids installing a second Qt.

| Preset | Qt | Purpose |
|---|---|---|
| `dev` | Shared, `mingw_64` | Daily work and debugging in CLion |
| `release` | Static | One self-contained `.exe` each for the window and command line |
| `engine-only` | None | Core, command line, and tests; also builds with Visual C++ |

If the static Qt proves unsuitable, `release` falls back to the shared Qt plus a folder of DLLs collected by `windeployqt`.

**Known cost of MinGW:** the older MinGW headers I tried lacked `IOCTL_STORAGE_REINITIALIZE_MEDIA`. If version 15.1 also lacks it, a small, documented header in `src/win` will define it.

## 7. Safety rules## 7. Safety rules

1. Dry run is always available and shows exactly what would be touched.
2. Whole-drive erase requires typing the drive's serial number, and refuses the system disk.
3. The tool never follows junctions or symbolic links during recursion.
4. Windows, boot, and system directories are refused.
5. The command line never elevates itself. The window elevates only through the standard Windows prompt and then confirms again.
6. Free-space filling leaves a small reserve on the system volume and removes its files on cancellation. The report states the uncovered amount.
7. During development, destructive tests run only in the virtual machine and accept only virtual disks created by the test itself.

## 8. Test plan

### 8.1 Virtual machine

You offered to set this up. It is not needed until M3.

1. Windows 11. Visual Studio 2022 is optional: with the `engine-only` preset, which needs no Qt, it gives a useful second compiler check.
2. A system disk plus room for test disks. The tests create their own VHDX files.
3. **Isolation:** no shared folders, no mapped host drives, no physical disks or USB devices passed through, and no signed-in cloud storage. A shared folder would let a faulty erase reach your real files.
4. Move programs in by read-only ISO image or by cloning the repository inside the machine. Test the MinGW `release` programs there, since those are what you will use.
5. Take a snapshot after setup and before each destructive test run.
6. Install Eraser 6.2 in the machine to confirm D1 to D6 against the original. Install it nowhere else for this purpose.

### 8.2 What the virtual machine cannot test

| Item | Where tested |
|---|---|
| SSD and hard-disk detection (D8) | Read-only `inspect` command on your real computer |
| TRIM and sanitize behavior | A disposable SSD, never one holding data you need |
| Whether an SSD retained old copies | Not testable without laboratory equipment |

**Disposable SSD procedure (M8b).** This test runs outside the virtual machine, so it is the most dangerous step in the plan.

1. Preferably use a spare computer. Otherwise disconnect every other data drive and make a current backup.
2. The SSD must not be the system drive. Connect it directly, because USB adapters may block the command.
3. Run `inspect` first and compare the serial number with the drive's label.
4. Fill the drive with markers, sanitize, then read the whole drive and search for them.

### 8.3 Tests

**Unit tests (any platform)**
- Every method expands to its documented passes.
- Three-byte patterns stay in phase across buffer boundaries.
- Region arithmetic at 0, 1, 16 KB, 32 KB, cluster, and buffer sizes, each plus and minus one byte.
- Planner refusals for each condition in 6.5.
- Media policy for every combination of drive type and target, including mixed jobs and "unknown."
- Presenter text for every outcome; no outcome other than full overwriting may read as "erased" without qualification.
- Injected write failures never lead to deletion.
- Golden records use a deterministic test generator with the recorded seed **80659799**. Production code never uses it.

**Volume tests (Windows virtual machine)**
- Create and mount a VHDX, write files with unique markers, erase, dismount, and scan the raw image for the markers.
- One case per defect D1 to D6, run against both the new tool and the original, plus fragmented files and very small files.
- D7 is a unit test (every ordering equally likely).
- Repeat on NTFS, exFAT, and FAT32.

**Limit:** a virtual disk shows that logical blocks were overwritten. It cannot show what an SSD's controller retained.

## 9. Milestones

| # | Deliverable | Done when |
|---|---|---|
| M0 | Local repository, license files, CMake | The same presets build an empty program here on Linux and in your CLion; static Qt confirmed usable or dropped; you review the notices |
| M1 | Pure core: methods, regions, planner, report | Unit tests pass, including D6 and D7 |
| M2 | Interface prototype on a **simulated** engine | You approve the layout; it cannot touch files |
| M3 | `inspect`, `methods`, `erase --dry-run` | Runs in the virtual machine; facts correct for prepared files; D5 detected; drive types correct on your real computer (D8); nothing written |
| M4 | File and folder erase, recycle bin, secure move | Raw-image scans find no markers; D2 (refusal), D3, D4, D5 tests pass |
| M5 | Window connected to the real engine; Explorer entry | Manual checklist passes; **first useful release** |
| M6 | Free space (fill for hard disks, TRIM for SSDs), cluster tips, old directory entries; D2 second option | D1 test passes; cancellation leaves no fill files |
| M7 | Job XML and Task Scheduler support | A scheduled job runs and produces a report |
| M8a | Whole volume and whole hard disk | Tested on virtual disks, then on one disposable hard disk |
| M8b | SSD sanitize command | Tested on one disposable SSD |

M0 to M3 cannot erase anything. The virtual machine is needed from M3, and destructive testing starts at M4. M8 is last because its mistakes are the least recoverable.

## 10. Main risks

| Risk | Response |
|---|---|
| Users trust "erased" on an SSD | Assurance level in every report and exit code |
| Bug destroys the wrong data | Pure planner, dry run, refusals by default, virtual-disk tests |
| I produce plausible but wrong Windows calls | Compile with two compilers, test on real volumes, review `src/win` line by line |
| NTFS internals change | Use documented interfaces; report when unverifiable |
| A faulty test build reaches real files | Isolated virtual machine; no shared folders or passed-through drives |
| Private copy is shared later without its notices | Notices and license present from M0 |
| Windows-only code leaks into shared code | Separate CMake targets; every change also built on Linux |
| Scope growth | Stop points after M5 and M6 |

## 11. Decisions needed

Decided:

- Own graphical interface in Qt 6; all listed defects fixed
- CMake project, OS-independent build, CLion as the main IDE
- Windows 11 only for real erasing; both SSDs and hard disks
- Virtual machine for destructive tests; a disposable SSD is available
- Private use on your own computers, with all GPL conditions met

Still open; neither blocks M0 to M2:

1. **Static Qt:** was `C:\Qt\6.12.1-static` built with MinGW 15.1?
2. **Disposable SSD:** is it NVMe or SATA? Microsoft documents the choice of sanitize method for NVMe drives only. A SATA drive may need a different command or the maker's utility.

Assumed unless you say otherwise: no import of Eraser task lists, and no decoy files.

## 12. References

- Eraser source mirror: <https://github.com/gtrant/eraser>
- GNU GPL version 3: <https://www.gnu.org/licenses/gpl-3.0.html> (I read the copy in the Eraser repository)
- Wei, Grupp, Spada, Swanson, "Reliably Erasing Data From Flash-Based Solid State Drives," FAST 2011, open access: <https://www.usenix.org/conference/fast11/reliably-erasing-data-flash-based-solid-state-drives>
- NIST SP 800-88 Rev. 2, "Guidelines for Media Sanitization," September 2025: <https://csrc.nist.gov/pubs/sp/800/88/r2/final> (catalog page checked; full text not yet read)
- Qt licensing: <https://doc.qt.io/qt-6/licensing.html> and <https://www.qt.io/licensing/open-source-lgpl-obligations>
- Qt for Windows, supported compilers and deployment: <https://doc.qt.io/qt-6/windows.html>, <https://doc.qt.io/qt-6/windows-deployment.html>
- Microsoft, `STORAGE_SANITIZE_METHOD`: <https://learn.microsoft.com/en-us/windows-hardware/drivers/ddi/ntddstor/ne-ntddstor-storage_sanitize_method>
- Microsoft SDelete, "How SDelete Works": <https://learn.microsoft.com/en-us/sysinternals/downloads/sdelete>
- Visual Studio licensing overview: <https://www.microsoft.com/licensing/guidance/Visual-Studio>
- Microsoft, `IOCTL_STORAGE_REINITIALIZE_MEDIA`: <https://learn.microsoft.com/en-us/windows-hardware/drivers/ddi/ntddstor/ni-ntddstor-ioctl_storage_reinitialize_media>
- US Copyright Office, AI report Part 2, January 2025: <https://www.copyright.gov/newsnet/2025/1060.html>

Except where a source is listed, statements about Windows interfaces come from general knowledge and must be checked against Microsoft's documentation during M3 to M8.