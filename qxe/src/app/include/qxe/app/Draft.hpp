#pragma once

#include <qxe/app/TextFile.hpp>
#include <optional>

// Copies of unsaved text, from which it can be recovered after a crash.
namespace qxe::app {
// Keeps everything about the document, including the time of its real file, so
// that a later change of that file is still noticed.
std::optional<base::Error> writeDraft(const base::Path& draft, const TextFile& file);
base::Result<TextFile> readDraft(const base::Path& draft);
} // namespace qxe::app
