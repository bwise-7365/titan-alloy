# FPwdMan Qt security review

**Date** 2026-12-27

**Reviewer** Codex

**Scope** Application source, encryption and storage, legacy file handling, password generation, clipboard handling, Qt dialogs, build configuration, and existing security tests.

This was a read-only static source review. I did not build or run the application, execute the test suite, or change the implementation. I checked the Base64 edge case independently with synthetic data and consulted the documentation linked below. Runtime behavior, sanitizer results, release binary hardening, and cryptographic assurance remain unverified.

## Overall assessment

The application already has several thoughtful security protections. I would address the file-handling defects and secret-management issues before relying on it as a production password manager for high-value credentials.

| Priority | Finding | Primary risk |
|---|---|---|
| **High** | Incorrect bounds check in the legacy file reader | Out-of-bounds read |
| **High** | Modern file parser can reject valid saved databases | Loss of access to passwords |
| **High** | Unbounded file and decompression allocations | Application crashes |
| **High** | Master passphrase retained throughout the session | Credential exposure |
| **High** | Reliance on a custom encryption algorithm | Limited independent assurance |
| **Medium** | Gaps in clipboard protection | Password disclosure |
| **Medium** | Long idle timeout that discards unsaved changes | Exposure and data loss |
| **Medium** | Weak master passphrase requirements | Offline password guessing |
| **Medium** | Passwords included in searches by default | Unintended disclosure |
| **Medium** | Insufficient XML serialization and parsing checks | Database integrity |
| **Low** | Insufficient validation of preferences | Ineffective security settings |
| **Low** | Dependency and release hardening opportunities | Supply-chain integrity |

## 1. High-priority findings

### 1.1. Correct the legacy reader's bounds check

