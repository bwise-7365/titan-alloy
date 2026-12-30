// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#include "DirectoryComparison.hpp"
#include "NativeFile.hpp"
#include <qdc/local/LocalDirectoryReader.hpp>
#include <QCryptographicHash>
#include <algorithm>
#include <array>
#include <stdexcept>

using std::exception;
using std::runtime_error;
using std::size_t;
using std::stop_token;

namespace qdc::local {
namespace {
using namespace app;
using namespace domain;

constexpr size_t comparisonEntryLimit = 250000;
constexpr size_t comparisonResultLimit = 25000;
constexpr unsigned comparisonDepthLimit = 128;

ComparedEntry presence(const Entry* entry) {
    if (!entry) {
        return ComparedEntry::Missing;
    }

    if (entry->hidden) {
        return ComparedEntry::Hidden;
    }

    return ComparedEntry::Visible;
}

Difference missingSide(const Entry* left) {
    if (left) {
        return Difference::LeftOnly;
    }

    return Difference::RightOnly;
}

bool isFolder(const Entry* entry) {
    return entry && (entry->kind == Kind::Directory);
}

// Links are not followed, since they may lead out of the tree or back into it.
bool unsupported(const Entry* entry) {
    return entry && (entry->link || ((entry->kind != Kind::File) && (entry->kind != Kind::Directory)));
}

// Goes through both trees side by side. Side 0 is the left one and side 1 the
// right one.
class DirectoryComparison {
public:
    DirectoryComparison(const CompareDirectories& request, stop_token stop)
        : request_(request), stop_(stop) {
        if (request.sha256) {
            buffer_.resize(256 * 1024);
        }
    }

    ComparisonResults run() {
        if (!request_.left.local() || !request_.right.local()) {
            throw runtime_error("Choose two local folders to compare");
        }

        Entry left, right;
        left.kind = right.kind = Kind::Directory;
        left.stamp = native::directory(request_.left.path);
        right.stamp = native::directory(request_.right.path);
        folders({}, &left, &right, 0);
        return std::move(result_);
    }

private:
    const CompareDirectories& request_;
    stop_token stop_;
    LocalDirectoryReader reader_;
    ComparisonResults result_;
    size_t examined_ = 0;
    std::array<std::vector<FileStamp>, 2> ancestors_; // Open folders, to notice a loop.
    std::vector<char> buffer_;

    void check() const {
        if (stop_.stop_requested()) {
            throw Cancelled{};
        }
    }

    void add(const Path& relative, Difference reason, const Entry* left, const Entry* right,
             std::string detail = {}) {
        if (result_.differences.size() == comparisonResultLimit) {
            result_.limited = true;
            return;
        }

        result_.differences.push_back({relative, reason, presence(left), presence(right), std::move(detail)});
    }

    Listing list(size_t side, const Path& relative, const FileStamp& expected) {
        check();
        const std::array roots{&request_.left, &request_.right};
        auto location = *roots.at(side);

        if (!relative.empty()) {
            location = localPath(location.path / relative);
        }

        try {
            if (std::ranges::any_of(ancestors_[side], [&](const auto& parent) { return parent.sameObject(expected); })) {
                throw runtime_error("Repeated ancestor directory");
            }
            if (native::directory(location.path) != expected) {
                throw runtime_error("Folder changed before it could be listed");
            }
            auto reply = reader_.list(location, stop_);
            check();
            if (const auto* error = std::get_if<FileError>(&reply)) {
                if (error->detail.empty()) {
                    throw runtime_error(error->code.message());
                }

                throw runtime_error(error->detail);
            }
            if (native::directory(location.path) != expected) {
                throw runtime_error("Folder changed while it was being listed");
            }
            auto entries = std::get<Listing>(std::move(reply));

            // folders() steps through both sides together, so they need the same order.
            std::ranges::sort(entries, {}, &Entry::name);
            return entries;
        }
        catch (const exception& error) {
            constexpr std::array messages{"Left folder could not be read. ", "Right folder could not be read. "};
            throw runtime_error(std::string(messages.at(side)) + error.what());
        }
    }

