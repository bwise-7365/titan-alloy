#include "DirectoryComparison.hpp"
#include "NativeFile.hpp"
#include <qdc/local/LocalDirectoryReader.hpp>
#include <QCryptographicHash>
#include <algorithm>
#include <array>
#include <stdexcept>

using std::runtime_error;

namespace qdc::local {
namespace {
using namespace app;
using namespace domain;

constexpr std::size_t comparisonEntryLimit = 250000;
constexpr std::size_t comparisonResultLimit = 25000;
constexpr unsigned comparisonDepthLimit = 128;

ComparedEntry presence(const Entry* entry) {
    if (!entry) {
        return ComparedEntry::Missing;
    }
    return entry->hidden ? ComparedEntry::Hidden : ComparedEntry::Visible;
}

Difference missingSide(const Entry* left) {
    return left ? Difference::LeftOnly : Difference::RightOnly;
}

bool unsupported(const Entry* entry) {
    return entry && (entry->link || ((entry->kind != Kind::File) && (entry->kind != Kind::Directory)));
}

class DirectoryComparison {
public:
    DirectoryComparison(const CompareDirectories& request, std::stop_token stop)
        : request_(request), stop_(stop), buffer_(request.sha256 ? 256 * 1024 : 0) {}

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
    std::stop_token stop_;
    LocalDirectoryReader reader_;
    ComparisonResults result_;
    std::size_t examined_ = 0;
    std::array<std::vector<FileStamp>, 2> ancestors_;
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

    Listing list(std::size_t side, const Path& relative, const FileStamp& expected) {
        check();
        const auto& root = side == 0 ? request_.left : request_.right;
        const auto location = relative.empty() ? root : localPath(root.path / relative);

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
                throw runtime_error(error->detail.empty() ? error->code.message() : error->detail);
            }
            if (native::directory(location.path) != expected) {
                throw runtime_error("Folder changed while it was being listed");
            }
            auto entries = std::get<Listing>(std::move(reply));

            // folders() steps through both sides together, so they need the same order.
            std::ranges::sort(entries, {}, &Entry::name);
            return entries;
        }
        catch (const std::exception& error) {
            throw runtime_error(std::string(side == 0 ? "Left folder could not be read. " :
                                                             "Right folder could not be read. ") + error.what());
        }
    }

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
        catch (const std::exception& error) {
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
        else if ((left ? left : right)->kind == Kind::Directory) {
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
        catch (const std::exception& error) {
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

app::ComparisonResults compareDirectories(const app::CompareDirectories& request, std::stop_token stop) {
    return DirectoryComparison(request, stop).run();
}
} // namespace qdc::local
