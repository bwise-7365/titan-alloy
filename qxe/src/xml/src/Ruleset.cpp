#include <qxe/xml/Ruleset.hpp>
#include "LibXml.hpp"

namespace qxe::xml {
namespace {
bool isNamed(const xmlNode* node, const char* name) {
    return (node->type == XML_ELEMENT_NODE) && (toStd(node->name) == name);
}

const xmlNode* child(const xmlNode* parent, const char* name) {
    for (const auto* node = parent->children; node; node = node->next) {
        if (isNamed(node, name)) {
            return node;
        }
    }

    return nullptr;
}

std::string content(const xmlNode* node) {
    const XmlString text(node ? xmlNodeGetContent(node) : nullptr);
    return toStd(text.get());
}

bool isTrue(const xmlNode* node, const std::string& attribute) {
    const XmlString value(xmlGetNoNsProp(node, toXml(attribute)));
    const auto text = toStd(value.get());
    return (text == "true") || (text == "1");
}
}

base::Result<Ruleset> readRuleset(const Source& source) {
    Collector collector(source);
    Loader loader({}, collector);
    const auto doc = parse(source, loader, XML_PARSE_NOENT);

    if (!doc) {
        return base::Error{firstError(collector.diagnostics)};
    }

    const auto* root = xmlDocGetRootElement(doc.get());

    if (!root || !isNamed(root, "ruleset")) {
        return base::Error{displayName(source) + " is not a rule file. Its document element should be <ruleset>."};
    }

    Ruleset result;

    for (const auto* node = root->children; node; node = node->next) {
        if (isNamed(node, "title")) {
            result.title = content(node);
        }
        else if (isNamed(node, "include")) {
            result.includes.push_back(content(node));
        }
        else if (isNamed(node, "exclude")) {
            result.excludes.push_back(content(node));
        }
        else if (isNamed(node, "rule")) {
            const auto* regex = child(node, "regex");
            const auto* find = regex ? child(regex, "find") : nullptr;
            const auto* replace = regex ? child(regex, "replace") : nullptr;

            if (find) {
                result.rules.push_back({content(child(node, "report")), content(find), content(replace),
                                        isTrue(find, "matchcase"), replace && isTrue(replace, "adjustcase"),
                                        replace && isTrue(replace, "tentative")});
            }
        }
    }

    return result;
}
} // namespace qxe::xml
