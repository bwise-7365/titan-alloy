#pragma once

#include <qxe/base/Diagnostic.hpp>
#include <qxe/xml/Source.hpp>
#include <optional>
#include <vector>

namespace qxe::app {
enum class GrammarKind { Dtd, Schema, RelaxNg };

// Judged by the extension: .dtd, .xsd or .rng.
std::optional<GrammarKind> grammarKind(const base::Path& path);

struct CheckOptions {
    std::vector<base::Path> grammars;
    // Also use the DTD or XML Schema that the document names.
    bool declared = false;
    xml::Access access;
};

// Checks that the document is well-formed, then against each grammar.
base::Diagnostics check(const xml::Source& source, const CheckOptions& options);

base::Result<xml::Source> open(const base::Path& path);
} // namespace qxe::app
