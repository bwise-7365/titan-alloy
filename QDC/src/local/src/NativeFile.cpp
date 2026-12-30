// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#include "NativeFile.hpp"
#include <algorithm>
#include <cwctype>
#include <cstdio>
#include <string_view>
#include <random>
#include <stdexcept>
#include <system_error>
#include <utility>

#ifdef _WIN32
#ifndef NOMINMAX
#define NOMINMAX
#endif
#include <windows.h>
#else
#include <cerrno>
#include <fcntl.h>
#include <sys/stat.h>
#include <unistd.h>
#if defined(__linux__) || defined(__APPLE__)
#include <sys/xattr.h>
#endif
#ifdef __linux__
#include <linux/fs.h>
#include <sys/syscall.h>
#endif
#endif

using std::exchange;
using std::int64_t;
using std::optional;
using std::runtime_error;
using std::size_t;
using std::span;
using std::system_error;
using std::to_string;
using std::uint64_t;

namespace qdc::local::native {
using domain::Kind;

void validateName(const Path& name) {
    const auto& text = name.native();

    if (text.empty() || name.has_parent_path() || (name == ".") || (name == "..") ||
        (text.find(Path::value_type{}) != text.npos)) {
        throw runtime_error("Expected a single non-empty file name");
    }
#ifdef _WIN32

    if ((text.back() == L'.') || (text.back() == L' ') || (text.find_first_of(L"<>:\"/\\|?*") != text.npos) ||
        std::ranges::any_of(text, [](wchar_t ch) { return ch < 32; })) {
        throw runtime_error("Invalid Windows file name");
    }

    auto base = text.substr(0, text.find(L'.'));

    while (!base.empty() && (base.back() == L' ')) {
        base.pop_back();
    }

    std::ranges::transform(base, base.begin(), [](wchar_t c) { return std::towupper(c); });

    if ((base == L"CON") || (base == L"PRN") || (base == L"AUX") || (base == L"NUL") ||
        (base == L"CONIN$") || (base == L"CONOUT$") ||
        ((base.size() == 4) && (base.starts_with(L"COM") || base.starts_with(L"LPT")) &&
         (std::wstring_view(L"0123456789¹²³").find(base.back()) != std::wstring_view::npos))) {
        throw runtime_error("Reserved Windows device name");
    }
#endif
}

#ifdef _WIN32
namespace {
[[noreturn]] void fail(const char* operation, DWORD error = GetLastError()) {
    throw system_error(static_cast<int>(error), std::system_category(), operation);
}

FileStamp info(HANDLE handle) {
    BY_HANDLE_FILE_INFORMATION data{};

    if (!GetFileInformationByHandle(handle, &data)) {
        fail("Inspect file");
    }

    if (data.dwFileAttributes & (FILE_ATTRIBUTE_REPARSE_POINT | FILE_ATTRIBUTE_DEVICE)) {
        throw runtime_error("Links, junctions and device files are unsupported");
    }

    auto kind = Kind::File;

    if (data.dwFileAttributes & FILE_ATTRIBUTE_DIRECTORY) {
        kind = Kind::Directory;
    }

    auto join = [](DWORD high, DWORD low) { return (uint64_t(high) << 32) | low; };
    return {kind, data.dwVolumeSerialNumber, join(data.nFileIndexHigh, data.nFileIndexLow),
            join(data.nFileSizeHigh, data.nFileSizeLow),
            join(data.ftLastWriteTime.dwHighDateTime, data.ftLastWriteTime.dwLowDateTime)};
}
}

optional<FileStamp> inspect(const Path& path) {
    HANDLE handle = CreateFileW(path.c_str(), FILE_READ_ATTRIBUTES,
        FILE_SHARE_READ | FILE_SHARE_WRITE | FILE_SHARE_DELETE, nullptr, OPEN_EXISTING,
        FILE_FLAG_BACKUP_SEMANTICS | FILE_FLAG_OPEN_REPARSE_POINT, nullptr);

    if (handle == INVALID_HANDLE_VALUE) {
        const auto code = GetLastError();
        if ((code == ERROR_FILE_NOT_FOUND) || (code == ERROR_PATH_NOT_FOUND)) {
            return {};
        }
        fail("Inspect path", code);
    }

    struct Guard {
        HANDLE handle;
        ~Guard() { CloseHandle(handle); }
    } guard{handle};
    return info(handle);
}

File::File(const Path& path, Mode mode) {
    // Nobody else may open a staging file.
    const char* action = "Create staging file";
    DWORD access = GENERIC_WRITE | FILE_READ_ATTRIBUTES;
    DWORD sharing = 0;
    DWORD creation = CREATE_NEW;

    if (mode == Mode::Read) {
        // Others may read a source but not change it.
        action = "Open source";
        access = GENERIC_READ;
        sharing = FILE_SHARE_READ;
        creation = OPEN_EXISTING;
    }

    handle_ = CreateFileW(path.c_str(), access, sharing, nullptr, creation,
                          FILE_FLAG_OPEN_REPARSE_POINT | FILE_FLAG_SEQUENTIAL_SCAN, nullptr);

    if (handle_ == INVALID_HANDLE_VALUE) {
        fail(action);
    }
}

File::~File() { closeQuietly(); }

void File::closeQuietly() noexcept {
    if (handle_) {
        CloseHandle(exchange(handle_, nullptr));
    }
}

FileStamp File::stamp() const { return info(handle_); }

size_t File::read(span<char> buffer) {
    DWORD count{};
    if (!ReadFile(handle_, buffer.data(), static_cast<DWORD>(buffer.size()), &count, nullptr)) {
        fail("Read source");
    }
    return count;
}

int64_t File::seek(int64_t offset, int origin) {
    LARGE_INTEGER position{}, result{};
    position.QuadPart = offset;
    DWORD from = FILE_END;

    if (origin == SEEK_SET) {
        from = FILE_BEGIN;
    }
    else if (origin == SEEK_CUR) {
        from = FILE_CURRENT;
    }

    if (!SetFilePointerEx(handle_, position, &result, from)) {
        fail("Seek in file");
    }

    return result.QuadPart;
}

void File::write(span<const char> buffer) {
    DWORD count{};

    if (!WriteFile(handle_, buffer.data(), static_cast<DWORD>(buffer.size()), &count, nullptr)) {
        fail("Write staging file");
    }

    if (count != buffer.size()) {
        throw runtime_error("Short write to staging file");
    }
}

void File::flush() {
    if (!FlushFileBuffers(handle_)) {
        fail("Flush staging file");
    }
}

void File::close() {
    if (!CloseHandle(exchange(handle_, nullptr))) {
        fail("Close file");
    }
}

bool rename(const Path& source, const Path& target, bool replace) {
    DWORD flags = 0;

    if (replace) {
        flags = MOVEFILE_REPLACE_EXISTING;
    }

    if (MoveFileExW(source.c_str(), target.c_str(), flags)) {
        return true;
    }

    const auto error = GetLastError();

    if (error == ERROR_NOT_SAME_DEVICE) {
        return false;
    }

    fail("Rename file or directory", error);
}

void requirePlainData(const Path& path) {
    WIN32_FIND_STREAM_DATA data{};
    auto handle = FindFirstStreamW(path.c_str(), FindStreamInfoStandard, &data, 0);

    if (handle == INVALID_HANDLE_VALUE) {
        const auto error = GetLastError();

        // A directory may have no streams, and some file systems never do.
        if ((error == ERROR_HANDLE_EOF) || (error == ERROR_INVALID_FUNCTION) || (error == ERROR_NOT_SUPPORTED)) {
            return;
        }
        fail("Inspect source data streams", error);
    }

    struct Guard {
        HANDLE handle;
        ~Guard() { FindClose(handle); }
    } guard{handle};

    do {
        if (std::wstring_view(data.cStreamName) != L"::$DATA") {
            throw runtime_error("Replacing this file would lose alternate data streams");
        }
    } while (FindNextStreamW(handle, &data));

    if (GetLastError() != ERROR_HANDLE_EOF) {
        fail("Inspect source data streams");
    }
}

bool caseAlias(const Path& source, const Path& target) {
    if ((source == target) || (source.parent_path() != target.parent_path())) {
        return false;
    }

    const auto a = source.filename().native();
    const auto b = target.filename().native();

    if (CompareStringOrdinal(a.c_str(), -1, b.c_str(), -1, TRUE) != CSTR_EQUAL) {
        return false;
    }

    WIN32_FIND_DATAW found{};
    HANDLE handle = FindFirstFileW(target.c_str(), &found);

    if (handle == INVALID_HANDLE_VALUE) {
        fail("Inspect rename target");
    }

    FindClose(handle);

    // A case-sensitive directory can have two different names for a hard link.
    return a == found.cFileName;
}

void remove(const Path& path, const FileStamp& expected) {
    // Check and delete through one handle, so that the path cannot be swapped
    // in between.
    HANDLE handle = CreateFileW(path.c_str(), DELETE | FILE_READ_ATTRIBUTES,
        FILE_SHARE_READ, nullptr, OPEN_EXISTING,
        FILE_FLAG_BACKUP_SEMANTICS | FILE_FLAG_OPEN_REPARSE_POINT, nullptr);

    if (handle == INVALID_HANDLE_VALUE) {
        fail("Open source for removal");
    }

    struct Guard {
        HANDLE handle;
        ~Guard() { CloseHandle(handle); }
    } guard{handle};
    const auto actual = info(handle);

    if (!expected.sameObject(actual) || ((actual.kind == Kind::File) && (actual != expected))) {
        throw runtime_error("Source changed before removal");
    }

    FILE_DISPOSITION_INFO disposition{TRUE};

    if (!SetFileInformationByHandle(handle, FileDispositionInfo, &disposition, sizeof(disposition))) {
        fail("Remove source");
    }
}

void publish(const Path& temporary, const Path& target, bool replace) {
    if (!rename(temporary, target, replace)) {
        throw runtime_error("Staging file and destination are on different volumes");
    }
}
#else
namespace {
[[noreturn]] void fail(const char* operation) {
    throw system_error(errno, std::generic_category(), operation);
}

FileStamp info(const struct stat& s) {
    if (!S_ISDIR(s.st_mode) && !S_ISREG(s.st_mode)) {
        throw runtime_error("Links and special files are unsupported");
    }
#ifdef __APPLE__

    const auto time = s.st_mtimespec;
#else
    const auto time = s.st_mtim;
#endif
    return {S_ISDIR(s.st_mode) ? Kind::Directory : Kind::File,
            uint64_t(s.st_dev), uint64_t(s.st_ino), uint64_t(s.st_size),
            uint64_t(time.tv_sec) * 1000000000u + time.tv_nsec};
}
}

optional<FileStamp> inspect(const Path& path) {
    struct stat s{};

    if (lstat(path.c_str(), &s) == 0) {
        return info(s);
    }

    if (errno == ENOENT) {
        return {};
    }

    fail("Inspect path");
}

File::File(const Path& path, Mode mode) {
    const bool input = mode == Mode::Read;

    // Without O_NONBLOCK, a pipe put in place of the file would block here.
    const int flags = input ? O_RDONLY | O_NONBLOCK : O_CREAT | O_EXCL | O_WRONLY;
    handle_ = ::open(path.c_str(), flags | O_CLOEXEC | O_NOFOLLOW, 0600);

    if (handle_ < 0) {
        fail(input ? "Open source" : "Create staging file");
    }
}

File::~File() { closeQuietly(); }

void File::closeQuietly() noexcept {
    if (handle_ >= 0) {
        ::close(exchange(handle_, -1));
    }
}

FileStamp File::stamp() const {
    struct stat s{};
    if (fstat(handle_, &s)) {
        fail("Inspect open file");
    }
    return info(s);
}

size_t File::read(span<char> buffer) {
    ssize_t n;

    do {
        n = ::read(handle_, buffer.data(), buffer.size());
    } while ((n < 0) && (errno == EINTR));

    if (n < 0) {
        fail("Read source");
    }

    return static_cast<size_t>(n);
}

int64_t File::seek(int64_t offset, int origin) {
    const auto result = lseek(handle_, offset, origin);
    if (result < 0) {
        fail("Seek in file");
    }
    return result;
}

void File::write(span<const char> buffer) {
    while (!buffer.empty()) {
        const auto n = ::write(handle_, buffer.data(), buffer.size());
        if ((n < 0) && (errno == EINTR)) {
            continue;
        }
        if (n < 0) {
            fail("Write staging file");
        }
        if (!n) {
            throw runtime_error("Short write to staging file");
        }
        buffer = buffer.subspan(n);
    }
}

void File::flush() {
    if (fsync(handle_)) {
        fail("Flush staging file");
    }
}

void File::close() {
    if (::close(exchange(handle_, -1))) {
        fail("Close file");
    }
}

bool rename(const Path& source, const Path& target, bool replace) {
    if (replace) {
        if (::rename(source.c_str(), target.c_str()) == 0) {
            return true;
        }
    }
    else {
#if defined(__linux__) && defined(SYS_renameat2)
        if (syscall(SYS_renameat2, AT_FDCWD, source.c_str(), AT_FDCWD, target.c_str(), RENAME_NOREPLACE) == 0) {
            return true;
        }
#elif defined(__APPLE__)
        if (renamex_np(source.c_str(), target.c_str(), RENAME_EXCL) == 0) {
            return true;
        }
#else
        errno = ENOSYS;
#endif
    }

    if (errno == EXDEV) {
        return false;
    }

    fail("Rename file or directory");
}

void requirePlainData(const Path& path) {
#if defined(__linux__) || defined(__APPLE__)
#ifdef __APPLE__
    const auto size = listxattr(path.c_str(), nullptr, 0, XATTR_NOFOLLOW);
#else
    const auto size = llistxattr(path.c_str(), nullptr, 0);
#endif

    if ((size < 0) && (errno != ENOTSUP)) {
        fail("Inspect source extended attributes");
    }

    if (size > 0) {
        throw runtime_error("Replacing this file would lose extended attributes");
    }
#else

    (void)path;
#endif
}

bool caseAlias(const Path&, const Path&) { return false; }

void remove(const Path& path, const FileStamp& expected) {
    const auto actual = required(path);

    if (!expected.sameObject(actual) || ((actual.kind == Kind::File) && (actual != expected))) {
        throw runtime_error("Source changed before removal");
    }

    const int result = expected.kind == Kind::Directory ? rmdir(path.c_str()) : unlink(path.c_str());

    if (result) {
        fail("Remove source");
    }
}

void publish(const Path& temporary, const Path& target, bool replace) {
    try {
        if (rename(temporary, target, replace)) {
            return;
        }
        throw runtime_error("Staging file and destination are on different volumes");
    }
    catch (const system_error& error) {
        const auto code = error.code().value();
        if (replace || ((code != ENOSYS) && (code != EINVAL) && (code != EOPNOTSUPP))) {
            throw;
        }
    }

    // link() is atomic and refuses to replace an existing name. The staging
    // guard removes the original link after publication.
    if (link(temporary.c_str(), target.c_str())) {
        fail("Publish staged file");
    }
}
#endif

namespace {
Path temporaryName(const Path& parent) {
    std::random_device random;
    return parent / (".qdc-" + to_string(random()) + "-" + to_string(random()) +
                     "-" + to_string(random()) + ".tmp");
}
}

StagedFile::StagedFile(const Path& parent)
    : path(temporaryName(parent)), file(path, File::Mode::CreateExclusive), identity(file.stamp()) {}

StagedFile::~StagedFile() {
    file.closeQuietly();

    try {
        if (auto stamp = inspect(path); stamp && identity.sameObject(*stamp)) {
            std::error_code ignored;
            std::filesystem::remove(path, ignored);
        }
    }
    catch (const std::exception&) {
        // Cleanup only removes a name whose identity still matches this staging file.
    }
}

optional<uint64_t> mountId(const Path& path) {
#if defined(__linux__) && defined(SYS_statx) && defined(STATX_MNT_ID)
    struct statx result{};

    if ((syscall(SYS_statx, AT_FDCWD, path.c_str(), AT_SYMLINK_NOFOLLOW, STATX_MNT_ID, &result) == 0) &&
        (result.stx_mask & STATX_MNT_ID)) {
        return result.stx_mnt_id;
    }
#else

    (void)path;
#endif
    return {};
}

FileStamp required(const Path& path) {
    if (auto stamp = inspect(path)) {
        return *stamp;
    }
    throw runtime_error("Path no longer exists");
}

FileStamp directory(const Path& path) {
    if (!path.is_absolute() || (path.native().find(Path::value_type{}) != Path::string_type::npos)) {
        throw runtime_error("An absolute directory path is required");
    }
#ifdef _WIN32

    if (path.native().starts_with(L"\\\\?\\") || path.native().starts_with(L"\\\\.\\")) {
        throw runtime_error("Windows device paths are unsupported");
    }
#endif

    // Check parents first. A metadata check on the final entry alone would
    // silently follow a junction or symlink in an intermediate component.
    std::vector<Path> chain;

    for (auto current = optional{domain::localPath(path)}; current; current = current->parent()) {
        if (current->parent()) {
            validateName(current->path.filename());
        }
        chain.push_back(current->path);
    }

    FileStamp stamp{};

    for (auto it = chain.rbegin(); it != chain.rend(); ++it) {
        stamp = required(*it);
        if (stamp.kind != Kind::Directory) {
            throw runtime_error("Expected a directory");
        }
    }

    return stamp;
}
} // namespace qdc::local::native

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
