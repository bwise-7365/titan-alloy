#pragma once

#include <qxe/xml/Source.hpp>
#include <string>

namespace qxe::xml {
// Re-indents the document by changing white space between elements and nothing
// else, down to quotes, character references, encoding and line ends. Elements
// with text in them and those with xml:space="preserve" stay as they are.
base::Result<std::string> format(const Source& source, const std::string& indent = "  ");
} // namespace qxe::xml
