#include <qxe/app/Guide.hpp>
#include <algorithm>

namespace qxe::app {
std::shared_ptr<const Guide> guide(const xml::Source& source, const CheckOptions& options,
                                   std::shared_ptr<const Guide> previous, const std::stop_token& stop) {
    // Everything that says which grammar applies comes before the content.
    const xml::Source outline{xml::outline(source.bytes), source.path, source.utf8};
    auto made = std::make_shared<Guide>();
    made->key = outline.bytes + '\n' + base::toUtf8(source.path) + (options.declared ? "\n+" : "\n-") +
                (options.access.external ? '+' : '-');

    for (const auto& path : options.grammars) {
        std::error_code error;
        const auto time = std::filesystem::last_write_time(path, error);
        made->key += '\n' + base::toUtf8(path) + '\n' + std::to_string(time.time_since_epoch().count());
    }

    if (previous && !previous->fromText && (previous->key == made->key)) {
        return previous;
    }

    for (const auto& path : options.grammars) {
        if (stop.stop_requested()) {
            return previous;
        }

        const auto kind = grammarKind(path);

        if (kind == GrammarKind::Dtd) {
            made->grammars.push_back(xml::vocabularyOfDtd(path, options.access));
        }
        else if (kind == GrammarKind::Schema) {
            made->grammars.push_back(xml::vocabularyOfSchema(path, options.access));
        }
        else if (kind == GrammarKind::RelaxNg) {
            made->grammars.push_back(xml::vocabularyOfRelaxNg(path, options.access));
        }
    }

    // Declarations inside the document are always at hand. Those in other
    // files are read only on request.
    auto access = options.access;
    access.external = access.external || options.declared;
    made->grammars.push_back(xml::vocabularyOfDeclaredDtd(outline, access));

    if (options.declared) {
        made->grammars.push_back(xml::vocabularyOfDeclaredSchema(outline, access));
    }

    made->entities = {"amp", "apos", "gt", "lt", "quot"};

    for (const auto& grammar : made->grammars) {
        made->entities.insert(grammar.entities.begin(), grammar.entities.end());
    }

    std::erase_if(made->grammars, [](const auto& grammar) { return grammar.elements.empty(); });

    if (made->grammars.empty()) {
        made->fromText = true;
        made->grammars.push_back(xml::vocabularyOfText(source.bytes));
    }

    return made;
}
} // namespace qxe::app
