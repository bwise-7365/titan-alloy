// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#include <qdc/domain/Location.hpp>
#include <string_view>
#include <algorithm>

using std::optional;

namespace qdc::domain {
namespace {
bool isRoot(const Path& path) {
#ifdef _WIN32
    // MinGW and MSVC disagree about root_name() for UNC paths. In both
    // cases it is the share, not the server, that can be enumerated.
    std::wstring_view text = path.native();

    if (text.starts_with(L"\\\\")) {
        std::size_t start = 2;

        if (text.starts_with(L"\\\\?\\UNC\\")) {
            start = 8;
        }

        const auto serverEnd = text.find(L'\\', start);
        return (serverEnd == text.npos) || (text.find(L'\\', serverEnd + 1) == text.npos);
    }
#endif

    return path == path.root_path();
}
}

Location localPath(Path path) {
    path.make_preferred();

    // The separator belongs to a root such as C:\, and is dropped elsewhere.
    if (path.has_relative_path() && !path.has_filename()) {
        path = path.parent_path();
    }
    return {path};
}

optional<ArchiveFormat> archiveFormat(const Path& name) {
    // Only ASCII letters matter here, whatever the locale.
    auto lower = [](const Path& path) {
        auto text = path.native();

        for (auto& ch : text) {
            if ((ch >= 'A') && (ch <= 'Z')) {
                ch += 'a' - 'A';
            }
        }

        return Path(text);
    };
    const auto extension = lower(name.extension());

    if (extension == ".zip") {
        return ArchiveFormat::Zip;
    }

    if (extension == ".tar") {
        return ArchiveFormat::Tar;
    }

    if ((extension == ".tgz") || ((extension == ".gz") && (lower(name.stem().extension()) == ".tar"))) {
        return ArchiveFormat::GzipTar;
    }

    return {};
}

Location Location::child(const Path& name) const {
    auto child = *this;

    if (child.archive) {
        child.archive->directory /= name;
    }
    else {
        child.path /= name;
    }

    return child;
}

Path Location::leaf() const {
    if (archive && !archive->directory.empty()) {
        return archive->directory.filename();
    }

    if (archive && !archive->containers.empty()) {
        return archive->containers.back().filename();
    }

    return path.filename();
}

optional<Location> Location::parent() const {
    if (archive && (!archive->directory.empty() || !archive->containers.empty())) {
        auto result = *this;
        auto& position = *result.archive;
        if (!position.directory.empty()) {
            position.directory = position.directory.parent_path();
        }
        else {
            position.directory = position.containers.back().parent_path();
            position.containers.pop_back();
        }
        return result;
    }

    if (isRoot(path)) {
        return {};
    }

    return Location{path.parent_path()};
}

optional<Path> Location::childToward(const Location& descendant) const {
    auto child = descendant;

    while (auto up = child.parent()) {
        if (*up == *this) {
            return child.leaf();
        }
        child = *up;
    }

    return {};
}
} // namespace qdc::domain

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