[src/sbc/sbc_legacy.cpp, lines 95–105](src/sbc/sbc_legacy.cpp#L95-L105)

The legacy reader validates the declared payload length against the entire decoded buffer, then copies the payload starting after a seven-byte header. The check fails to account for those seven bytes. The copy can therefore read beyond the allocated buffer before successful passphrase verification.

This is the first correction I would make.

- Confirm the buffer contains the complete header, then validate the payload length against the remaining bytes.
- Use overflow-safe size arithmetic and reject invalid lengths before allocating the destination.
- Add malformed-file regression tests and run them under AddressSanitizer.

### 1.2. Prevent the modern parser from rejecting valid saved databases

[src/crypto/PasswordStore.cpp, lines 263–303](src/crypto/PasswordStore.cpp#L263-L303)

The parser distinguishes header lines from encrypted data using substring searches such as `ln.contains("salt=")` and `ln.contains("tag=")`.

The string `tag=` is also a valid ending for Base64-encoded binary data. I confirmed this with a synthetic Base64 encoding. When a legitimate ciphertext ends this way, the reader can mistake the final data line for a MAC header. The application could report a successful save and subsequently refuse to reopen the database.

- Parse the three header lines in their exact expected positions.
- Treat all subsequent lines exclusively as ciphertext.
- Reject duplicate or unexpected header fields.
- Require exactly 16 salt bytes and 32 MAC bytes.
- Use strict Base64 decoding and check its result.
- Add a regression test covering a final Base64 data line ending in `tag=`.

Preserve compatibility with existing files. Qt provides strict decoding through [QByteArray::AbortOnBase64DecodingErrors](https://doc.qt.io/qt-6/qbytearray.html).

### 1.3. Limit memory consumption when opening files

[src/crypto/PasswordStore.cpp, lines 490–504](src/crypto/PasswordStore.cpp#L490-L504) · [src/sbc/sbc_legacy.cpp, lines 109–137](src/sbc/sbc_legacy.cpp#L109-L137) · [lines 143–161](src/sbc/sbc_legacy.cpp#L143-L161)

The application reads entire files with `QFile::readAll()`, reserves storage using `numPrintChar`, allocates decompression output using `rawLen`, and creates additional buffers during Base64 decoding and line splitting. Without application-level limits, malformed files could cause excessive allocations or terminate the application.

| Resource | Suggested maximum |
|---|---:|
| Encrypted database | 64 MiB |
| Decompressed XML | 64 MiB |
| Header line | 1 KiB |
| Database entries | 100,000 |
| Individual field | 64 KiB |

These are starting values. Check them against legitimate existing databases. Apply limits before allocation, use bounded reads, and ensure saved databases satisfy the same limits, including encoding overhead.

### 1.4. Reduce the lifetime of the master passphrase

[src/SiteDatabase.h, lines 17–33](src/SiteDatabase.h#L17-L33) · [src/MainWindow.cpp, lines 250–268](src/MainWindow.cpp#L250-L268) · [src/crypto/PasswordStore.cpp, lines 141–201](src/crypto/PasswordStore.cpp#L141-L201)

The database retains the master passphrase in a normal `QString` throughout the unlocked session. Site passwords also remain in ordinary strings. The existing `secureZero()` function and key destructors are useful, but Qt strings use implicit sharing and several intermediate plaintext buffers are ordinary C++ vectors. Wiping one buffer cannot guarantee removal of every copy.

- Retain derived session key material in place of the original master passphrase where practical.
- Use dedicated, non-copyable secure memory containers for key material.
- Use RAII to clean up sensitive buffers on successful and exceptional paths.
- Wipe temporary plaintext buffers in both the legacy and modern readers.
- Consider protected memory and crash-dump restrictions where supported.

Each save currently generates a fresh salt. Plan how session keys, saving, and passphrase changes will work together as part of a future file-format revision.

### 1.5. Introduce a standard authenticated-encryption format

[src/crypto/PasswordStore.cpp, lines 123–139](src/crypto/PasswordStore.cpp#L123-L139) · [lines 390–419](src/crypto/PasswordStore.cpp#L390-L419) · [src/sbc/sbc_core.cpp](src/sbc/sbc_core.cpp) · [src/sbc/sbc_kdf.cpp](src/sbc/sbc_kdf.cpp)

FPMQ3 uses PBKDF2-HMAC-SHA256, HKDF key separation, SBC version 2 in CBC mode, and HMAC-SHA256 authentication. The container includes several good security decisions. The main concern is the assurance and maintenance burden of a proprietary cipher and internally implemented cryptographic primitives.

This review did not establish a cryptographic break in SBC. [OWASP's Cryptographic Storage Cheat Sheet](https://cheatsheetseries.owasp.org/cheatsheets/Cryptographic_Storage_Cheat_Sheet.html) recommends established algorithms and authenticated encryption modes.

Consider the following design for a future **FPMQ4**.

| Component | Recommendation |
|---|---|
| Cryptographic library | libsodium |
| Password derivation | Argon2id |
| Encryption | XChaCha20-Poly1305 |
| Salt | 16 random bytes |
| Nonce | 24 random bytes |
| Authentication | Integrated AEAD |
| Header protection | Authenticated associated data |
| Backward compatibility | Read FPMQ1–3 and legacy SBC |

See libsodium's documentation for [Argon2id key derivation](https://doc.libsodium.org/password_hashing/default_phf) and [XChaCha20-Poly1305 authenticated encryption](https://doc.libsodium.org/secret-key_cryptography/aead/chacha20-poly1305/xchacha20-poly1305_construction).

Retain SBC support for existing databases and research purposes. Migrate existing databases through an explicit, verified save operation.

## 2. Clipboard security

### 2.1. Prevent passwords from entering clipboard history

[src/ClipboardUtil.h, lines 34–61](src/ClipboardUtil.h#L34-L61)

The default 30-second cleanup is useful. Clearing the active clipboard cannot remove copies already retained by clipboard history, synchronization services, or third-party clipboard managers.

On Windows, use the registered clipboard format `ExcludeClipboardContentFromMonitorProcessing` to exclude sensitive copies from Windows clipboard history and synchronization. [Microsoft documents the supported clipboard formats](https://learn.microsoft.com/en-us/windows/win32/dataxchg/clipboard-formats).

### 2.2. Close alternate copy paths

[src/PasswordField.h, lines 21–30](src/PasswordField.h#L21-L30) · [src/ViewSiteEntry.cpp, lines 44–49](src/ViewSiteEntry.cpp#L44-L49) · [src/EditSiteEntry.cpp, lines 46–51](src/EditSiteEntry.cpp#L46-L51)

Selecting **Show password** changes the field to `QLineEdit::Normal`. [Qt permits ordinary copying in this mode](https://doc.qt.io/qt-6/qlineedit.html), including from read-only fields. These copies bypass `cliputil::copySensitive()` and its cleanup. This also applies to revealed master passphrases.

Centralize sensitive-field copy handling and automatically remask fields when their dialogs lose focus.

### 2.3. Improve clipboard cleanup reliability

[src/ClipboardUtil.h, lines 27–61](src/ClipboardUtil.h#L27-L61) · [src/MainWindow.cpp, lines 535–572](src/MainWindow.cpp#L535-L572) · [src/ViewSiteEntry.cpp, lines 60–63](src/ViewSiteEntry.cpp#L60-L63)

- If another application replaces the clipboard before timeout, `lastCopied()` can retain the previous password until another sensitive copy or shutdown.
- Each timer lambda retains a reference to the copied secret through a captured string.
- The countdown announces **Clipboard Cleared** independently of whether clearing succeeded.
- Copying from the View dialog does not update the main window's countdown.
- On Windows, native file dialogs can block dispatch of `QTimer` events, delaying both clipboard clearing and idle timeout processing. See the [Qt QFileDialog documentation](https://doc.qt.io/qt-6/qfiledialog.html).

Consolidate clipboard management into one controller with one timer and a verified cleanup result. Release stored secrets when clipboard ownership changes, preserve newer clipboard content, and account for delayed timers.

## 3. Session and password policies

### 3.1. Replace idle shutdown with secure locking

[src/MainWindow.cpp, lines 32–35](src/MainWindow.cpp#L32-L35) · [lines 619–648](src/MainWindow.cpp#L619-L648)

The one-hour inactivity timeout leaves an unattended database accessible for a long time. Expiration bypasses the unsaved-changes guard, so unsaved password changes can be permanently lost.

- Make the timeout configurable, with a five-minute default.
- Add a manual **Lock Database** command with `Ctrl+L`.
- Lock immediately on Windows workstation lock and suspend.
- Close or mask all sensitive dialogs, clear sensitive clipboard contents, and remove decrypted session data from memory.
- Preserve unsaved changes in encrypted form until reauthentication.

### 3.2. Strengthen master passphrase requirements

[src/MainWindow.cpp, lines 32–35](src/MainWindow.cpp#L32-L35) · [src/PreferencesDialog.h, lines 13–20](src/PreferencesDialog.h#L13-L20) · [src/PreferencesDialog.cpp, lines 54–65](src/PreferencesDialog.cpp#L54-L65) · [src/ChangeMasterPassphraseDialog.cpp, lines 52–65](src/ChangeMasterPassphraseDialog.cpp#L52-L65)

The effective minimum is six characters, with a default of eight. A copied password database can be subjected to offline guessing. Consider the following policy for new and changed credentials.

| Setting | Current | Suggested |
|---|---:|---:|
| Master passphrase minimum | 6 | 15 |
| Default master minimum | 8 | 16 |
| Generated site password length | 16 | 20 |
| Minimum selectable generated length | 1 | 12 |
| Clipboard timeout | 30 seconds | 15 seconds |
| Idle timeout | 60 minutes | 5 minutes |

These are proposed defaults. Continue to open existing databases regardless of their original passphrase length. Encourage multiword passphrases and provide a local strength indicator.

### 3.3. Exclude passwords from searches

[src/MainWindow.cpp, lines 482–533](src/MainWindow.cpp#L482-L533) · [src/PreferencesDialog.h, line 14](src/PreferencesDialog.h#L14)

Full-entry search is enabled by default. Both live filtering and Find Next search the password itself. Search results can disclose whether a masked password contains particular text, and sensitive search terms can remain visible.

Exclude passwords from both search paths. Search titles, sites, user IDs, and optionally comments. Clear the search field and cached search terms when switching databases or locking.

## 4. Database integrity and reliability

### 4.1. Validate XML before committing a save

[src/crypto/PasswordStore.cpp, lines 333–383](src/crypto/PasswordStore.cpp#L333-L383)

`serializeXml()` returns its output without checking `QXmlStreamWriter::hasError()`. [Qt documents that writer errors can produce malformed output](https://doc.qt.io/qt-6/qxmlstreamwriter.html). The application could encrypt and commit XML that subsequently fails to parse.

Check serialization errors, validate field contents, and confirm that generated XML can be parsed before replacing an existing database. The reader should also validate recognized root elements, expected element hierarchy, duplicate fields, entry and field size limits, and unexpected document type declarations.

### 4.2. Improve recovery from unsuccessful saves

[src/crypto/PasswordStore.cpp, lines 512–529](src/crypto/PasswordStore.cpp#L512-L529)

`QSaveFile` protects against many interrupted writes. Atomic replacement can still install a logically invalid database.

Verify the proposed replacement before committing it, particularly during format migration and master passphrase changes. Preserve the existing decision to avoid automatically retaining a `.bak` file protected by an obsolete passphrase. Consider a separately encrypted, user-controlled backup mechanism for recovery.

## 5. Additional hardening

| Area | Recommendation |
|---|---|
| Preferences | Validate all values loaded from [QSettings](src/MainWindow.cpp#L399-L414), including ranges and enum values. |
| Minimum site password | Enforce or remove the currently unused `minSiteLength` preference. |
| Password generation | Offer a uniformly weighted alphabet. The [current default](src/crypto/PasswordGenerator.cpp#L15-L27) intentionally doubles digit frequency. |
| File permissions | Restrict new database files to the current user where supported. |
| Dialog text | Use explicit plain-text rendering for externally supplied filenames and entry descriptions. |
| Dependencies | Review the [pinned zlib version](CMakeLists.txt#L146-L151) and use immutable dependency commit identifiers. |
| Release builds | Verify compiler and linker hardening, including ASLR, DEP, stack protection, and Control Flow Guard where supported. |
| Distribution | Digitally sign Windows executables and publish release checksums. |

## 6. Existing protections worth preserving

- Random salt per save and an OS-backed random generator.
- PBKDF2-HMAC-SHA256 with 600,000 iterations, consistent with [OWASP's PBKDF2 guidance](https://cheatsheetseries.owasp.org/cheatsheets/Password_Storage_Cheat_Sheet.html).
- Separate encryption and MAC keys, authentication before decryption, and full-length MAC comparison in the modern reader.
- Authenticated FPMQ3 version and KDF parameters, with fixed iteration-count validation before derivation.
- Explicit key-material cleanup and atomic file replacement.
- Masked password fields and automatic clipboard clearing.
- [Legacy migration tests](test/StoreTest.cpp) and [cryptographic known-answer tests](test/SbcKdfTest.cpp).

## 7. Recommended implementation order

### Phase 1 — Security and correctness fixes

Preserve the existing file format.

1. Correct legacy buffer bounds.
2. Correct modern header parsing.
3. Introduce allocation limits.
4. Validate XML serialization.
5. Add malformed-file and save-integrity regression tests.
6. Validate persisted preferences.

### Phase 2 — Desktop security

1. Introduce secure database locking.
2. Protect clipboard history and alternate copy paths.
3. Strengthen passphrase defaults.
4. Remove passwords from ordinary searches.
5. Improve sensitive-memory cleanup.
6. Add GUI security regression tests.

### Phase 3 — Cryptographic modernization

1. Define and document FPMQ4.
2. Integrate a maintained cryptographic library.
3. Introduce Argon2id and authenticated encryption.
4. Implement verified backward-compatible migration.
5. Conduct an independent security review before distribution.

**Begin with Phase 1.** These corrections address concrete defects in the current source and can proceed independently of any decision about the future of SBC.
