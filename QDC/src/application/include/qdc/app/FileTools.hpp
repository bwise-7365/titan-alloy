// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#pragma once

#include <qdc/app/Ports.hpp>

namespace qdc::app {
inline constexpr std::size_t previewLimit = 256 * 1024;
inline constexpr std::size_t editorLimit = 4 * 1024 * 1024;
inline constexpr std::size_t searchLimit = 1000;

// A file as it was read. Saving checks both stamps, so that it does not
// overwrite someone else's change.
struct Document {
    domain::Path path;
    domain::FileStamp parent;
    std::optional<domain::FileStamp> stamp; // Empty for a file that does not exist yet.
    std::string bytes;
    bool truncated = false;
};

struct ReadDocument {
    domain::Path path;
    bool preview = true;
    bool create = false;
};

struct SaveDocument {
    Document original;
    std::string bytes;
};

struct SearchFiles {
    domain::Location root;
    std::string pattern; // A file name mask. Empty finds everything.
    bool hidden = false;
};

struct SearchResults {
    std::vector<domain::Path> matches;
    std::size_t unreadable = 0; // Folders that had to be left out.
    bool limited = false; // Stopped early, so there may be more.
};

struct CompareDirectories {
    domain::Location left;
    domain::Location right;
    bool sha256 = false; // Compare the contents instead of the modification times.
};

enum class Difference { LeftOnly, RightOnly, Type, Size, Modified, Contents, Unavailable };
enum class ComparedEntry { Missing, Visible, Hidden };

struct ComparisonRow {
    domain::Path relative;
    Difference difference;
    ComparedEntry left;
    ComparedEntry right;
    std::string detail{};
};

struct ComparisonResults {
    std::vector<ComparisonRow> differences;
    std::size_t matchingFiles = 0;
    bool limited = false;
};

using FileTask = std::variant<ReadDocument, SaveDocument, SearchFiles, CompareDirectories>;
using FileReply = std::variant<Document, SearchResults, ComparisonResults, Cancelled, std::string>;

struct IFileTools {
    virtual ~IFileTools() = default;
    virtual FileReply run(const FileTask&, std::stop_token) const = 0;
};

struct IFileTasks {
    using Reply = std::function<void(FileReply)>;
    virtual ~IFileTasks() = default;
    // Reply runs on the owner thread. Cancel by requesting stop on the handle.
    virtual std::stop_source submit(FileTask, Reply) = 0;
};

// Starts other programs. False means that the program did not start.
struct ILauncher {
    virtual ~ILauncher() = default;
    virtual bool open(const domain::Path&) const = 0;
    virtual bool editor(const domain::Path& program, const domain::Path& file) const = 0;
    virtual bool terminal(const domain::Location&) const = 0;
    virtual bool command(const domain::Location&, const std::string& text) const = 0;
};
} // namespace qdc::app

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
