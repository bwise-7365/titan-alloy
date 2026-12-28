# QDC behavior through M10

The local Double Commander checkout was at `baa8568332a91600cd8e49eb7b8a2e7b3dbf6754`. The implementation follows the plan's static reference at `3ca516b3172db4ca86e554039e6fcd46cc3fe25f`, inspected with `git show`. The relevant units were `uglobs.pas`, `ucolumns.pas`, `fileviews/ucolumnsfileview.pas`, `fileviews/ufileview.pas`, `umaincommands.pas` and `fmain.pas`. QDC uses new C++ sources and original Qt-painted icons. No Pascal code, images or configuration were imported. The installed Double Commander 1.2.13 was started with a scratch profile and fixture directories for M5. Its generated shortcuts confirmed F3, Shift+F3, F4, Shift+F4, F9, Alt+F7 and Alt+F8. The reference also binds Ctrl+Down to history. The runtime comparison covered startup and default bindings.

## Verified on Windows

- The same pane component displays independent locations, marks and cursors. Enter and Backspace restore the prior child. Insert advances after a toggle and Space keeps the cursor in place. A marked pair produces a test-only proposal targeting the other directory.
- A delayed reply cannot replace a newer request or populate a replacement tab. A failed navigation preserves the prior view. Closing the controller requests cancellation and guards posted replies.
- The local reader handles Unicode names, empty directories and metadata. Tests cover zero bytes, a missing path, a file used as a directory, simulated permission denial and lexical drive and UNC roots. No live network share or protected directory is required by the tests.
- Tabs own their history and selection. New tabs and equalized panes clone view state by value, sharing only the immutable listing. Ctrl+U exchanges the two visible tabs. The selected side stays active. The implementation follows `DoTransferPath` and `TFileView.CloneTo` in the pinned source.
- Search moves the cursor. Filtering hides rows but retains marks. A hidden mark blocks a copy or group operation until it can be reviewed. Folder groups stay pinned when sorting descending.
- The M2 fixture exercises drive discovery, a missing destination and retry, changes visible in both panes, removal and recreation of a watched directory, and restoration from valid and malformed settings. F10 is unassigned. Exit uses Alt+X.

## Remaining differences

A per-pane menu selects drives. Long paths show the segments that fit and a tooltip with the full path. The prompt displays the command's working directory. Navigation history, marks and quick filters are transient. Quick search and filtering are case-insensitive substring matches. Marking masks use semicolon-separated Qt filename wildcards. The hidden toggle covers dot names on both platforms and Windows hidden/system attributes. The listing does not recursively measure directories on Space.

## Copy behavior and limits

- F5 snapshots the source tab, exact marked-or-current operands and opposite path. Shift+F5 uses the source directory and suggests a new name for each operand. Both allow editing the individual target names, including for folders. Choose an existing destination directory. File mask substitutions in destination names are unsupported.
- A single background worker runs the jobs in order. Details are retained in memory until cleared or until QDC exits. Cancelling a job cannot roll back completed items. If scanning an operand encounters a link, junction or inaccessible child, that operand is rejected before copying. Other independent operands can still succeed.
- The worker compares native identities and file sizes and write times. It checks every path component for links, validates names and rejects aliases and nested destinations. The directory depth limit is 256. Source data and each same-directory staging file are opened independently. The staging file is created exclusively, flushed and closed before publication.
- By default, QDC compares a SHA-256 digest of the source bytes read during the copy with a digest of the flushed staging file read back through the filesystem. A mismatch discards that staging file and retries up to three times. Any remaining mismatch fails the file before publication. Verification adds a destination read. The operating system and storage device can satisfy it from cache. The copy confirmation offers a per-job opt-out.
- Windows uses MoveFileExW. Linux uses renameat2 with no replacement for new targets, with an exclusive hard-link fallback, and rename for approved replacements. A new target that appears unexpectedly cannot be silently replaced. Approved overwrites are rechecked immediately before publication. The check and pathname replacement are separate OS calls. A hostile writer changing names in that final interval is outside this version's guarantees.
- QDC copies ordinary file bytes and directory structure. It does not preserve original timestamps, permissions, extended attributes, streams, links or hard-link relationships. On POSIX a staged file starts with owner-only permissions. The implementation does not provide filesystem snapshots, crash recovery or a transactional tree copy. Cancellation is cooperative between filesystem calls, so a blocked OS call can delay shutdown.
## Mutation behavior and limits

- F2 and Shift+F6 use the current item. F6 uses the marked-or-current group and the opposite pane. Rename requires a single name in the same folder. F7 creates one directory in the current path. These operations share the transfer queue and per-item results.
- Same-volume moves use a native rename. A move collision with an existing directory offers skip or rename. Cross-volume moves copy and verify the tree before source removal, recheck file identities and record partial results if removal fails. Cross-volume copies preserve ordinary bytes and structure. The Windows and Linux paths reject alternate streams or extended attributes that the move would otherwise discard.
- Trash is the default delete mode. Windows requests recycling through the Shell API on fixed volumes. Linux uses Qt's desktop Trash adapter. An unavailable Trash fails the job. Permanent deletion checks planned descendants individually. Links, junctions and detected mount boundaries block destructive traversal. Concurrent pathname changes between the final check and an OS operation are outside this version's guarantees.
- Clipboard and drag/drop exchange local file URLs and use copy confirmation. Clipboard cut and drag-to-move remain future work. The native Windows walkthrough used a synthetic drop. System Trash behavior was covered with a fake service in the automated tests.

