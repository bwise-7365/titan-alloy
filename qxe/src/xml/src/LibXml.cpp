#include "LibXml.hpp"
#include "Uri.hpp"
#include <qxe/xml/Catalog.hpp>
#include <limits>
#include <mutex>

namespace qxe::xml {
void initialize() {
    static std::once_flag once;
    std::call_once(once, xmlInitParser);
}

std::string displayName(const Source& source) {
    return source.path.empty() ? "<input>" : base::toUtf8(source.path);
}

std::string baseUri(const Source& source) {
    // Text without a file resolves its references from the current directory.
    return fileUri(source.path.empty() ? base::Path("input.xml") : source.path);
}

void Collector::add(base::Severity severity, std::string message, const std::string& uri, base::Position position) {
    while (!message.empty() && ((message.back() == '\n') || (message.back() == ' '))) {
        message.pop_back();
    }

    auto file = name_;

    if (!uri.empty() && (uri != uri_)) {
        const auto path = pathFromUri(uri);
        file = path ? base::toUtf8(*path) : uri;
    }

    diagnostics.push_back({severity, std::move(message), std::move(file), position});
}

void Collector::onError(void* data, const xmlError* error) {
    if (!error || !error->message) {
        return;
    }

    base::Position position{error->line, 0};

    // Only the parser itself stores a column there.
    if ((error->domain == XML_FROM_PARSER) || (error->domain == XML_FROM_NAMESPACE)) {
        position.column = error->int2;
    }

    static_cast<Collector*>(data)->add(
        error->level == XML_ERR_WARNING ? base::Severity::Warning : base::Severity::Error, error->message,
        error->file ? error->file : "", position);
}

std::optional<Loader::Loaded> Loader::load(const std::string& uri, const std::string& publicId) {
    auto target = uri;

    if (access_.catalog) {
        if (auto mapped = access_.catalog->resolve(publicId, uri); !mapped.empty()) {
            target = std::move(mapped);
        }
    }

    const auto path = pathFromUri(target);

    if (!path) {
        collector_.add(base::Severity::Error,
                       "Will not fetch " + target + " from the network. A catalog can map it to a local file.");
        return {};
    }

    auto bytes = base::readFile(*path);

    if (!bytes) {
        return {};
    }

    return Loaded{fileUri(*path), std::move(*bytes)};
}

xmlParserErrors Loader::onLoad(void* data, const char* url, const char* publicId, xmlResourceType, xmlParserInputFlags,
                               xmlParserInput** out) {
    auto& self = *static_cast<Loader*>(data);
    *out = nullptr;

    if (!self.access_.external) {
        return XML_IO_EACCES;
    }

    const auto loaded = self.load(url ? url : "", publicId ? publicId : "");

    if (!loaded) {
        return XML_IO_ENOENT;
    }

    // No "static" flag, so libxml2 copies the bytes.
    *out = xmlNewInputFromMemory(loaded->uri.c_str(), loaded->bytes.data(), loaded->bytes.size(),
                                 static_cast<xmlParserInputFlags>(0));
    return *out ? XML_ERR_OK : XML_ERR_NO_MEMORY;
}

ParserPtr makeParser(Loader& loader) {
    initialize();
    ParserPtr parser(xmlNewParserCtxt());

    if (!parser) {
        throw std::bad_alloc();
    }

    xmlCtxtSetErrorHandler(parser.get(), &Collector::onError, &loader.collector());
    xmlCtxtSetResourceLoader(parser.get(), &Loader::onLoad, &loader);
    return parser;
}

DocPtr parse(xmlParserCtxt* parser, const Loader& loader, const std::string& bytes, const std::string& uri,
             int options) {
    options |= XML_PARSE_NONET | XML_PARSE_NO_SYS_CATALOG | XML_PARSE_BIG_LINES;
    options |= loader.access().external ? XML_PARSE_DTDLOAD : XML_PARSE_NO_XXE;

    if (bytes.size() > std::size_t(std::numeric_limits<int>::max())) {
        loader.collector().add(base::Severity::Error, "The document is larger than 2 GB");
        return {};
    }

    return DocPtr(xmlCtxtReadMemory(parser, bytes.data(), int(bytes.size()), uri.c_str(), nullptr, options));
}

DocPtr parse(const Source& source, Loader& loader, int options) {
    const auto parser = makeParser(loader);
    auto doc = parse(parser.get(), loader, source.bytes, baseUri(source), options);

    if (!doc && !base::hasErrors(loader.collector().diagnostics)) {
        loader.collector().add(base::Severity::Error, "The document cannot be parsed");
    }

    return doc;
}

std::string firstError(const base::Diagnostics& diagnostics) {
    for (const auto& each : diagnostics) {
        if (each.severity == base::Severity::Error) {
            return toText(each);
        }
    }

    return {};
}
} // namespace qxe::xml
