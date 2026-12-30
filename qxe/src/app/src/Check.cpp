#include <qxe/app/Check.hpp>
#include <qxe/xml/Validate.hpp>
#include <algorithm>
#include <iterator>

namespace qxe::app {
std::optional<GrammarKind> grammarKind(const base::Path& path) {
    auto extension = base::toUtf8(path.extension());
    std::ranges::transform(extension, extension.begin(),
                           [](char ch) { return ((ch >= 'A') && (ch <= 'Z')) ? char(ch - 'A' + 'a') : ch; });

    if (extension == ".dtd") {
        return GrammarKind::Dtd;
    }

    if (extension == ".xsd") {
        return GrammarKind::Schema;
    }

    if (extension == ".rng") {
        return GrammarKind::RelaxNg;
    }

    return {};
}

base::Diagnostics check(const xml::Source& source, const CheckOptions& options, const std::stop_token& stop) {
    auto found = xml::checkWellFormed(source, options.access);

    if (base::hasErrors(found)) {
        return found;
    }

    auto add = [&found](base::Diagnostics more) {
        std::ranges::move(more, std::back_inserter(found));
    };

    for (const auto& grammar : options.grammars) {
        if (stop.stop_requested()) {
            return found;
        }

        const auto kind = grammarKind(grammar);

        if (!kind) {
            add({{base::Severity::Error, "Not a .dtd, .xsd or .rng file", base::toUtf8(grammar), {}}});
        }
        else if (*kind == GrammarKind::Dtd) {
            add(xml::validateDtd(source, grammar, options.access));
        }
        else if (*kind == GrammarKind::Schema) {
            add(xml::validateSchema(source, grammar, options.access));
        }
        else {
            add(xml::validateRelaxNg(source, grammar, options.access));
        }
    }

    if (options.declared && !stop.stop_requested()) {
        const auto declared = xml::declaredGrammars(source);

        if (declared.dtd) {
            add(xml::validateDeclaredDtd(source, options.access));
        }

        if (declared.schema) {
            add(xml::validateDeclaredSchema(source, options.access));
        }

        if (!declared.dtd && !declared.schema) {
            add({{base::Severity::Error, "The document names no DTD or XML Schema",
                  source.path.empty() ? "<input>" : base::toUtf8(source.path), {}}});
        }
    }

    return found;
}

base::Result<xml::Source> open(const base::Path& path) {
    auto bytes = base::readFile(path);

    if (!bytes) {
        return base::Error{bytes.error()};
    }

    return xml::Source{std::move(*bytes), path};
}
} // namespace qxe::app