## Local feature differences at M5

- F3 uses a bounded UTF-8 and hex preview with a selector for marked files. QDC omits the reference viewer's richer media and encoding support. F4 uses an editor limited to 4 MiB of UTF-8. It keeps a UTF-8 BOM and the original CRLF style when detected. Saving mixed line endings normalizes them. The editor stages writes and refuses changed files or files with unsupported alternate streams or extended attributes. The final check and atomic replacement are separate operating-system calls.
- Enter on ordinary local files uses the system file association. F9 opens PowerShell on Windows. On Debian it finds a supported installed terminal. The command line uses PowerShell or POSIX shell syntax and follows the active directory. History recall requires a separate Enter to execute. Command history persistence is an opt-in preference.
- Alt+F7 searches filenames with a wildcard. It skips descent into symlinks and junctions. The result cap is 1,000 and the scan cap is 250,000 entries. QDC omits the reference search's content, attribute and template options.
- Shortcut remapping covers commands with default shortcuts and keeps Tab, Enter and Escape reserved for navigation. A remapped command uses one combination. Resetting to defaults restores its original aliases.
- CPack produces a Windows ZIP with Qt DLLs and platform plugins, or a TGZ with a desktop entry on Debian that uses system Qt. The Windows archive is a local build artifact. A release license and packaging for external distribution remain open.

## Archive browsing and copy-out at M6

- Enter and double-click open local ZIP, TAR, TGZ and TAR.GZ files in the current pane. Archive folders use the same list, marks, filters and navigation history. Up from the archive root highlights the archive in its containing directory. An archive tab reopens at that containing directory after restarting QDC.
- F5 copies selected files and directory trees into a local destination with the existing copy queue, conflict handling, cancellation and required SHA-256 read-back. Copies from each job stream members in archive order, which avoids reopening a compressed TAR for every member during normal extraction.
- Archive panes are read-only. Encrypted entries, links and special entries are skipped. Unsafe paths and ambiguous file names reject the archive. Initial indexing scans headers in the background. The index is limited to 100,000 entries and 128 path components per entry, with a 128 GiB cap on declared expanded file bytes.

## Archive creation and nesting at M7 and M8

- Files → Create archive or Alt+F5 packs marked local entries or the current item. The output name selects ZIP, TAR or gzipped TAR. QDC writes ordinary bytes and directory structure with portable permissions, including empty directories. A destination inside a selected tree is rejected. Creation stages and verifies the entire archive before publication and retries a digest mismatch up to three times.
- Enter and double-click browse a supported archive inside another one. Up from its root highlights the inner archive in its containing archive folder. F5 copies selected contents to a local directory. Copying the inner archive file itself preserves it as an archive.
- Nested browsing supports four archive layers, including the archive on disk. A job may stage up to 1 GiB of inner archive data in temporary files. The usual path validation and individual archive index limits apply at every layer.

## Recursive directory comparison at M9

- Shift+F2 captures the local folders in both panes. Relative names match by exact spelling. Hidden entries are included regardless of the pane's current filter. A jump clears the destination pane's filter and reveals a hidden result as needed.
- The quick pass compares ordinary file sizes and modification times. SHA-256 mode hashes equal-size files and reports content equality independently of timestamp. Comparison observes live folders and reports unreadable or changed entries when detected during listing or hashing. Links and special entries are skipped. A file and directory at the same path produce a type conflict at that path.
- The read-only results show differences and skipped entries. The scan stops at 250,000 relative paths or 25,000 result rows and reports partial results. Subfolders past depth 128 produce a skipped result. Directory synchronization remains follow-on work.

## Configuration at M10

- The Settings popup uses four tabs. File Panels and Fonts apply shared display preferences to local and archive file lists. Horizontal and vertical grid lines are independent. By default the active pane has a subtle teal tint and the inactive pane has a subtle orange tint, with separate selection colors. Both accents adapt to the light or dark palette. The other inactive-background choices are Match active pane and Muted.
- Changing the default hidden setting updates open tabs. Ctrl+. continues to affect one tab at a time, and a cloned tab inherits its source tab's visibility. A saved tab's visibility is restored on startup.
- Apply and OK atomically update `preferences.json` before applying changes. Cancel discards the pending draft. Older preferences load with display defaults and keep the existing editor, shortcuts and history settings. The former `theme` background value uses the new orange default. A saved `muted` choice still applies. Unavailable font families use the system font family.

Debian compilation, a live UNC share, dark-mode and multi-monitor DPI changes, very large directories and an independent machine without a Qt installation still need direct validation.
