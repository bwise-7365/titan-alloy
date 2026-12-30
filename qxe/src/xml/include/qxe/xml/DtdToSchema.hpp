#pragma once

#include <qxe/base/Diagnostic.hpp>
#include <qxe/xml/Source.hpp>
#include <map>
#include <optional>
#include <string>
#include <vector>

namespace qxe::xml {
struct SchemaFile {
    std::string name;
    std::string text;
};

struct ConvertedDtd {
    // The main schema first. An XML Schema file covers one namespace, so there
    // is another for each further one, which these files refer to by name.
    // Empty if the DTD cannot be converted.
    std::vector<SchemaFile> files;
    // Errors in the DTD, or warnings about what a schema cannot express. The
    // main schema starts with a comment that lists the warnings.
    base::Diagnostics diagnostics;
};

// Writes an XML Schema 1.0 that accepts the same documents. The files are named
// after the main one, such as "book.xsd". The prefixes, each with its URI, are
// for a DTD that does not declare them itself.
ConvertedDtd convertDtd(const base::Path& dtd, const std::string& name,
                        const std::map<std::string, std::string>& prefixes = {}, const Access& access = {});

// Writes them to the folder of the main file, which gets the name given here.
std::optional<base::Error> writeSchemas(const ConvertedDtd& converted, const base::Path& main);
} // namespace qxe::xml