    // An entry is null where that side has nothing by this name.
    void folders(const Path& relative, const Entry* left, const Entry* right, unsigned depth) {
        if (depth > comparisonDepthLimit) {
            add(relative, Difference::Unavailable, left, right, "Folder depth limit reached");
            return;
        }

        Listing leftEntries, rightEntries;

        try {
            if (left) {
                leftEntries = list(0, relative, *left->stamp);
            }
            if (right) {
                rightEntries = list(1, relative, *right->stamp);
            }
        }
        catch (const exception& error) {
            if (relative.empty()) {
                throw;
            }
            add(relative, Difference::Unavailable, left, right, error.what());
            return; // An incomplete listing cannot establish that the other side is missing entries.
        }

        if (!left || !right) {
            add(relative, missingSide(left), left, right);
        }

        if (left) {
            ancestors_[0].push_back(*left->stamp);
        }

        if (right) {
            ancestors_[1].push_back(*right->stamp);
        }

        auto li = leftEntries.begin();
        auto ri = rightEntries.begin();

        while (!result_.limited && ((li != leftEntries.end()) || (ri != rightEntries.end()))) {
            if ((ri == rightEntries.end()) || ((li != leftEntries.end()) && (li->name < ri->name))) {
                entry(relative / li->name, &*li, nullptr, depth + 1);
                ++li;
            }
            else if ((li == leftEntries.end()) || (ri->name < li->name)) {
                entry(relative / ri->name, nullptr, &*ri, depth + 1);
                ++ri;
            }
            else {
                entry(relative / li->name, &*li, &*ri, depth + 1);
                ++li;
                ++ri;
            }
        }

        if (right) {
            ancestors_[1].pop_back();
        }

        if (left) {
            ancestors_[0].pop_back();
        }
    }

    void entry(const Path& relative, const Entry* left, const Entry* right, unsigned depth) {
        check();

        if (examined_++ == comparisonEntryLimit) {
            result_.limited = true;
            return;
        }

        if (unsupported(left) || unsupported(right)) {
            add(relative, Difference::Unavailable, left, right, "Link or special entry skipped");
        }
        else if ((left && !left->stamp) || (right && !right->stamp)) {
            add(relative, Difference::Unavailable, left, right, "Cannot read entry metadata");
        }
        else if (left && right && (left->kind != right->kind)) {
            add(relative, Difference::Type, left, right);
        }
        else if (isFolder(left) || isFolder(right)) {
            folders(relative, left, right, depth);
        }
        else if (!left || !right) {
            add(relative, missingSide(left), left, right);
        }
        else {
            files(relative, *left, *right);
        }
    }

    void files(const Path& relative, const Entry& left, const Entry& right) {
        if (left.stamp->size != right.stamp->size) {
            add(relative, Difference::Size, &left, &right);
            return;
        }
        if (!request_.sha256) {
            if (left.stamp->written != right.stamp->written) {
                add(relative, Difference::Modified, &left, &right);
            }
            else {
                ++result_.matchingFiles;
            }
            return;
        }

        try {
            const auto leftPath = request_.left.path / relative;
            const auto rightPath = request_.right.path / relative;
            bool different = false;

            // Equal stamps mean one and the same file, so there is nothing to read.
            if (*left.stamp != *right.stamp) {
                const auto leftHash = digest(leftPath, *left.stamp);
                const auto rightHash = digest(rightPath, *right.stamp);
                different = leftHash != rightHash;
            }

            // The left file may have changed while the right one was read.
            if ((native::required(leftPath) != *left.stamp) || (native::required(rightPath) != *right.stamp)) {
                throw runtime_error("A file changed during the comparison");
            }
            if (different) {
                add(relative, Difference::Contents, &left, &right);
            }
            else {
                ++result_.matchingFiles;
            }
        }
        catch (const exception& error) {
            add(relative, Difference::Unavailable, &left, &right, error.what());
        }
    }

    QByteArray digest(const Path& path, const FileStamp& expected) {
        check();
        native::directory(path.parent_path());
        native::File input(path, native::File::Mode::Read);

        if (input.stamp() != expected) {
            throw runtime_error("A file changed before it could be read");
        }

        QCryptographicHash hash(QCryptographicHash::Sha256);
        auto remaining = expected.size;

        for (;;) {
            check();
            const auto size = input.read(buffer_);
            if (size == 0) {
                break;
            }
            if (size > remaining) {
                throw runtime_error("A file grew during the comparison");
            }
            hash.addData(QByteArrayView(buffer_.data(), static_cast<qsizetype>(size)));
            remaining -= size;
        }

        if ((remaining != 0) || (input.stamp() != expected) || (native::required(path) != expected)) {
            throw runtime_error("A file changed during the comparison");
        }

        return hash.result();
    }
};
}

ComparisonResults compareDirectories(const CompareDirectories& request, stop_token stop) {
    return DirectoryComparison(request, stop).run();
}
} // namespace qdc::local

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
