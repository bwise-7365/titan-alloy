// The only file that uses Xerces-C, which is here for XML Schema alone.

#include <qxe/xml/Encoding.hpp>
#include <qxe/xml/Validate.hpp>
#include <qxe/xml/Vocabulary.hpp>
#include "LibXml.hpp"
#include "Uri.hpp"
#include <libxml/uri.h>
#include <xercesc/framework/MemBufInputSource.hpp>
#include <xercesc/framework/XMLGrammarPoolImpl.hpp>
#include <xercesc/framework/psvi/XSAttributeDeclaration.hpp>
#include <xercesc/framework/psvi/XSAttributeUse.hpp>
#include <xercesc/framework/psvi/XSComplexTypeDefinition.hpp>
#include <xercesc/framework/psvi/XSElementDeclaration.hpp>
#include <xercesc/framework/psvi/XSModel.hpp>
#include <xercesc/framework/psvi/XSModelGroup.hpp>
#include <xercesc/framework/psvi/XSNamedMap.hpp>
#include <xercesc/framework/psvi/XSParticle.hpp>
#include <xercesc/framework/psvi/XSSimpleTypeDefinition.hpp>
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

// The grammars that it used stay in the pool, if there is one.
base::Diagnostics validate(const Source& source, const base::Path* schema, const Access& access,
                           xc::XMLGrammarPool* pool = nullptr) {
    initialize();
    initializeXerces();
    Collector collector(source);
    Loader loader({true, access.catalog}, collector);

    try {
        Handler handler(collector);
        Resolver resolver(loader, access.external);
        xc::SecurityManager limits;
        xc::SAX2XMLReaderImpl reader(xc::XMLPlatformUtils::fgMemoryManager, pool);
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
        reader.setFeature(xc::XMLUni::fgXercesCacheGrammarFromParse, pool != nullptr);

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

        const auto foreign = source.utf8 ? std::nullopt : decodeForeign(source.bytes);
        const auto document = input(foreign ? *foreign : source.bytes, baseUri(source));

        if (source.utf8 || foreign) {
            document->setEncoding(xc::XMLUni::fgUTF8EncodingString);
        }

        reader.parse(*document);
    }
    catch (const xc::XMLException& e) {
        collector.add(base::Severity::Error, utf8(e.getMessage()));
    }
    catch (const xc::SAXException& e) {
        collector.add(base::Severity::Error, utf8(e.getMessage()));
    }

    return std::move(collector.diagnostics);
}

// Lists the elements of compiled schemas.
class SchemaReader {
public:
    Vocabulary read(xc::XSModel& model) {
        const auto* globals = model.getComponents(xc::XSConstants::ELEMENT_DECLARATION);
        std::vector<xc::XSElementDeclaration*> elements;

        for (XMLSize_t i = 0; globals && (i < globals->getLength()); ++i) {
            // The map can give only constant objects or, without const, these.
            elements.push_back(static_cast<xc::XSElementDeclaration*>(
                const_cast<xc::XSNamedMap<xc::XSObject>*>(globals)->item(i)));
        }

        for (auto* element : elements) {
            if (const auto* head = element->getSubstitutionGroupAffiliation()) {
                substitutes_[head].push_back(element);
            }
        }

        for (auto* element : elements) {
            offer(element, vocabulary_.roots);
        }

        while (!waiting_.empty()) {
            auto* element = waiting_.back();
            waiting_.pop_back();
            describe(*element);
        }

        return std::move(vocabulary_);
    }

private:
    static Name nameOf(const xc::XSElementDeclaration& element) {
        return {utf8(element.getName()), utf8(element.getNamespace())};
    }

    // Adds the element itself and all that can stand in for it.
    void offer(xc::XSElementDeclaration* element, std::set<Name>& names) {
        std::vector<xc::XSElementDeclaration*> next{element};
        std::set<const xc::XSElementDeclaration*> done;

        while (!next.empty()) {
            auto* each = next.back();
            next.pop_back();

            if (!done.insert(each).second) {
                continue;
            }

            if (!each->getAbstract()) {
                names.insert(nameOf(*each));

                if (seen_.insert(each).second) {
                    waiting_.push_back(each);
                }
            }

            if (const auto found = substitutes_.find(each); found != substitutes_.end()) {
                next.insert(next.end(), found->second.begin(), found->second.end());
            }
        }
    }

