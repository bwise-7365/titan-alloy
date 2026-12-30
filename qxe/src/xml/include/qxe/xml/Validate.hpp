#pragma once

#include <qxe/base/Diagnostic.hpp>
#include <qxe/xml/Source.hpp>

namespace qxe::xml {
// Each returns what it found. The document passed if there are no errors.
base::Diagnostics checkWellFormed(const Source& source, const Access& access = {});
base::Diagnostics validateDtd(const Source& source, const base::Path& dtd, const Access& access = {});
base::Diagnostics validateRelaxNg(const Source& source, const base::Path& schema, const Access& access = {});
base::Diagnostics validateSchema(const Source& source, const base::Path& schema, const Access& access = {});

// The grammars that a document names for itself.
struct Declared {
    bool dtd = false;
    bool schema = false;
};

Declared declaredGrammars(const Source& source);

// These follow the document's own references, so they imply Access::external.
base::Diagnostics validateDeclaredDtd(const Source& source, const Access& access = {});
base::Diagnostics validateDeclaredSchema(const Source& source, const Access& access = {});
} // namespace qxe::xml
