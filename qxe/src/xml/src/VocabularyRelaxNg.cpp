#include <qxe/xml/Vocabulary.hpp>
#include "LibXml.hpp"
#include "Uri.hpp"
#include <libxml/uri.h>
#include <algorithm>

// Reads the pattern structure of a RELAX NG schema. It does not have to be
// exact: a mistake here only means a suggestion too many or too few.
namespace qxe::xml {
namespace {
constexpr std::string_view relaxNg = "http://relaxng.org/ns/structure/1.0";
// Not a valid name, so no definition can clash with it.
const std::string startKey = "<start>";

using Nodes = std::vector<const xmlNode*>;

bool is(const xmlNode* node, std::string_view name) {
    return (node->type == XML_ELEMENT_NODE) && node->ns && (toStd(node->ns->href) == relaxNg) &&
           (toStd(node->name) == name);
}

std::string trimmed(const std::string& text) {
    const auto start = text.find_first_not_of(" \t\r\n");
    return (start == text.npos) ? std::string() : text.substr(start, text.find_last_not_of(" \t\r\n") - start + 1);
}

std::string attribute(const xmlNode* node, const char* name) {
    return trimmed(toStd(XmlString(xmlGetNoNsProp(node, reinterpret_cast<const xmlChar*>(name))).get()));
}

class Reader {
public:
    explicit Reader(const Access& access)
        : collector_(Source{}), loader_({true, access.catalog}, collector_) {}

    Vocabulary read(const base::Path& path) {
        if (const auto* root = load(fileUri(path))) {
            if (is(root, "grammar")) {
                define(root, {});
                Contents contents;

                for (const auto* node : definitions_[startKey]) {
                    follow(node, false, contents);
                }

                vocabulary_.roots = contents.children;
            }
            else {
                Contents contents;
                visit(root, false, contents);
                vocabulary_.roots = contents.children;
            }
        }

        // Elements found on the way wait here, since a schema can be deep.
        while (!waiting_.empty()) {
            const auto [name, node] = waiting_.back();
            waiting_.pop_back();
            Contents contents;
            follow(node, false, contents);
            // An element may be declared twice, once empty and once not.
            const bool first = !vocabulary_.elements.contains(name);
            auto& rule = vocabulary_.elements[name];
            rule.empty = contents.children.empty() && !contents.text && (first || rule.empty);
            rule.children.merge(contents.children);

            for (auto& [attribute, values] : contents.attributes) {
                rule.attributes[attribute].merge(values);
            }

            if (first) {
                rule.requiredAttributes = contents.required;
            }
            else {
                // Only what every declaration requires is sure to be right.
                std::erase_if(rule.requiredAttributes,
                              [&](const auto& each) { return !contents.required.contains(each); });
            }
        }

        return std::move(vocabulary_);
    }

private:
    struct Contents {
        std::set<Name> children;
        std::set<std::string> required;
        std::map<std::string, std::set<std::string>> attributes;
        bool text = false;
        std::set<const xmlNode*> followed;
    };

    const xmlNode* load(const std::string& uri) {
        if (const auto known = documents_.find(uri); known != documents_.end()) {
            return known->second ? xmlDocGetRootElement(known->second.get()) : nullptr;
        }

        auto& document = documents_[uri];

        if (const auto loaded = loader_.load(uri)) {
            const auto parser = makeParser(loader_);
            document = parse(parser.get(), loader_, loaded->bytes, loaded->uri, XML_PARSE_NOENT);
        }

        return document ? xmlDocGetRootElement(document.get()) : nullptr;
    }

    const xmlNode* loadFrom(const xmlNode* node) {
        const XmlString base(xmlNodeGetBase(node->doc, node));
        const XmlString uri(xmlBuildURI(toXml(attribute(node, "href")), base.get()));
        return uri ? load(toStd(uri.get())) : nullptr;
    }

    static std::string keyOf(const xmlNode* node) {
        return is(node, "start") ? startKey : is(node, "define") ? attribute(node, "name") : std::string();
    }

    static void overridden(const xmlNode* parent, std::set<std::string>& keys) {
        for (const auto* node = parent->children; node; node = node->next) {
            if (is(node, "div")) {
                overridden(node, keys);
            }
            else if (auto key = keyOf(node); !key.empty()) {
                keys.insert(std::move(key));
            }
        }
    }

    void define(const xmlNode* parent, const std::set<std::string>& except) {
        for (const auto* node = parent->children; node; node = node->next) {
            if (is(node, "div")) {
                define(node, except);
            }
            else if (is(node, "include")) {
                auto hidden = except;
                overridden(node, hidden);
                const auto* root = loadFrom(node);

                // A schema that includes itself is an error, not a loop.
                if (root && (std::ranges::find(including_, root) == including_.end())) {
                    including_.push_back(root);
                    define(root, hidden);
                    including_.pop_back();
                }

                define(node, except);
            }
            else if (const auto key = keyOf(node); !key.empty() && !except.contains(key)) {
                definitions_[key].push_back(node);
            }
        }
    }

