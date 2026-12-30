#pragma once

#include <qxe/base/File.hpp>
#include <qxe/xml/Encoding.hpp>
#include <optional>
#include <string>

namespace qxe::app {
// A file as an editor sees it: UTF-8 text that remembers how it was stored.
struct TextFile {
    base::Path path;
    std::string text;
    xml::Encoding encoding;
    // When the file was last read or written here.
    std::filesystem::file_time_type time;
};

base::Result<TextFile> openText(const base::Path& path);

// For a file with bytes that are wrong for its encoding: reads it as
// windows-1252, the usual culprit. Empty if that is not the problem.
std::optional<TextFile> openMislabelled(const base::Path& path);

// For a result that has no file yet. The name is for output that does not
// declare its encoding itself, as in HTML or plain text.
base::Result<TextFile> textOf(std::string_view bytes, const std::string& encoding = {});

// Stores the text in the encoding it declares, and updates the rest.
std::optional<base::Error> saveText(TextFile& file);

// Whether something else has written or removed the file since.
bool changedOnDisk(const TextFile& file);
} // namespace qxe::app
