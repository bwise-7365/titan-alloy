#include <qxe/xml/XPath.hpp>
#include "LibXml.hpp"
#include "Markup.hpp"
#include <libxml/xpath.h>
#include <libxml/xpathInternals.h>
#include <algorithm>

namespace qxe::xml {
namespace {
std::string markup(xmlNode* node) {
    const std::unique_ptr<xmlBuffer, Freer<xmlBufferFree>> buffer(xmlBufferCreate());
    xmlNodeDump(buffer.get(), node->doc, node, 0, 0);
    return toStd(xmlBufferContent(buffer.get()));
}

Match describe(xmlNode* node) {
    // In a node set, a namespace is a different structure from a node.
    if (node->type == XML_NAMESPACE_DECL) {
        return {toStd(reinterpret_cast<const xmlNs*>(node)->href), {}, {}};
    }

    Match match;

    if ((node->type == XML_ELEMENT_NODE) || (node->type == XML_DOCUMENT_NODE)) {
        match.text = markup(node->type == XML_DOCUMENT_NODE ? xmlDocGetRootElement(node->doc) : node);
    }
    else {
        match.text = toStd(XmlString(xmlNodeGetContent(node)).get());
    }

    match.path = toStd(XmlString(xmlGetNodePath(node)).get());
    // Attributes have no line of their own.
    const auto line = xmlGetLineNo(node->type == XML_ATTRIBUTE_NODE ? node->parent : node);
    match.position.line = (line > 0) ? line : 0;
    return match;
}
}

Namespaces rootNamespaces(std::string_view text) {
    Namespaces namespaces;
    Splitter splitter(text);

    for (Token token{}; splitter.next(token);) {
        if ((token.kind == TokenKind::Start) || (token.kind == TokenKind::Empty)) {
            declare(namespaces, token.text);
            break;
        }
    }

    return namespaces;
}

base::Result<XPathResult> evaluateXPath(const Source& source, const std::string& expression,
                                        const Namespaces& namespaces, const Access& access,
                                        const XPathLimits& limits) {
    Collector collector(source);
    Loader loader(access, collector);
    const auto doc = parse(source, loader, XML_PARSE_NOENT | XML_PARSE_NOCDATA);

    if (!doc) {
        return base::Error{firstError(collector.diagnostics)};
    }

    const std::unique_ptr<xmlXPathContext, Freer<xmlXPathFreeContext>> context(xmlXPathNewContext(doc.get()));

    if (!context) {
        throw std::bad_alloc();
    }

    // The message is about the expression, not about a place in the document.
    std::string problem;
    xmlXPathSetErrorHandler(
        context.get(),
        [](void* data, const xmlError* error) {
            auto& text = *static_cast<std::string*>(data);
            if (text.empty() && error->message) {
                text = error->message;
                text.erase(text.find_last_not_of(" \n") + 1);
            }
        },
        &problem);

    for (const auto* ns = xmlDocGetRootElement(doc.get())->nsDef; ns; ns = ns->next) {
        if (ns->prefix) {
            xmlXPathRegisterNs(context.get(), ns->prefix, ns->href);
        }
    }

    for (const auto& [prefix, uri] : namespaces) {
        xmlXPathRegisterNs(context.get(), toXml(prefix), toXml(uri));
    }

    const std::unique_ptr<xmlXPathObject, Freer<xmlXPathFreeObject>> object(
        xmlXPathEvalExpression(toXml(expression), context.get()));

    if (!object) {
        return base::Error{"XPath: " + (problem.empty() ? "the expression cannot be evaluated" : problem)};
    }

    XPathResult result;

    if (object->type == XPATH_NODESET) {
        result.nodes = true;

        result.total = object->nodesetval ? std::size_t(object->nodesetval->nodeNr) : 0;

        for (std::size_t i = 0; i < std::min(result.total, limits.matches); ++i) {
            result.matches.push_back(describe(object->nodesetval->nodeTab[i]));
        }
    }
    else {
        result.matches.push_back({toStd(XmlString(xmlXPathCastToString(object.get())).get()), {}, {}});
        result.total = 1;
    }

    for (auto& [text, path, position] : result.matches) {
        if (text.size() > limits.text) {
            auto end = limits.text;

            while ((end > 0) && ((text[end] & 0xC0) == 0x80)) {
                --end;
            }

            text.resize(end);
            text += "...";
        }
    }

    return result;
}
} // namespace qxe::xml
