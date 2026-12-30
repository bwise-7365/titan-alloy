#include <qxe/xml/Vocabulary.hpp>
#include "LibXml.hpp"
#include "Markup.hpp"
#include "Uri.hpp"
#include <libxml/entities.h>
#include <libxml/valid.h>

// libxml2 2.15 hides the parts of a content model, but its replacement leaves
// out prefixes.
#if defined(__GNUC__)
#pragma GCC diagnostic ignored "-Wdeprecated-declarations"
#endif

namespace qxe::xml {
namespace {
std::string prefixed(const xmlChar* prefix, const xmlChar* name) {
    return prefix ? toStd(prefix) + ':' + toStd(name) : toStd(name);
}

void collect(const xmlElementContent* content, std::set<Name>& names) {
    // A long list leans to the right, so follow that side without recursion.
    for (; content; content = content->c2) {
        if (content->type == XML_ELEMENT_CONTENT_ELEMENT) {
            names.insert({prefixed(content->prefix, content->name), {}});
            return;
        }

        collect(content->c1, names);
    }
}

void add(Vocabulary& vocabulary, const xmlDtd* dtd) {
    if (!dtd) {
        return;
    }

    for (const auto* node = dtd->children; node; node = node->next) {
        if (node->type == XML_ELEMENT_DECL) {
            const auto* element = reinterpret_cast<const xmlElement*>(node);
            auto& rule = vocabulary.elements[{prefixed(element->prefix, element->name), {}}];
            rule.empty = element->etype == XML_ELEMENT_TYPE_EMPTY;
            collect(element->content, rule.children);
        }
        else if (node->type == XML_ATTRIBUTE_DECL) {
            const auto* attribute = reinterpret_cast<const xmlAttribute*>(node);

            const auto name = prefixed(attribute->prefix, attribute->name);
            auto& rule = vocabulary.elements[{toStd(attribute->elem), {}}];
            auto& values = rule.attributes[name];

            for (const auto* value = attribute->tree; value; value = value->next) {
                values.insert(toStd(value->name));
            }

            if (attribute->def == XML_ATTRIBUTE_REQUIRED) {
                rule.requiredAttributes.insert(name);
            }
        }
        else if (node->type == XML_ENTITY_DECL) {
            const auto kind = reinterpret_cast<const xmlEntity*>(node)->etype;

            if ((kind == XML_INTERNAL_GENERAL_ENTITY) || (kind == XML_EXTERNAL_GENERAL_PARSED_ENTITY)) {
                vocabulary.entities.insert(toStd(node->name));
            }
        }
    }
}

// Once all the declarations are in, as an element may allow any of them.
void finish(Vocabulary& vocabulary, const xmlDtd* internal, const xmlDtd* external, const std::string& root) {
    std::set<Name> all;

    for (const auto& [name, rule] : vocabulary.elements) {
        all.insert(name);
    }

    for (const auto* dtd : {internal, external}) {
        for (const auto* node = dtd ? dtd->children : nullptr; node; node = node->next) {
            const auto* element = reinterpret_cast<const xmlElement*>(node);

            if ((node->type == XML_ELEMENT_DECL) && (element->etype == XML_ELEMENT_TYPE_ANY)) {
                vocabulary.elements[{prefixed(element->prefix, element->name), {}}].children = all;
            }
        }
    }

    // Without a document type declaration, any element could be the outermost.
    if (root.empty()) {
        vocabulary.roots = std::move(all);
    }
    else {
        vocabulary.roots.insert({root, {}});
    }
}
}

Vocabulary vocabularyOfDtd(const base::Path& path, const Access& access) {
    Vocabulary vocabulary;
    vocabulary.prefixed = true;
    Collector ignored(Source{{}, path});
    const auto dtd = parseDtd(path, access, ignored);
    add(vocabulary, dtd.get());
    finish(vocabulary, dtd.get(), nullptr, {});
    return vocabulary;
}

Vocabulary vocabularyOfDeclaredDtd(const Source& source, const Access& access) {
    Vocabulary vocabulary;
    vocabulary.prefixed = true;
    Collector ignored(source);
    Loader loader(access, ignored);
    const auto doc = parse(source, loader);
    const auto* internal = doc ? doc->intSubset : nullptr;

    if (!internal) {
        return vocabulary;
    }

    add(vocabulary, internal);
    add(vocabulary, doc->extSubset);

    if (!vocabulary.elements.empty()) {
        finish(vocabulary, internal, doc->extSubset, toStd(internal->name));
    }

    return vocabulary;
}

Vocabulary vocabularyOfText(std::string_view text) {
    struct Open {
        std::string tag;
        Name name;
        Prefixes prefixes;
    };
    Vocabulary vocabulary;
    std::vector<Open> open;
    Splitter splitter(text);

    for (Token token{}; splitter.next(token);) {
        if (token.kind == TokenKind::End) {
            const auto tag = tagName(token.text);

            for (auto i = open.size(); i > 0; --i) {
                if (open[i - 1].tag == tag) {
                    open.resize(i - 1);
                    break;
                }
            }

            continue;
        }

        if ((token.kind != TokenKind::Start) && (token.kind != TokenKind::Empty)) {
            continue;
        }

        Open element{std::string(tagName(token.text)), {}, open.empty() ? Prefixes() : open.back().prefixes};
        declare(element.prefixes, token.text);
        const auto colon = element.tag.find(':');
        const auto prefix = (colon == element.tag.npos) ? std::string() : element.tag.substr(0, colon);
        const auto space = element.prefixes.find(prefix);
        element.name = {(colon == element.tag.npos) ? element.tag : element.tag.substr(colon + 1),
                        (space == element.prefixes.end()) ? std::string() : space->second};

        if (open.empty()) {
            vocabulary.roots.insert(element.name);
        }
        else {
            vocabulary.elements[open.back().name].children.insert(element.name);
        }

        auto& rule = vocabulary.elements[element.name];

        for (const auto& [name, value] : attributes(token.text)) {
            if (!name.starts_with("xmlns")) {
                rule.attributes[std::string(name)];
            }
        }

        if (token.kind == TokenKind::Start) {
            open.push_back(std::move(element));
        }
    }

    return vocabulary;
}

std::string outline(std::string_view text) {
    Splitter splitter(text);

    for (Token token{}; splitter.next(token);) {
        if (token.kind == TokenKind::Empty) {
            return std::string(text.substr(0, token.to()));
        }

        if (token.kind == TokenKind::Start) {
            return std::string(text.substr(0, token.to() - 1)) + "/>";
        }
    }

    // Any name will do, as only the declarations matter.
    return std::string(text) + "<x/>";
}
} // namespace qxe::xml
