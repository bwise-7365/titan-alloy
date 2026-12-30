#include <qxe/xml/Format.hpp>
#include "LibXml.hpp"
#include <libxml/xmlsave.h>

namespace qxe::xml {
namespace {
void addText(xmlNode* parent, xmlNode* before, const std::string& text) {
    auto* node = xmlNewDocText(parent->doc, toXml(text));

    if (!node) {
        throw std::bad_alloc();
    }

    if (before) {
        xmlAddPrevSibling(before, node);
    }
    else {
        xmlAddChild(parent, node);
    }
}

void indentChildren(xmlNode* element, const std::string& indent, const std::string& outer) {
    if (xmlNodeGetSpacePreserve(element) == 1) {
        return;
    }

    bool structured = false;

    for (const auto* child = element->children; child; child = child->next) {
        const bool blank = (child->type == XML_TEXT_NODE) && xmlIsBlankNode(child);

        if ((child->type == XML_ELEMENT_NODE) || (child->type == XML_COMMENT_NODE) || (child->type == XML_PI_NODE)) {
            structured = true;
        }
        else if (!blank) {
            // Text, CDATA or an entity: here, white space is content.
            return;
        }
    }

    if (!structured) {
        return;
    }

    const auto inner = outer + indent;

    for (auto* child = element->children; child;) {
        auto* next = child->next;

        if (child->type == XML_TEXT_NODE) {
            xmlUnlinkNode(child);
            xmlFreeNode(child);
        }
        else {
            addText(element, child, inner);

            if (child->type == XML_ELEMENT_NODE) {
                indentChildren(child, indent, inner);
            }
        }

        child = next;
    }

    addText(element, nullptr, outer);
}

// The byte order mark and XML declaration, exactly as written. Empty for UTF-16,
// where libxml2 writes them.
std::string opening(const std::string& bytes) {
    const std::string mark = bytes.starts_with("\xef\xbb\xbf") ? bytes.substr(0, 3) : "";

    if (!bytes.substr(mark.size(), 5).starts_with("<?xml") || (bytes.find_first_of(" \t\r\n") != mark.size() + 5)) {
        return mark;
    }

    return bytes.substr(0, bytes.find("?>") + 2) + '\n';
}

// The parser turns every line end into LF. Go back to what the file used.
std::string restoreLineEnds(std::string text, const std::string& original) {
    const auto first = original.find('\n');

    if ((first == original.npos) || (first == 0) || (original[first - 1] != '\r')) {
        return text;
    }

    std::string result;
    result.reserve(text.size() + text.size() / 16);

    for (const char ch : text) {
        if (ch == '\n') {
            result += '\r';
        }

        result += ch;
    }

    return result;
}
}

base::Result<std::string> format(const Source& source, const std::string& indent) {
    Collector collector(source);
    Loader loader({}, collector);
    const auto doc = parse(source, loader);

    if (!doc) {
        return base::Error{firstError(collector.diagnostics)};
    }

    indentChildren(xmlDocGetRootElement(doc.get()), indent, "\n");

    const std::unique_ptr<xmlBuffer, Freer<xmlBufferFree>> buffer(xmlBufferCreate());
    const auto start = opening(source.bytes);
    // Minus one means that the source has no declaration. For XHTML, libxml2
    // would add a namespace and change how empty elements are written.
    const bool declare = start.empty() && (doc->standalone != -1);
    const int options = XML_SAVE_AS_XML | XML_SAVE_NO_XHTML | (declare ? 0 : XML_SAVE_NO_DECL);
    const auto* encoding = doc->encoding ? reinterpret_cast<const char*>(doc->encoding) : "UTF-8";
    auto* save = xmlSaveToBuffer(buffer.get(), encoding, options);

    if (!save) {
        return base::Error{displayName(source) + ": cannot write the encoding " + encoding};
    }

    xmlSaveDoc(save, doc.get());

    if (xmlSaveFinish(save) != XML_ERR_OK) {
        return base::Error{displayName(source) + ": cannot write the document"};
    }

    const std::string body(reinterpret_cast<const char*>(xmlBufferContent(buffer.get())),
                           std::size_t(xmlBufferLength(buffer.get())));
    return restoreLineEnds(start + body, source.bytes);
}
} // namespace qxe::xml
