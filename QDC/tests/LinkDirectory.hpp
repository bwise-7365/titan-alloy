// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#pragma once

#include <algorithm>
#include <filesystem>
#ifdef _WIN32
#ifndef NOMINMAX
#define NOMINMAX
#endif
#include <windows.h>
#include <winioctl.h>
#endif

namespace qdc::test {
#ifdef _WIN32
// A junction exercises the reparse-point guard even on Windows installations
// that do not grant the symlink privilege. Both paths are inside this fixture.
inline bool linkDirectory(const std::filesystem::path& target, const std::filesystem::path& link) {
    struct MountPoint {
        DWORD tag = IO_REPARSE_TAG_MOUNT_POINT;
        WORD length{}, reserved{}, substituteOffset{}, substituteSize{}, printOffset{}, printSize{};
        wchar_t names[4000]{};
    } data;
    const auto name = target.native();
    const auto substitute = L"\\??\\" + name;

    if (substitute.size() + name.size() + 2 > std::size(data.names)) {
        return false;
    }

    data.substituteSize = static_cast<WORD>(substitute.size() * sizeof(wchar_t));
    data.printOffset = data.substituteSize + sizeof(wchar_t);
    data.printSize = static_cast<WORD>(name.size() * sizeof(wchar_t));
    data.length = 8 + data.printOffset + data.printSize + sizeof(wchar_t);
    std::copy(substitute.begin(), substitute.end(), data.names);
    std::copy(name.begin(), name.end(), data.names + substitute.size() + 1);
    std::filesystem::create_directory(link);
    auto handle = CreateFileW(link.c_str(), GENERIC_WRITE, 0, nullptr, OPEN_EXISTING,
                              FILE_FLAG_OPEN_REPARSE_POINT | FILE_FLAG_BACKUP_SEMANTICS, nullptr);

    if (handle == INVALID_HANDLE_VALUE) {
        return false;
    }

    DWORD returned{};
    const bool ok = DeviceIoControl(handle, FSCTL_SET_REPARSE_POINT, &data, data.length + 8,
                                    nullptr, 0, &returned, nullptr);
    CloseHandle(handle);
    return ok;
}
#else
inline bool linkDirectory(const std::filesystem::path& target, const std::filesystem::path& link) {
    std::error_code error;
    std::filesystem::create_directory_symlink(target, link, error);
    return !error;
}
#endif

} // namespace qdc::test

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