    void follow(const xmlNode* parent, bool optional, Contents& contents) {
        for (const auto* node = parent->children; node; node = node->next) {
            visit(node, optional, contents);
        }
    }

    void visit(const xmlNode* node, bool optional, Contents& contents) {
        if (is(node, "element")) {
            for (const auto& name : namesOf(node, true)) {
                contents.children.insert(name);

                if (seen_.emplace(name, node).second) {
                    waiting_.emplace_back(name, node);
                }
            }
        }
        else if (is(node, "attribute")) {
            const auto names = namesOf(node, false);

            for (const auto& name : names) {
                const bool standard = name.space == toStd(XML_XML_NAMESPACE);

                if (!name.space.empty() && !standard) {
                    continue;
                }

                const auto written = (standard ? "xml:" : "") + name.local;
                std::set<const xmlNode*> followed;
                addValues(node, contents.attributes[written], followed);

                if (!optional && (names.size() == 1)) {
                    contents.required.insert(written);
                }
            }
        }
        else if (is(node, "ref") || is(node, "parentRef")) {
            if (const auto found = definitions_.find(attribute(node, "name")); found != definitions_.end()) {
                for (const auto* each : found->second) {
                    if (contents.followed.insert(each).second) {
                        follow(each, optional, contents);
                    }
                }
            }
        }
        else if (is(node, "externalRef")) {
            if (const auto* root = loadFrom(node); root && contents.followed.insert(root).second) {
                visit(root, optional, contents);
            }
        }
        else if (is(node, "grammar")) {
            // Its names are not kept apart from the outer ones.
            define(node, {});

            for (const auto* each : Nodes(definitions_[startKey])) {
                if (contents.followed.insert(each).second) {
                    follow(each, optional, contents);
                }
            }
        }
        else if (is(node, "text") || is(node, "data") || is(node, "value") || is(node, "list")) {
            contents.text = true;
        }
        else if (is(node, "mixed")) {
            contents.text = true;
            follow(node, optional, contents);
        }
        else if (is(node, "optional") || is(node, "zeroOrMore") || is(node, "choice")) {
            follow(node, true, contents);
        }
        else if (is(node, "group") || is(node, "interleave") || is(node, "oneOrMore")) {
            follow(node, optional, contents);
        }
    }

    void addValues(const xmlNode* parent, std::set<std::string>& values, std::set<const xmlNode*>& followed) {
        for (const auto* node = parent->children; node; node = node->next) {
            if (is(node, "value")) {
                values.insert(trimmed(toStd(XmlString(xmlNodeGetContent(node)).get())));
            }
            else if (is(node, "choice") || is(node, "group")) {
                addValues(node, values, followed);
            }
            else if (is(node, "ref")) {
                if (const auto found = definitions_.find(attribute(node, "name")); found != definitions_.end()) {
                    for (const auto* each : found->second) {
                        if (followed.insert(each).second) {
                            addValues(each, values, followed);
                        }
                    }
                }
            }
        }
    }

    static std::string space(const xmlNode* node) {
        for (; node && (node->type == XML_ELEMENT_NODE); node = node->parent) {
            if (xmlHasNsProp(node, reinterpret_cast<const xmlChar*>("ns"), nullptr)) {
                return attribute(node, "ns");
            }
        }

        return {};
    }

    static Name nameFrom(const xmlNode* node, const std::string& text, bool inherits) {
        const auto colon = text.find(':');

        if (colon == text.npos) {
            return {text, inherits ? space(node) : attribute(node, "ns")};
        }

        const auto* found = xmlSearchNs(node->doc, const_cast<xmlNode*>(node), toXml(text.substr(0, colon)));
        return {text.substr(colon + 1), found ? toStd(found->href) : std::string()};
    }

    static void addNames(const xmlNode* node, std::vector<Name>& names) {
        if (is(node, "name")) {
            names.push_back(nameFrom(node, trimmed(toStd(XmlString(xmlNodeGetContent(node)).get())), true));
        }
        else if (is(node, "choice")) {
            for (const auto* child = node->children; child; child = child->next) {
                addNames(child, names);
            }
        }
    }

    // None for a wildcard, which suggests nothing in particular.
    static std::vector<Name> namesOf(const xmlNode* node, bool inherits) {
        if (const auto name = attribute(node, "name"); !name.empty()) {
            return {nameFrom(node, name, inherits)};
        }

        std::vector<Name> names;

        for (const auto* child = node->children; child; child = child->next) {
            if (child->type == XML_ELEMENT_NODE) {
                // The name class is the first child.
                addNames(child, names);
                break;
            }
        }

        return names;
    }

    Collector collector_;
    Loader loader_;
    std::map<std::string, DocPtr> documents_;
    std::map<std::string, Nodes> definitions_;
    Nodes including_;
    std::set<std::pair<Name, const xmlNode*>> seen_;
    std::vector<std::pair<Name, const xmlNode*>> waiting_;
    Vocabulary vocabulary_;
};
}

Vocabulary vocabularyOfRelaxNg(const base::Path& schema, const Access& access) {
    return Reader(access).read(schema);
}
} // namespace qxe::xml
