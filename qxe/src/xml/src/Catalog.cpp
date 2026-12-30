// libxml2 has catalog support, but it is deprecated, keeps global state, and on
// Windows cannot open a catalog whose path is outside the ANSI code page.
// This follows OASIS XML Catalogs 1.1, sections 7.1.2 and 7.2.2.

#include <qxe/xml/Catalog.hpp>
#include "LibXml.hpp"
#include "Uri.hpp"
#include <libxml/uri.h>
#include <algorithm>
#include <map>
#include <vector>

namespace qxe::xml {
namespace {
struct File;

struct Entry {
    std::string kind;
    // The identifier, prefix or suffix to look for.
    std::string key;
    // What it maps to, or the catalog to ask.
    std::string uri;
    bool preferPublic = true;
    std::shared_ptr<const File> catalog;
};

struct File {
    std::vector<Entry> entries;
};

struct Answer {
    std::string uri;
    // A delegate was responsible, so nobody else may be asked.
    bool final = false;
};

// Null while a file is being loaded, or if it cannot be.
using Files = std::map<std::string, std::shared_ptr<const File>>;

std::string attribute(const xmlNode* node, const char* name) {
    return toStd(XmlString(xmlGetNoNsProp(node, reinterpret_cast<const xmlChar*>(name))).get());
}

std::string collapse(const std::string& text) {
    std::string result;

    for (const char ch : text) {
        if (std::string_view(" \t\r\n").find(ch) == std::string_view::npos) {
            result += ch;
        }
        else if (!result.empty() && (result.back() != ' ')) {
            result += ' ';
        }
    }

    if (result.ends_with(' ')) {
        result.pop_back();
    }

    return result;
}

std::string absolute(const xmlNode* node, const std::string& reference) {
    const XmlString base(xmlNodeGetBase(node->doc, node));
    const XmlString full(xmlBuildURI(toXml(reference), base.get()));
    return full ? toStd(full.get()) : reference;
}

base::Result<std::shared_ptr<const File>> loadFile(const base::Path& path, Files& files);

// Catalogs that cannot be used are skipped, as the specification asks.
std::shared_ptr<const File> loadLinked(const std::string& uri, Files& files) {
    if (const auto known = files.find(uri); known != files.end()) {
        return known->second;
    }

    const auto path = pathFromUri(uri);

    if (!path) {
        return {};
    }

    const auto loaded = loadFile(*path, files);
    return loaded ? *loaded : nullptr;
}

void readEntries(const xmlNode* parent, bool preferPublic, File& file, Files& files) {
    struct Kind {
        const char* key;
        const char* target;
        bool linked = false;
    };
    static const std::map<std::string, Kind> kinds{
        {"system", {"systemId", "uri"}},
        {"systemSuffix", {"systemIdSuffix", "uri"}},
        {"rewriteSystem", {"systemIdStartString", "rewritePrefix"}},
        {"delegateSystem", {"systemIdStartString", "catalog", true}},
        {"public", {"publicId", "uri"}},
        {"delegatePublic", {"publicIdStartString", "catalog", true}},
        {"uri", {"name", "uri"}},
        {"uriSuffix", {"uriSuffix", "uri"}},
        {"rewriteURI", {"uriStartString", "rewritePrefix"}},
        {"delegateURI", {"uriStartString", "catalog", true}},
        {"nextCatalog", {"", "catalog", true}},
    };

    if (const auto prefer = attribute(parent, "prefer"); !prefer.empty()) {
        preferPublic = (prefer == "public");
    }

    for (const auto* node = parent->children; node; node = node->next) {
        if (node->type != XML_ELEMENT_NODE) {
            continue;
        }

        const auto name = toStd(node->name);

        if (name == "group") {
            readEntries(node, preferPublic, file, files);
            continue;
        }

        const auto kind = kinds.find(name);

        if (kind == kinds.end()) {
            continue;
        }

        const bool next = (name == "nextCatalog");
        Entry entry{name, next ? "" : attribute(node, kind->second.key), attribute(node, kind->second.target),
                    preferPublic, {}};

        // An empty key would match everything.
        if (entry.uri.empty() || (entry.key.empty() && !next)) {
            continue;
        }

        if (name.ends_with("ublic")) {
            entry.key = collapse(entry.key);
        }

        entry.uri = absolute(node, entry.uri);

        if (kind->second.linked) {
            entry.catalog = loadLinked(entry.uri, files);
        }

        file.entries.push_back(std::move(entry));
    }
}

base::Result<std::shared_ptr<const File>> loadFile(const base::Path& path, Files& files) {
    auto bytes = base::readFile(path);

    if (!bytes) {
        return base::Error{bytes.error()};
    }

    const Source source{std::move(*bytes), path};
    // Catalogs that point back here find this empty place, which ends the loop.
    files[baseUri(source)] = nullptr;
    Collector collector(source);
    Loader loader({}, collector);
    const auto doc = parse(source, loader);

    if (!doc) {
        return base::Error{firstError(collector.diagnostics)};
    }

    const auto* root = xmlDocGetRootElement(doc.get());

    if (!root || (toStd(root->name) != "catalog") || !root->ns ||
        (toStd(root->ns->href) != "urn:oasis:names:tc:entity:xmlns:xml:catalog")) {
        return base::Error{base::toUtf8(path) + " is not an XML catalog"};
    }

    auto file = std::make_shared<File>();
    readEntries(root, true, *file, files);
    files[baseUri(source)] = file;
    return std::shared_ptr<const File>(file);
}

const Entry* longest(const File& file, std::string_view kind, auto matches) {
    const Entry* best = nullptr;

    for (const auto& entry : file.entries) {
        if ((entry.kind == kind) && matches(entry) && (!best || (entry.key.size() > best->key.size()))) {
            best = &entry;
        }
    }

    return best;
}

Answer find(const File& file, const std::string& publicId, const std::string& systemId, const std::string& uri);

// Asks every matching delegate, the most specific first.
std::optional<Answer> delegate(const File& file, std::string_view kind, const std::string& id, auto ask) {
    std::vector<const Entry*> matching;

    for (const auto& entry : file.entries) {
        if ((entry.kind == kind) && id.starts_with(entry.key)) {
            matching.push_back(&entry);
        }
    }

    if (matching.empty()) {
        return {};
    }

    std::ranges::stable_sort(matching, std::ranges::greater(), [](const auto* entry) { return entry->key.size(); });

    for (const auto* entry : matching) {
        if (entry->catalog) {
            if (auto answer = ask(*entry->catalog); !answer.uri.empty()) {
                return Answer{answer.uri, true};
            }
        }
    }

    return Answer{{}, true};
}

struct Names {
    std::string_view exact, rewrite, suffix, delegate;
};

std::optional<Answer> findId(const File& file, const Names& names, const std::string& id, auto ask) {
    if (id.empty()) {
        return {};
    }

    if (const auto* entry = longest(file, names.exact, [&](const auto& each) { return each.key == id; })) {
        return Answer{entry->uri};
    }

    if (const auto* entry = longest(file, names.rewrite, [&](const auto& each) { return id.starts_with(each.key); })) {
        return Answer{entry->uri + id.substr(entry->key.size())};
    }

    if (const auto* entry = longest(file, names.suffix, [&](const auto& each) { return id.ends_with(each.key); })) {
        return Answer{entry->uri};
    }

    return delegate(file, names.delegate, id, ask);
}

Answer find(const File& file, const std::string& publicId, const std::string& systemId, const std::string& uri) {
    if (auto answer = findId(file, {"system", "rewriteSystem", "systemSuffix", "delegateSystem"}, systemId,
                             [&](const File& other) { return find(other, {}, systemId, {}); })) {
        return *answer;
    }

    if (!publicId.empty()) {
        auto usable = [&](const Entry& entry) { return systemId.empty() || entry.preferPublic; };

        if (const auto* entry =
                longest(file, "public", [&](const auto& each) { return usable(each) && (each.key == publicId); })) {
            return {entry->uri};
        }

        File allowed;
        std::ranges::copy_if(file.entries, std::back_inserter(allowed.entries), usable);

        if (auto answer = delegate(allowed, "delegatePublic", publicId,
                                   [&](const File& other) { return find(other, publicId, {}, {}); })) {
            return *answer;
        }
    }

    if (auto answer = findId(file, {"uri", "rewriteURI", "uriSuffix", "delegateURI"}, uri,
                             [&](const File& other) { return find(other, {}, {}, uri); })) {
        return *answer;
    }

    for (const auto& entry : file.entries) {
        if ((entry.kind == "nextCatalog") && entry.catalog) {
            if (auto answer = find(*entry.catalog, publicId, systemId, uri); answer.final || !answer.uri.empty()) {
                return answer;
            }
        }
    }

    return {};
}
}

struct Catalog::Data {
    std::shared_ptr<const File> file;
};

Catalog::Catalog(std::unique_ptr<Data> data) : data_(std::move(data)) {}
Catalog::Catalog(Catalog&&) noexcept = default;
Catalog& Catalog::operator=(Catalog&&) noexcept = default;
Catalog::~Catalog() = default;

base::Result<Catalog> Catalog::load(const base::Path& path) {
    Files files;
    auto file = loadFile(path, files);

    if (!file) {
        return base::Error{file.error()};
    }

    return Catalog(std::make_unique<Data>(Data{std::move(*file)}));
}

std::string Catalog::resolve(const std::string& publicId, const std::string& systemId) const {
    auto answer = find(*data_->file, collapse(publicId), systemId, {});

    // Schemas and stylesheets are named by URI, not by system identifier.
    if (answer.uri.empty() && !answer.final) {
        answer = find(*data_->file, {}, {}, systemId);
    }

    return answer.uri;
}
} // namespace qxe::xml