    static void addValues(xc::XSSimpleTypeDefinition* type, std::set<std::string>& values) {
        if (!type || (type->getVariety() != xc::XSSimpleTypeDefinition::VARIETY_ATOMIC)) {
            return;
        }

        if (const auto* listed = type->getLexicalEnumeration()) {
            for (XMLSize_t i = 0; i < listed->size(); ++i) {
                values.insert(utf8(listed->elementAt(i)));
            }
        }
        else if (const auto* primitive = type->getPrimitiveType();
                 primitive && (utf8(const_cast<xc::XSSimpleTypeDefinition*>(primitive)->getName()) == "boolean")) {
            values.insert({"false", "true"});
        }
    }

    void describe(const xc::XSElementDeclaration& element) {
        const auto name = nameOf(element);
        const bool first = !vocabulary_.elements.contains(name);
        auto& rule = vocabulary_.elements[name];
        auto* type = element.getTypeDefinition();

        if (!type || (type->getTypeCategory() != xc::XSTypeDefinition::COMPLEX_TYPE)) {
            rule.empty = false;
            rule.requiredAttributes.clear();
            return;
        }

        auto& complex = static_cast<xc::XSComplexTypeDefinition&>(*type);
        rule.empty = (complex.getContentType() == xc::XSComplexTypeDefinition::CONTENTTYPE_EMPTY) &&
                     (first || rule.empty);
        std::set<Name> children;
        add(complex.getParticle(), children);
        rule.children.merge(children);

        std::set<std::string> required;
        const auto* uses = complex.getAttributeUses();

        for (XMLSize_t i = 0; uses && (i < uses->size()); ++i) {
            const auto* use = uses->elementAt(i);
            const auto space = utf8(use->getAttrDeclaration()->getNamespace());

            if (!space.empty() && (space != "http://www.w3.org/XML/1998/namespace")) {
                continue;
            }

            const auto attribute = (space.empty() ? "" : "xml:") + utf8(use->getAttrDeclaration()->getName());
            addValues(use->getAttrDeclaration()->getTypeDefinition(), rule.attributes[attribute]);

            if (use->getRequired()) {
                required.insert(attribute);
            }
        }

        if (first) {
            rule.requiredAttributes = std::move(required);
        }
        else {
            // Only what every declaration requires is sure to be right.
            std::erase_if(rule.requiredAttributes, [&](const auto& each) { return !required.contains(each); });
        }
    }

    void add(xc::XSParticle* particle, std::set<Name>& names) {
        if (!particle) {
            return;
        }

        if (particle->getTermType() == xc::XSParticle::TERM_ELEMENT) {
            offer(particle->getElementTerm(), names);
        }
        else if (particle->getTermType() == xc::XSParticle::TERM_MODELGROUP) {
            auto* parts = particle->getModelGroupTerm()->getParticles();

            for (XMLSize_t i = 0; parts && (i < parts->size()); ++i) {
                add(parts->elementAt(i), names);
            }
        }
    }

    std::map<const xc::XSElementDeclaration*, std::vector<xc::XSElementDeclaration*>> substitutes_;
    std::set<const xc::XSElementDeclaration*> seen_;
    std::vector<xc::XSElementDeclaration*> waiting_;
    Vocabulary vocabulary_;
};

Vocabulary vocabulary(const Source& source, const base::Path* schema, const Access& access) {
    initializeXerces();

    try {
        xc::XMLGrammarPoolImpl pool(xc::XMLPlatformUtils::fgMemoryManager);
        validate(source, schema, access, &pool);
        bool changed = false;
        auto* model = pool.getXSModel(changed);
        return model ? SchemaReader().read(*model) : Vocabulary();
    }
    catch (const xc::XMLException&) {
        return {};
    }
}
}

Vocabulary vocabularyOfSchema(const base::Path& schema, const Access& access) {
    return vocabulary({"<x/>", {}, true}, &schema, access);
}

Vocabulary vocabularyOfDeclaredSchema(const Source& source, const Access& access) {
    return vocabulary(source, nullptr, {true, access.catalog});
}

base::Diagnostics validateSchema(const Source& source, const base::Path& schema, const Access& access) {
    return validate(source, &schema, access);
}

base::Diagnostics validateDeclaredSchema(const Source& source, const Access& access) {
    return validate(source, nullptr, {true, access.catalog});
}
} // namespace qxe::xml
