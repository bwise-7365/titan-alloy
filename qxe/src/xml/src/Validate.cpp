#include <qxe/xml/Validate.hpp>
#include "LibXml.hpp"
#include "Uri.hpp"
#include <libxml/relaxng.h>
#include <libxml/valid.h>
#include <algorithm>
#include <iterator>

namespace qxe::xml {
namespace {
using RelaxParserPtr = std::unique_ptr<xmlRelaxNGParserCtxt, Freer<xmlRelaxNGFreeParserCtxt>>;
using RelaxPtr = std::unique_ptr<xmlRelaxNG, Freer<xmlRelaxNGFree>>;
using RelaxValidPtr = std::unique_ptr<xmlRelaxNGValidCtxt, Freer<xmlRelaxNGFreeValidCtxt>>;

void ensureError(Collector& collector, bool passed, const char* message) {
    if (!passed && !base::hasErrors(collector.diagnostics)) {
        collector.add(base::Severity::Error, message);
    }
}
}

base::Diagnostics checkWellFormed(const Source& source, const Access& access) {
    Collector collector(source);
    Loader loader(access, collector);
    // Expanding entities also finds errors inside them.
    parse(source, loader, XML_PARSE_NOENT);
    return std::move(collector.diagnostics);
}

base::Diagnostics validateDtd(const Source& source, const base::Path& dtd, const Access& access) {
    Collector collector(source);
    Loader documentLoader(access, collector);
    const auto doc = parse(source, documentLoader);

    if (!doc) {
        return std::move(collector.diagnostics);
    }

    const auto bytes = base::readFile(dtd);

    if (!bytes) {
        collector.add(base::Severity::Error, bytes.error());
        return std::move(collector.diagnostics);
    }

    // The user chose this DTD, so it may load its own modules.
    Loader dtdLoader({true, access.catalog}, collector);
    const auto parser = makeParser(dtdLoader);
    xmlCtxtSetOptions(parser.get(), XML_PARSE_NONET | XML_PARSE_NO_SYS_CATALOG | XML_PARSE_DTDLOAD);
    const auto uri = fileUri(dtd);
    auto* input =
        xmlNewInputFromMemory(uri.c_str(), bytes->data(), bytes->size(), static_cast<xmlParserInputFlags>(0));
    const DtdPtr parsed(xmlCtxtParseDtd(parser.get(), input, nullptr, toXml(uri)));

    if (!parsed) {
        ensureError(collector, false, "The DTD cannot be parsed");
        return std::move(collector.diagnostics);
    }

    ensureError(collector, xmlCtxtValidateDtd(parser.get(), doc.get(), parsed.get()) == 1,
                "The document does not match the DTD");
    return std::move(collector.diagnostics);
}

base::Diagnostics validateDeclaredDtd(const Source& source, const Access& access) {
    Collector collector(source);
    Loader loader({true, access.catalog}, collector);
    parse(source, loader, XML_PARSE_DTDVALID | XML_PARSE_DTDATTR | XML_PARSE_NOENT);
    return std::move(collector.diagnostics);
}

base::Diagnostics validateRelaxNg(const Source& source, const base::Path& schema, const Access& access) {
    Collector collector(source);
    Loader documentLoader(access, collector);
    const auto doc = parse(source, documentLoader, XML_PARSE_NOENT);

    if (!doc) {
        return std::move(collector.diagnostics);
    }

    if (const auto readable = base::readFile(schema); !readable) {
        collector.add(base::Severity::Error, readable.error());
        return std::move(collector.diagnostics);
    }

    // libxml2 leaves the file out of some schema errors, so name it here.
    Collector schemaCollector(Source{{}, schema});
    Loader schemaLoader({true, access.catalog}, schemaCollector);
    const RelaxParserPtr parser(xmlRelaxNGNewParserCtxt(fileUri(schema).c_str()));
    xmlRelaxNGSetParserStructuredErrors(parser.get(), &Collector::onError, &schemaCollector);
    xmlRelaxNGSetResourceLoader(parser.get(), &Loader::onLoad, &schemaLoader);
    const RelaxPtr grammar(xmlRelaxNGParse(parser.get()));

    std::ranges::move(schemaCollector.diagnostics, std::back_inserter(collector.diagnostics));

    if (!grammar) {
        ensureError(collector, false, "The RELAX NG schema cannot be used");
        return std::move(collector.diagnostics);
    }

    const RelaxValidPtr validator(xmlRelaxNGNewValidCtxt(grammar.get()));
    xmlRelaxNGSetValidStructuredErrors(validator.get(), &Collector::onError, &collector);
    ensureError(collector, xmlRelaxNGValidateDoc(validator.get(), doc.get()) == 0,
                "The document does not match the RELAX NG schema");
    return std::move(collector.diagnostics);
}

Declared declaredGrammars(const Source& source) {
    Collector collector(source);
    Loader loader({}, collector);
    const auto doc = parse(source, loader);
    Declared declared;

    if (!doc) {
        return declared;
    }

    if (const auto* subset = xmlGetIntSubset(doc.get())) {
        // An internal subset that only defines entities is not a grammar.
        declared.dtd = subset->SystemID || subset->ExternalID || subset->elements;
    }

    if (const auto* root = xmlDocGetRootElement(doc.get())) {
        const auto* instance = reinterpret_cast<const xmlChar*>("http://www.w3.org/2001/XMLSchema-instance");
        declared.schema = xmlHasNsProp(root, reinterpret_cast<const xmlChar*>("schemaLocation"), instance) ||
                          xmlHasNsProp(root, reinterpret_cast<const xmlChar*>("noNamespaceSchemaLocation"), instance);
    }

    return declared;
}
} // namespace qxe::xml
