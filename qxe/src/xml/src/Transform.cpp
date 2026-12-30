#include <qxe/xml/Transform.hpp>
#include "LibXml.hpp"
#include "Uri.hpp"
#include <libexslt/exslt.h>
#include <libxslt/documents.h>
#include <libxslt/security.h>
#include <libxslt/transform.h>
#include <libxslt/variables.h>
#include <libxslt/xsltutils.h>
#include <cstdarg>
#include <cstdio>
#include <mutex>
#include <sstream>
#include <vector>

namespace qxe::xml {
namespace {
using StylesheetPtr = std::unique_ptr<xsltStylesheet, Freer<xsltFreeStylesheet>>;
using TransformPtr = std::unique_ptr<xsltTransformContext, Freer<xsltFreeTransformContext>>;
using SecurityPtr = std::unique_ptr<xsltSecurityPrefs, Freer<xsltFreeSecurityPrefs>>;

constexpr int parseOptions = XML_PARSE_NOENT | XML_PARSE_NOCDATA | XML_PARSE_DTDATTR;

// libxslt keeps its file loader and compile-time error handler in globals, so
// only one transform runs at a time, and it is reachable from here.
struct Job {
    Loader& documents;
    Loader& stylesheets;
    std::string messages;
};

std::mutex mutex;
Job* job = nullptr;

struct JobScope {
    explicit JobScope(Job& current) { job = &current; }
    JobScope(const JobScope&) = delete;
    JobScope& operator=(const JobScope&) = delete;
    ~JobScope() { job = nullptr; }
};

xmlDoc* loadDocument(const xmlChar* uri, xmlDict*, int, void*, xsltLoadType type) {
    if (!job) {
        return nullptr;
    }

    const auto name = toStd(uri);
    const bool stylesheet = (type == XSLT_LOAD_STYLESHEET);

    // The start type is the stylesheet or document that we parsed ourselves.
    if (!stylesheet && !job->documents.access().external) {
        job->documents.collector().add(base::Severity::Error,
                                       "The stylesheet may not read " + name + " unless external files are allowed");
        return nullptr;
    }

    auto& loader = stylesheet ? job->stylesheets : job->documents;
    const auto loaded = loader.load(name);

    if (!loaded) {
        return nullptr;
    }

    const auto parser = makeParser(loader);
    return parse(parser.get(), loader, loaded->bytes, loaded->uri, parseOptions).release();
}

void onMessage(void*, const char* pattern, ...) {
    if (!job) {
        return;
    }

    std::va_list arguments;
    va_start(arguments, pattern);
    std::va_list copy;
    va_copy(copy, arguments);
    const int length = std::vsnprintf(nullptr, 0, pattern, copy);
    va_end(copy);

    if (length > 0) {
        std::string text(std::size_t(length) + 1, '\0');
        std::vsnprintf(text.data(), text.size(), pattern, arguments);
        text.pop_back();
        job->messages += text;
    }

    va_end(arguments);
}

void initializeXslt() {
    static std::once_flag once;
    std::call_once(once, [] {
        initialize();
        xsltInit();
        exsltRegisterAll();
        xsltSetLoaderFunc(&loadDocument);
        xsltSetGenericErrorFunc(nullptr, &onMessage);
    });
}

SecurityPtr restrictions() {
    SecurityPtr security(xsltNewSecurityPrefs());

    for (const auto option : {XSLT_SECPREF_WRITE_FILE, XSLT_SECPREF_CREATE_DIRECTORY, XSLT_SECPREF_WRITE_NETWORK}) {
        xsltSetSecurityPrefs(security.get(), option, &xsltSecurityForbid);
    }

    // Reading goes through loadDocument, which refuses the network itself.
    return security;
}
}

Transformed transform(const Source& source, const base::Path& stylesheet, const Parameters& parameters,
                      const Access& access) {
    initializeXslt();
    const std::scoped_lock lock(mutex);

    Collector collector(source);
    Loader documents(access, collector);
    Loader stylesheets({true, access.catalog}, collector);
    Job current{documents, stylesheets, {}};
    const JobScope scope(current);

    std::string encoding;

    auto finish = [&](std::optional<std::string> output) {
        std::istringstream lines(current.messages);

        for (std::string line; std::getline(lines, line);) {
            if (!line.empty()) {
                collector.add(output ? base::Severity::Info : base::Severity::Error, line, fileUri(stylesheet));
            }
        }

        if (!output && !base::hasErrors(collector.diagnostics)) {
            collector.add(base::Severity::Error, "The transform failed", fileUri(stylesheet));
        }

        return Transformed{std::move(output), encoding, std::move(collector.diagnostics)};
    };

    const auto doc = parse(source, documents, parseOptions);

    if (!doc) {
        return finish({});
    }

    const auto bytes = base::readFile(stylesheet);

    if (!bytes) {
        collector.add(base::Severity::Error, bytes.error());
        return finish({});
    }

    // A stylesheet's own external entities follow the document rule.
    const auto parser = makeParser(documents);
    auto stylesheetDoc = parse(parser.get(), documents, *bytes, fileUri(stylesheet), parseOptions);

    if (!stylesheetDoc) {
        return finish({});
    }

    const StylesheetPtr compiled(xsltParseStylesheetDoc(stylesheetDoc.get()));

    if (compiled) {
        // It now belongs to the compiled stylesheet.
        static_cast<void>(stylesheetDoc.release());
    }

    if (!compiled || (compiled->errors != 0)) {
        return finish({});
    }

    encoding = toStd(compiled->encoding);
    const auto security = restrictions();
    const TransformPtr context(xsltNewTransformContext(compiled.get(), doc.get()));

    if (!context || !security) {
        throw std::bad_alloc();
    }

    xsltSetCtxtSecurityPrefs(security.get(), context.get());
    xsltSetTransformErrorFunc(context.get(), nullptr, &onMessage);

    std::vector<const char*> values;

    for (const auto& [name, value] : parameters) {
        values.push_back(name.c_str());
        values.push_back(value.c_str());
    }

    values.push_back(nullptr);

    if (xsltQuoteUserParams(context.get(), values.data()) != 0) {
        return finish({});
    }

    const DocPtr result(xsltApplyStylesheetUser(compiled.get(), doc.get(), nullptr, nullptr, nullptr, context.get()));

    if (!result || (context->state != XSLT_STATE_OK) || base::hasErrors(collector.diagnostics)) {
        return finish({});
    }

    xmlChar* text = nullptr;
    int length = 0;

    if (xsltSaveResultToString(&text, &length, result.get(), compiled.get()) != 0) {
        return finish({});
    }

    const XmlString owner(text);
    return finish(text ? std::string(reinterpret_cast<const char*>(text), std::size_t(length)) : std::string());
}
} // namespace qxe::xml
