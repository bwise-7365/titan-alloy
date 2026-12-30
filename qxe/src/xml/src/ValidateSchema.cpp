// The only file that uses Xerces-C, which is here for XML Schema alone.

#include <qxe/xml/Validate.hpp>
#include "LibXml.hpp"
#include "Uri.hpp"
#include <libxml/uri.h>
#include <xercesc/framework/MemBufInputSource.hpp>
#include <xercesc/parsers/SAX2XMLReaderImpl.hpp>
#include <xercesc/sax/SAXParseException.hpp>
#include <xercesc/sax2/DefaultHandler.hpp>
#include <xercesc/util/PlatformUtils.hpp>
#include <xercesc/util/SecurityManager.hpp>
#include <xercesc/util/TransService.hpp>
#include <xercesc/util/XMLEntityResolver.hpp>
#include <xercesc/util/XMLResourceIdentifier.hpp>
#include <xercesc/util/XMLUni.hpp>
#include <deque>
#include <mutex>

namespace qxe::xml {
namespace {
namespace xc = xercesc;

std::string utf8(const XMLCh* text) {
    if (!text) {
        return {};
    }

    const xc::TranscodeToStr converted(text, "UTF-8");
    return {reinterpret_cast<const char*>(converted.str()), converted.length()};
}

class Wide {
public:
    explicit Wide(const std::string& text)
        : converted_(reinterpret_cast<const XMLByte*>(text.data()), text.size(), "UTF-8") {}
    [[nodiscard]] const XMLCh* get() const { return converted_.str(); }

private:
    xc::TranscodeFromStr converted_;
};

// Xerces reads from these bytes later, so the caller must keep them.
std::unique_ptr<xc::MemBufInputSource> input(const std::string& bytes, const std::string& uri) {
    return std::make_unique<xc::MemBufInputSource>(reinterpret_cast<const XMLByte*>(bytes.data()), bytes.size(),
                                                   Wide(uri).get());
}

class Handler final : public xc::DefaultHandler {
public:
    explicit Handler(Collector& collector) : collector_(collector) {}
    void warning(const xc::SAXParseException& e) override { add(base::Severity::Warning, e); }
    void error(const xc::SAXParseException& e) override { add(base::Severity::Error, e); }
    void fatalError(const xc::SAXParseException& e) override { add(base::Severity::Error, e); }
    void resetErrors() override {}

private:
    void add(base::Severity severity, const xc::SAXParseException& e) {
        collector_.add(severity, utf8(e.getMessage()), utf8(e.getSystemId()),
                       {long(e.getLineNumber()), long(e.getColumnNumber())});
    }

    Collector& collector_;
};

class Resolver final : public xc::XMLEntityResolver {
public:
    // Schemas may always load local parts. External entities need permission.
    Resolver(Loader& loader, bool entities) : loader_(loader), entities_(entities) {}

    xc::InputSource* resolveEntity(xc::XMLResourceIdentifier* id) override {
        const auto systemId = utf8(id->getSystemId());

        if (id->getResourceIdentifierType() == xc::XMLResourceIdentifier::ExternalEntity) {
            if (!entities_) {
                return keep({systemId, ""});
            }
        }
        else if (systemId.empty()) {
            // An import without a location: nothing to load.
            return nullptr;
        }

        const XmlString absolute(xmlBuildURI(toXml(systemId), toXml(utf8(id->getBaseURI()))));
        auto loaded = loader_.load(absolute ? toStd(absolute.get()) : systemId, utf8(id->getPublicId()));
        // Xerces reports what is missing. It has no network code to fall back on.
        return loaded ? keep(std::move(*loaded)) : nullptr;
    }

private:
    xc::InputSource* keep(Loader::Loaded loaded) {
        // A deque never moves its elements.
        kept_.push_back(std::move(loaded));
        return input(kept_.back().bytes, kept_.back().uri).release();
    }

    Loader& loader_;
    bool entities_;
    std::deque<Loader::Loaded> kept_;
};

void initializeXerces() {
    // Never terminated: the process is about to end anyway, and a background
    // validation might still be using it.
    static std::once_flag once;
    std::call_once(once, [] { xc::XMLPlatformUtils::Initialize(); });
}

base::Diagnostics validate(const Source& source, const base::Path* schema, const Access& access) {
    initialize();
    initializeXerces();
    Collector collector(source);
    Loader loader({true, access.catalog}, collector);

    try {
        Handler handler(collector);
        Resolver resolver(loader, access.external);
        xc::SecurityManager limits;
        xc::SAX2XMLReaderImpl reader;
        reader.setErrorHandler(&handler);
        reader.setXMLEntityResolver(&resolver);
        reader.setFeature(xc::XMLUni::fgSAX2CoreNameSpaces, true);
        reader.setFeature(xc::XMLUni::fgSAX2CoreValidation, true);
        reader.setFeature(xc::XMLUni::fgXercesDynamic, false);
        reader.setFeature(xc::XMLUni::fgXercesSchema, true);
        reader.setFeature(xc::XMLUni::fgXercesSchemaFullChecking, true);
        reader.setFeature(xc::XMLUni::fgXercesSkipDTDValidation, true);
        reader.setFeature(xc::XMLUni::fgXercesLoadExternalDTD, access.external);
        reader.setProperty(xc::XMLUni::fgXercesSecurityManager, &limits);

        std::string schemaBytes;

        if (schema) {
            auto bytes = base::readFile(*schema);

            if (!bytes) {
                collector.add(base::Severity::Error, bytes.error());
                return std::move(collector.diagnostics);
            }

            schemaBytes = std::move(*bytes);
            const auto grammar = input(schemaBytes, fileUri(*schema));

            if (!reader.loadGrammar(*grammar, xc::Grammar::SchemaGrammarType, true) ||
                base::hasErrors(collector.diagnostics)) {
                if (!base::hasErrors(collector.diagnostics)) {
                    collector.add(base::Severity::Error, "The XML Schema cannot be used");
                }

                return std::move(collector.diagnostics);
            }

            // Use exactly this schema, whatever the document suggests.
            reader.setFeature(xc::XMLUni::fgXercesUseCachedGrammarInParse, true);
            reader.setFeature(xc::XMLUni::fgXercesLoadSchema, false);
        }

        reader.parse(*input(source.bytes, baseUri(source)));
    }
    catch (const xc::XMLException& e) {
        collector.add(base::Severity::Error, utf8(e.getMessage()));
    }
    catch (const xc::SAXException& e) {
        collector.add(base::Severity::Error, utf8(e.getMessage()));
    }

    return std::move(collector.diagnostics);
}
}

base::Diagnostics validateSchema(const Source& source, const base::Path& schema, const Access& access) {
    return validate(source, &schema, access);
}

base::Diagnostics validateDeclaredSchema(const Source& source, const Access& access) {
    return validate(source, nullptr, {true, access.catalog});
}
} // namespace qxe::xml
