#pragma once

// Shared by the files that use libxml2. Never included from a public header.

#include <qxe/base/Diagnostic.hpp>
#include <qxe/xml/Source.hpp>
#include <libxml/parser.h>
#include <libxml/tree.h>
#include <libxml/xmlerror.h>
#include <memory>
#include <optional>
#include <string>

namespace qxe::xml {
template <auto Free>
struct Freer {
    template <typename T>
    void operator()(T* pointer) const {
        Free(pointer);
    }
};

using DocPtr = std::unique_ptr<xmlDoc, Freer<xmlFreeDoc>>;
using DtdPtr = std::unique_ptr<xmlDtd, Freer<xmlFreeDtd>>;
using ParserPtr = std::unique_ptr<xmlParserCtxt, Freer<xmlFreeParserCtxt>>;

struct XmlFree {
    void operator()(xmlChar* text) const { xmlFree(text); }
};

using XmlString = std::unique_ptr<xmlChar, XmlFree>;

inline const xmlChar* toXml(const std::string& text) {
    return reinterpret_cast<const xmlChar*>(text.c_str());
}

inline std::string toStd(const xmlChar* text) {
    return text ? reinterpret_cast<const char*>(text) : "";
}

void initialize();

std::string displayName(const Source& source);
std::string baseUri(const Source& source);

// Gathers messages, turning file URIs back into paths.
class Collector {
public:
    explicit Collector(const Source& source) : name_(displayName(source)), uri_(baseUri(source)) {}

    void add(base::Severity severity, std::string message, const std::string& uri = {}, base::Position position = {});

    // Matches xmlStructuredErrorFunc. The data is a Collector.
    static void onError(void* data, const xmlError* error);

    base::Diagnostics diagnostics;

private:
    std::string name_;
    std::string uri_;
};

// Decides about every file that is loaded on behalf of a document.
class Loader {
public:
    Loader(Access access, Collector& collector) : access_(access), collector_(collector) {}

    struct Loaded {
        std::string uri;
        std::string bytes;
    };

    // Applies the catalog, refuses the network, and reads the file. Reports
    // refusals. A missing file is left for the caller to report.
    std::optional<Loaded> load(const std::string& uri, const std::string& publicId = {});

    // Matches xmlResourceLoader. The data is a Loader.
    static xmlParserErrors onLoad(void* data, const char* url, const char* publicId, xmlResourceType type,
                                  xmlParserInputFlags flags, xmlParserInput** out);

    [[nodiscard]] const Access& access() const { return access_; }
    [[nodiscard]] Collector& collector() const { return collector_; }

private:
    Access access_;
    Collector& collector_;
};

ParserPtr makeParser(Loader& loader);

// Adds the loading and safety options that the loader's access calls for.
DocPtr parse(xmlParserCtxt* parser, const Loader& loader, const std::string& bytes, const std::string& uri,
             int options = 0, bool utf8 = false);

// Null if the document is not well-formed. The collector then says why.
DocPtr parse(const Source& source, Loader& loader, int options = 0);

// Null if it cannot be read. The user chose this DTD, so it may load its own
// modules.
DtdPtr parseDtd(const base::Path& path, const Access& access, Collector& collector);

std::string firstError(const base::Diagnostics& diagnostics);
} // namespace qxe::xml
