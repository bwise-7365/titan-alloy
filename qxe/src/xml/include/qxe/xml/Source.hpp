#pragma once

#include <qxe/base/File.hpp>
#include <string>

namespace qxe::xml {
class Catalog;

// A document in memory. The path names it in messages and is the starting
// point for its relative references. It is empty for text without a file.
struct Source {
    std::string bytes;
    base::Path path;
    // The bytes are UTF-8, whatever the XML declaration says. So it is in an
    // editor, where the declaration describes the file on disk.
    bool utf8 = false;
};

// What a document may pull in while it is being read.
//
// Nothing here reaches the network, ever. Files that the user names, such as a
// schema or stylesheet, may load their own local parts. Files that the document
// itself names (external DTDs and entities, XSLT document()) need "external".
struct Access {
    bool external = false;
    const Catalog* catalog = nullptr;
};
} // namespace qxe::xml
