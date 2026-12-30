// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#include <qdc/local/FileTools.hpp>
#include <qdc/local/LocalDirectoryReader.hpp>
#include "NativeFile.hpp"
#include "DirectoryComparison.hpp"
#include <QDir>
#include <QRegularExpression>
#include <algorithm>
#include <array>
#include <set>
#include <stdexcept>

using std::is_same_v;
using std::min;
using std::runtime_error;
using std::size_t;
using std::stop_token;

namespace qdc::local {
namespace {
using namespace app;
using namespace domain;
namespace fs = std::filesystem;

void check(stop_token stop) {
    if (stop.stop_requested()) {
        throw Cancelled{};
    }
}

FileStamp parentOf(const Path& path) {
    native::validateName(path.filename());
    return native::directory(path.parent_path());
}

// Reads the whole file, or the first part of it for a preview. Fails if the file
// changes meanwhile, so the result is never a mixture.
Document load(const ReadDocument& request, stop_token stop) {
    Document file{request.path, parentOf(request.path), native::inspect(request.path), {}};

    if (request.create) {
        if (file.stamp) {
            throw runtime_error("A file or directory already exists at this name");
        }
        return file;
    }

    if (!file.stamp || (file.stamp->kind != Kind::File)) {
        throw runtime_error("Select an ordinary file");
    }

    auto limit = editorLimit;

    if (request.preview) {
        limit = previewLimit;
    }

    file.truncated = file.stamp->size > limit;

    if (file.truncated && !request.preview) {
        throw runtime_error("The file exceeds the 4 MiB limit for the built-in editor");
    }

    native::File input(request.path, native::File::Mode::Read);

    if (input.stamp() != *file.stamp) {
        throw runtime_error("The file changed before it was opened");
    }

    file.bytes.resize(static_cast<size_t>(min<std::uintmax_t>(limit, file.stamp->size)));
    auto remaining = std::span(file.bytes);

    while (!remaining.empty()) {
        check(stop);
        const auto bytes = input.read(remaining.first(min<size_t>(remaining.size(), 65536)));
        if (!bytes) {
            throw runtime_error("The file ended before the expected size");
        }
        remaining = remaining.subspan(bytes);
    }

    if (input.stamp() != *file.stamp) {
        throw runtime_error("The file changed while it was being read");
    }

    input.close();
    return file;
}

// Writes a new file beside the old one, and replaces the old one only at the
// end. A failure leaves the old file as it was.
Document save(const SaveDocument& request, stop_token stop) {
    const auto& original = request.original;

    if ((request.bytes.size() > editorLimit) || original.truncated) {
        throw runtime_error("Save requires a complete document of at most 4 MiB");
    }

    auto recheck = [&] {
        check(stop);
        if (!original.parent.sameObject(parentOf(original.path)) ||
            (native::inspect(original.path) != original.stamp)) {
            throw runtime_error("The file or its folder changed on disk. Reopen it before saving.");
        }

        // The new file would not have the extra streams or attributes of the old one.
        if (original.stamp) {
            native::requirePlainData(original.path);
        }
    };
    recheck();
    native::StagedFile staged(original.path.parent_path());
    auto remaining = std::span(request.bytes);

    while (!remaining.empty()) {
        check(stop);
        auto block = remaining.first(min<size_t>(remaining.size(), 65536));
        staged.file.write(block);
        remaining = remaining.subspan(block.size());
    }

    staged.file.flush();
    staged.file.close();
#ifndef _WIN32

    // The staging file is private. Give it the permissions of the file that it
    // replaces, except for special ones such as set-user-ID.
    if (original.stamp) {
        using fs::perms;
        constexpr auto ordinary = perms::owner_all | perms::group_all | perms::others_all;
        fs::permissions(staged.path, fs::status(original.path).permissions() & ordinary);
    }
#endif

    const auto stamp = native::required(staged.path);

    if (!staged.identity.sameObject(stamp) || (stamp.size != request.bytes.size())) {
        throw runtime_error("The temporary file changed before publishing the edit");
    }

    // The file may have changed while the new one was being written.
    recheck();
    native::publish(staged.path, original.path, original.stamp.has_value());
    return {original.path, original.parent, stamp, request.bytes};
}

QString nameOf(const Path& path) {
#ifdef _WIN32
    return QString::fromStdWString(path.native());
#else
    return QString::fromUtf8(path.native());
#endif
}

SearchResults search(const SearchFiles& request, stop_token stop) {
    const auto root = native::directory(request.root.path);
    auto pattern = QString::fromStdString(request.pattern);

    if (pattern.isEmpty()) {
        pattern = "*";
    }

    const QRegularExpression matcher(QRegularExpression::wildcardToRegularExpression(pattern),
                                     QRegularExpression::CaseInsensitiveOption);

    if (!matcher.isValid()) {
        throw runtime_error("Invalid filename pattern");
    }

    std::set<std::pair<std::uint64_t, std::uint64_t>> visited{{root.volume, root.index}};
    struct Pending { Location path; FileStamp stamp; };
    std::vector<Pending> pending{{request.root, root}};
    SearchResults result;
    LocalDirectoryReader reader;
    size_t inspected = 0;

    while (!pending.empty()) {
        check(stop);
        auto next = std::move(pending.back());
        pending.pop_back();

        // Something else may be at this path by now, such as a link to elsewhere.
        try {
            if (!next.stamp.sameObject(native::directory(next.path.path))) {
                ++result.unreadable;
                continue;
            }
        }
        catch (const std::exception&) {
            ++result.unreadable;
            continue;
        }
        auto entries = reader.list(next.path, stop);
        check(stop);
        const auto* list = std::get_if<Listing>(&entries);
        if (!list) {
            ++result.unreadable;
            continue;
        }
        for (const auto& entry : *list) {
            check(stop);
            if ((++inspected > 250000) || (result.matches.size() == searchLimit)) {
                result.limited = true;
                return result;
            }
            if (!request.hidden && entry.hidden) {
                continue;
            }
            auto path = next.path.path / entry.name;
            if (matcher.match(nameOf(entry.name)).hasMatch()) {
                result.matches.push_back(path);
            }

            // A folder can be reached twice, through a mount for example. Search it once.
            if ((entry.kind == Kind::Directory) && entry.stamp &&
                visited.emplace(entry.stamp->volume, entry.stamp->index).second) {
                pending.push_back({{std::move(path)}, *entry.stamp});
            }
        }
    }

    std::ranges::sort(result.matches);
    return result;
}
}

FileReply FileTools::run(const FileTask& request, stop_token stop) const {
    try {
        check(stop);
        return std::visit([stop](const auto& task) -> FileReply {
            using Task = std::decay_t<decltype(task)>;
            if constexpr (is_same_v<Task, ReadDocument>) {
                return load(task, stop);
            }
            else if constexpr (is_same_v<Task, SaveDocument>) {
                return save(task, stop);
            }
            else if constexpr (is_same_v<Task, SearchFiles>) {
                return search(task, stop);
            }
            else {
                return compareDirectories(task, stop);
            }
        }, request);
    }
    catch (const Cancelled& error) {
        return error;
    }
    catch (const std::exception& error) {
        return std::string(error.what());
    }
}
} // namespace qdc::local

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
