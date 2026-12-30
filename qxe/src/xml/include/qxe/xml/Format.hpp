#pragma once

#include <qxe/xml/Source.hpp>
#include <string>

namespace qxe::xml {
// Re-indents the document. Only white space between elements changes: text,
// mixed content and xml:space="preserve" are left alone. The encoding is kept,
// and so are CRLF line ends, except in UTF-16.
base::Result<std::string> format(const Source& source, const std::string& indent = "  ");
} // namespace qxe::xml
