#include <qdc/local/LocalDirectoryReader.hpp>
#include "NativeFile.hpp"
#include "Archive.hpp"

#ifdef _WIN32
#ifndef NOMINMAX
#define NOMINMAX
#endif
#include <windows.h>
#endif

namespace qdc::local {
namespace fs = std::filesystem;
using namespace domain;

namespace {
Kind kindOf(const fs::file_status& status) {
    if (fs::is_directory(status)) {
        return Kind::Directory;
    }

    if (fs::is_regular_file(status)) {
        return Kind::File;
    }

    return Kind::Other;
}

Entry describe(const fs::directory_entry& item) {
    Entry entry;
    entry.name = item.path().filename();
    std::error_code ec;
    const auto status = item.status(ec);
    entry.kind = kindOf(status);
    entry.link = item.is_symlink(ec);
    entry.hidden = entry.name.native().front() == '.';

#ifdef _WIN32
    const DWORD flags = GetFileAttributesW(item.path().c_str());
    if (flags != INVALID_FILE_ATTRIBUTES) {
        entry.hidden |= (flags & (FILE_ATTRIBUTE_HIDDEN | FILE_ATTRIBUTE_SYSTEM)) != 0;
        entry.link |= (flags & FILE_ATTRIBUTE_REPARSE_POINT) != 0;
        for (auto [flag, letter] : {std::pair{FILE_ATTRIBUTE_READONLY, 'r'},
                                    std::pair{FILE_ATTRIBUTE_HIDDEN, 'h'},
                                    std::pair{FILE_ATTRIBUTE_SYSTEM, 's'},
                                    std::pair{FILE_ATTRIBUTE_ARCHIVE, 'a'}}) {
            entry.attributes += flags & flag ? letter : '-';
        }
    }
#else
    if (status.permissions() != fs::perms::unknown) {
        const auto bits = static_cast<unsigned>(status.permissions());
        for (int bit = 8; bit >= 0; --bit) {
            entry.attributes += (bits & (1u << bit)) ? "xwr"[bit % 3] : '-';
        }
    }
#endif
    if (entry.link) {
        entry.attributes += '@';
    }
    if (entry.kind == Kind::File) {
        const auto bytes = item.file_size(ec);
        if (!ec) {
            entry.size = bytes;
        }
    }
    const auto time = item.last_write_time(ec);
    if (!ec) {
        entry.modified = std::chrono::time_point_cast<std::chrono::milliseconds>(
            fs::file_time_type::clock::to_sys(time));
    }
    if (!entry.link && ((entry.kind == Kind::File) || (entry.kind == Kind::Directory))) {
        try {
            entry.stamp = native::inspect(item.path());
            if (entry.stamp && (entry.stamp->kind != entry.kind)) {
                entry.stamp.reset();
            }
        }
        catch (const std::exception&) {
            // An unreadable or disappearing entry stays visible but cannot be copied.
        }
    }
    return entry;
}
}

std::shared_ptr<const ArchiveIndex> LocalDirectoryReader::archiveIndex(
        const Location& location, const std::function<void()>& checkpoint) const {
    checkpoint();
    native::directory(location.path.parent_path());
    if (!location.archive || !location.archive->container ||
        (native::required(location.path) != *location.archive->container)) {
        throw std::runtime_error("The archive changed or is unavailable. Return to its folder and reopen it.");
    }

    // One index serves every folder in the archive.
    auto key = location;
    key.archive->directory.clear();
    {
        std::lock_guard lock(cacheMutex_);
        if (cachedIndex_ && (cachedArchive_ == key)) {
            return cachedIndex_;
        }
    }

    ArchiveStream archive(location, checkpoint);
    auto index = std::make_shared<const ArchiveIndex>(archive.index());
    {
        std::lock_guard lock(cacheMutex_);
        cachedArchive_ = key;
        cachedIndex_ = index;
    }
    return index;
}

app::ListResult LocalDirectoryReader::listArchive(const Location& location, std::stop_token stop) const {
    try {
        auto index = archiveIndex(location, [stop] {
            if (stop.stop_requested()) {
                throw app::Cancelled{};
            }
        });
        return index->list(location.archive->directory);
    }
    catch (const app::Cancelled&) {
        return app::Cancelled{};
    }
    catch (const std::exception& error) {
        // Tell a deleted archive from a damaged one, so that its tab can move up.
        std::error_code code;
        if (!fs::exists(location.path, code) && !code) {
            code = std::make_error_code(std::errc::no_such_file_or_directory);
        }
        return app::FileError{"Read archive", location.path, code, error.what()};
    }
}

app::ListResult LocalDirectoryReader::list(const Location& location, std::stop_token stop) const {
    if (stop.stop_requested()) {
        return app::Cancelled{};
    }

    if (location.archive) {
        return listArchive(location, stop);
    }

    std::error_code ec;
    fs::directory_iterator it(location.path, ec);

    if (ec) {
        return app::FileError{"Open directory", location.path, ec};
    }

    Listing entries;

    while (it != fs::directory_iterator{}) {
        if (stop.stop_requested()) {
            return app::Cancelled{};
        }
        entries.push_back(describe(*it));
        it.increment(ec);
        if (ec) {
            return app::FileError{"Read directory", location.path, ec};
        }
    }

    return entries;
}
} // namespace qdc::local
