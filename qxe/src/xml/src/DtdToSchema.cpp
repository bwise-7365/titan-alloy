#include <qxe/xml/DtdToSchema.hpp>
#include "LibXml.hpp"
#include <libxml/entities.h>
#include <libxml/valid.h>
#include <algorithm>
#include <format>
#include <set>

// The replacement for the hidden parts of a content model leaves out prefixes.
#if defined(__GNUC__)
#pragma GCC diagnostic ignored "-Wdeprecated-declarations"
#endif

namespace qxe::xml {
namespace {
const std::string xmlSpace = "http://www.w3.org/XML/1998/namespace";

struct Attribute {
    std::string name;
    xmlAttributeType type = XML_ATTRIBUTE_CDATA;
    xmlAttributeDefault rule = XML_ATTRIBUTE_NONE;
    std::string value;
    std::vector<std::string> choices;
};

struct Element {
    std::string name;
    xmlElementTypeVal type = XML_ELEMENT_TYPE_ANY;
    const xmlElementContent* content = nullptr;
    std::vector<Attribute> attributes;
    std::set<std::string> children;
    // The comments before it in the DTD.
    std::vector<std::string> comments;
    std::string space;
};

std::string joined(const xmlChar* prefix, const xmlChar* name) {
    return prefix ? toStd(prefix) + ':' + toStd(name) : toStd(name);
}

std::string prefixOf(const std::string& name) {
    const auto colon = name.find(':');
    return (colon == name.npos) ? std::string() : name.substr(0, colon);
}

std::string localOf(const std::string& name) {
    return name.substr(name.find(':') + 1);
}

std::string quote(std::string_view value) {
    std::string result = "\"";

    for (const char ch : value) {
        switch (ch) {
        case '&':
            result += "&amp;";
            break;
        case '<':
            result += "&lt;";
            break;
        case '"':
            result += "&quot;";
            break;
        case '\t':
        case '\n':
        case '\r':
            // Otherwise the parser would make spaces of them.
            result += std::format("&#{};", int(ch));
            break;
        default:
            result += ch;
        }
    }

    return result + '"';
}

// A file name as a relative URI.
std::string location(std::string_view name) {
    std::string result;

    for (const char ch : name) {
        const auto byte = static_cast<unsigned char>(ch);
        const bool plain = ((ch >= 'a') && (ch <= 'z')) || ((ch >= 'A') && (ch <= 'Z')) ||
                           ((ch >= '0') && (ch <= '9')) || (std::string_view("-._~").find(ch) != std::string_view::npos);
        result += plain ? std::string(1, ch) : std::format("%{:02X}", byte);
    }

    return result;
}

std::string commented(std::string text) {
    for (std::size_t at = 0; (at = text.find("--", at)) != text.npos; ++at) {
        text.insert(at + 1, 1, ' ');
    }

    return "<!--" + text + (text.ends_with('-') ? " -->" : "-->");
}

std::string occurrence(xmlElementContentOccur occurs) {
    switch (occurs) {
    case XML_ELEMENT_CONTENT_OPT:
        return " minOccurs=\"0\"";
    case XML_ELEMENT_CONTENT_MULT:
        return " minOccurs=\"0\" maxOccurs=\"unbounded\"";
    case XML_ELEMENT_CONTENT_PLUS:
        return " maxOccurs=\"unbounded\"";
    default:
        return {};
    }
}

// The built-in type, for all but lists of choices.
std::string typeName(xmlAttributeType type) {
    switch (type) {
    case XML_ATTRIBUTE_ID:
        return "ID";
    case XML_ATTRIBUTE_IDREF:
        return "IDREF";
    case XML_ATTRIBUTE_IDREFS:
        return "IDREFS";
    case XML_ATTRIBUTE_ENTITY:
        return "ENTITY";
    case XML_ATTRIBUTE_ENTITIES:
        return "ENTITIES";
    case XML_ATTRIBUTE_NMTOKEN:
        return "NMTOKEN";
    case XML_ATTRIBUTE_NMTOKENS:
        return "NMTOKENS";
    default:
        return "string";
    }
}

// The first few, and how many more there are.
std::string listed(const std::vector<std::string>& names) {
    constexpr std::size_t most = 5;
    std::string result;

    for (std::size_t i = 0; i < std::min(names.size(), most); ++i) {
        result += (i > 0 ? ", " : "") + names[i];
    }

    return result + ((names.size() > most) ? std::format(" and {} more", names.size() - most) : std::string());
}

bool isDeclaration(const std::string& attribute) {
    return (attribute == "xmlns") || attribute.starts_with("xmlns:");
}

void collect(const xmlElementContent* content, std::set<std::string>& names) {
    // A long list leans to the right, so follow that side without recursion.
    for (; content; content = content->c2) {
        if (content->type == XML_ELEMENT_CONTENT_ELEMENT) {
            names.insert(joined(content->prefix, content->name));
            return;
        }

        collect(content->c1, names);
    }
}

class Converter {
public:
    Converter(std::string name, std::map<std::string, std::string> prefixes)
        : name_(std::move(name)), stem_(name_.substr(0, name_.rfind('.'))), spaces_(std::move(prefixes)) {
        // These are the same everywhere.
        spaces_["xml"] = xmlSpace;
        spaces_.try_emplace("xlink", "http://www.w3.org/1999/xlink");
    }

    ConvertedDtd convert(const xmlDtd& dtd) {
        read(dtd);

        if (elements_.empty()) {
            fail("The DTD declares no elements");
        }

        findSpaces();

        if (!base::hasErrors(result_.diagnostics)) {
            write();
        }

        return std::move(result_);
    }

private:
    void fail(std::string message) { result_.diagnostics.push_back({base::Severity::Error, std::move(message), {}, {}}); }

    void warn(std::string message) {
        if (warned_.insert(message).second) {
            result_.diagnostics.push_back({base::Severity::Warning, std::move(message), {}, {}});
        }
    }

    Element& element(const std::string& name) {
        const auto [found, added] = index_.try_emplace(name, elements_.size());

        if (added) {
            elements_.emplace_back().name = name;
        }

        return elements_[found->second];
    }

    void read(const xmlDtd& dtd);
    void findSpaces();
    // Of a prefix. Reports one that is unknown.
    std::string space(const std::string& prefix);
    std::string spaceOf(const Attribute& attribute) {
        const auto prefix = prefixOf(attribute.name);
        return prefix.empty() ? std::string() : space(prefix);
    }

    void write();
    void writeElement(const Element& element);
    void writeContent(const xmlElementContent* content, int depth);
    void writeGroup(const xmlElementContent* content, int depth);
    void writeAttributes(const Element& element, int depth);
    void writeType(const std::vector<std::string>& choices, int depth);
    void writeSharedAttributes();
    void line(int depth, const std::string& text) { out_ += std::string(std::size_t(depth) * 2, ' ') + text + '\n'; }
    // As it is called in the file that is being written.
    std::string reference(const std::string& space, const std::string& local) const {
        const auto found = shown_.find(space);
        return ((space == current_) && !explicit_) || space.empty() ? local : found->second + ':' + local;
    }

    std::string name_;
    std::string stem_;
    std::map<std::string, std::string> spaces_;
    std::vector<Element> elements_;
    std::map<std::string, std::size_t> index_;
    std::set<std::string> declared_;
    std::vector<std::string> notations_;
    std::vector<std::string> lastComments_;
    std::set<std::string> warned_;
    ConvertedDtd result_;

    // Prefix for each namespace in the schemas.
    std::map<std::string, std::string> shown_;
    // The namespace of the file that is being written.
    std::string current_;
    // Whether names in the file's own namespace have a prefix too.
    bool explicit_ = false;
    std::string out_;
};

void Converter::read(const xmlDtd& dtd) {
    std::vector<std::string> entities;
    std::vector<std::string> comments;

    for (const auto* node = dtd.children; node; node = node->next) {
        if (node->type == XML_COMMENT_NODE) {
            comments.push_back(toStd(node->content));
        }
        else if (node->type == XML_ELEMENT_DECL) {
            const auto* source = reinterpret_cast<const xmlElement*>(node);
            auto& target = element(joined(source->prefix, source->name));
            declared_.insert(target.name);
            target.type = source->etype;
            target.content = source->content;
            target.comments.insert(target.comments.end(), comments.begin(), comments.end());
            comments.clear();
            collect(source->content, target.children);
        }
        else if (node->type == XML_ATTRIBUTE_DECL) {
            const auto* source = reinterpret_cast<const xmlAttribute*>(node);
            Attribute attribute{joined(source->prefix, source->name), source->atype, source->def,
                                toStd(source->defaultValue), {}};

            for (const auto* value = source->tree; value; value = value->next) {
                attribute.choices.push_back(toStd(value->name));
            }

            auto& target = element(toStd(source->elem));
            target.attributes.push_back(std::move(attribute));
            target.comments.insert(target.comments.end(), comments.begin(), comments.end());
            comments.clear();
        }
        else if (node->type == XML_ENTITY_DECL) {
            const auto kind = reinterpret_cast<const xmlEntity*>(node)->etype;

            // Some DTDs declare the five that every document has.
            const bool predefined = xmlGetPredefinedEntity(node->name) != nullptr;

            if ((kind != XML_INTERNAL_PARAMETER_ENTITY) && (kind != XML_EXTERNAL_PARAMETER_ENTITY) && !predefined) {
                entities.push_back(toStd(node->name));
            }
        }
    }

    lastComments_ = std::move(comments);

    if (dtd.notations) {
        xmlHashScan(
            static_cast<xmlHashTable*>(dtd.notations),
            [](void* payload, void* data, const xmlChar*) {
                const auto* notation = static_cast<const xmlNotation*>(payload);
                std::string text = "<xs:notation name=" + quote(toStd(notation->name));

                if (notation->PublicID) {
                    text += " public=" + quote(toStd(notation->PublicID));
                }

                if (notation->SystemID) {
                    text += " system=" + quote(toStd(notation->SystemID));
                }

                static_cast<std::vector<std::string>*>(data)->push_back(text + "/>");
            },
            &notations_);
        std::ranges::sort(notations_);
    }

    if (!entities.empty()) {
        warn(std::format("A schema cannot declare entities. Documents that use these still need a DTD: {}",
                         listed(entities)));
    }

    // Any declared element may appear in one with the type ANY.
    for (auto& each : elements_) {
        if (declared_.contains(each.name) && (each.type == XML_ELEMENT_TYPE_ANY)) {
            each.children = declared_;
        }
    }

    // Adding elements moves the others.
    std::set<std::string> used;

    for (const auto& each : elements_) {
        used.insert(each.children.begin(), each.children.end());
    }

    for (const auto& each : used) {
        element(each);
    }

    // An element without a declaration cannot be in a valid document, unless
    // something refers to it.
    for (const auto& each : elements_) {
        if (!declared_.contains(each.name) && used.contains(each.name)) {
            warn(std::format("The DTD does not declare the element \"{}\", so the schema accepts any content in it",
                             each.name));
        }
    }

    std::erase_if(elements_, [&](const Element& each) {
        return !declared_.contains(each.name) && !used.contains(each.name);
    });
    index_.clear();

    for (std::size_t i = 0; i < elements_.size(); ++i) {
        index_[elements_[i].name] = i;
    }
}

std::string Converter::space(const std::string& prefix) {
    const auto found = spaces_.find(prefix);

    if (found != spaces_.end()) {
        return found->second;
    }

    fail(std::format("The DTD does not say which namespace the prefix \"{0}\" stands for. "
                     "It can do so with a default value for an attribute xmlns:{0}",
                     prefix));
    // Once is enough.
    spaces_[prefix] = prefix;
    return prefix;
}

void Converter::findSpaces() {
    std::map<std::string, std::string> own;

    for (const auto& each : elements_) {
        for (const auto& attribute : each.attributes) {
            if (!isDeclaration(attribute.name) || attribute.value.empty()) {
                continue;
            }

            if (attribute.name == "xmlns") {
                own[each.name] = attribute.value;
                continue;
            }

            const auto prefix = localOf(attribute.name);
            const auto [found, added] = spaces_.try_emplace(prefix, attribute.value);

            if (!added && (found->second != attribute.value)) {
                warn(std::format("The prefix \"{}\" stands for several namespaces. The schema uses {}", prefix,
                                 found->second));
            }
        }
    }

    std::set<std::string> inside;

    for (const auto& each : elements_) {
        for (const auto& child : each.children) {
            if (child != each.name) {
                inside.insert(child);
            }
        }
    }

    // An element without a prefix gets its namespace from the nearest xmlns
    // around it, so go inward from those and from possible document elements.
    std::map<std::string, std::string> known;
    std::vector<std::pair<std::string, std::string>> queue;

    for (const auto& each : elements_) {
        if (const auto found = own.find(each.name); found != own.end()) {
            queue.emplace_back(each.name, found->second);
        }
    }

    // Last, as many DTDs have elements that nothing uses.
    for (const auto& each : elements_) {
        if (!own.contains(each.name) && !inside.contains(each.name)) {
            queue.emplace_back(each.name, "");
        }
    }

    std::set<std::string> unclear;

    for (std::size_t i = 0; i < queue.size(); ++i) {
        const auto [name, inherited] = queue[i];
        const auto [found, added] = known.try_emplace(name, inherited);

        if (!added) {
            if ((found->second != inherited) && prefixOf(name).empty()) {
                unclear.insert(name);
            }

            continue;
        }

        for (const auto& child : elements_[index_.at(name)].children) {
            if (!own.contains(child)) {
                queue.emplace_back(child, inherited);
            }
        }
    }

    if (!unclear.empty()) {
        warn("These elements can be in several namespaces, but the schema has each in only one: " +
             listed({unclear.begin(), unclear.end()}));
    }

    for (auto& each : elements_) {
        const auto prefix = prefixOf(each.name);
        each.space = prefix.empty() ? known[each.name] : space(prefix);

        for (const auto& attribute : each.attributes) {
            if (!isDeclaration(attribute.name)) {
                spaceOf(attribute);
            }
        }
    }
}

void Converter::write() {
    // In order of appearance, but start where a document can.
    std::vector<std::string> order;
    auto use = [&order](const std::string& space) {
        if (std::ranges::find(order, space) == order.end()) {
            order.push_back(space);
        }
    };
    std::set<std::string> inside;

    for (const auto& each : elements_) {
        for (const auto& child : each.children) {
            if (child != each.name) {
                inside.insert(child);
            }
        }
    }

    const auto first = std::ranges::find_if(elements_, [&](const Element& each) { return !inside.contains(each.name); });
    use((first == elements_.end()) ? elements_.front().space : first->space);

    for (const auto& each : elements_) {
        use(each.space);

        for (const auto& attribute : each.attributes) {
            if (!isDeclaration(attribute.name) && !prefixOf(attribute.name).empty()) {
                use(spaceOf(attribute));
            }
        }
    }

    // Names without a namespace need the default one for themselves.
    const bool bare = std::ranges::any_of(elements_, [](const Element& each) { return each.space.empty(); });
    std::set<std::string> taken{"xs"};
    std::map<std::string, std::string> files;

    for (const auto& each : order) {
        std::string prefix;

        for (const auto& [name, uri] : spaces_) {
            if ((uri == each) && !taken.contains(name)) {
                prefix = name;
                break;
            }
        }

        for (int i = 1; prefix.empty() || taken.contains(prefix); ++i) {
            prefix = "n" + std::to_string(i);
        }

        taken.insert(prefix);
        shown_[each] = prefix;
        files[each] = files.empty() ? name_ : each.empty() ? stem_ + "-none.xsd" : stem_ + '-' + prefix + ".xsd";
    }

    for (const auto& each : order) {
        current_ = each;
        explicit_ = bare && !each.empty() && (order.size() > 1);
        out_.clear();
        std::set<std::string> others;

        for (const auto& element : elements_) {
            if (element.space != current_) {
                continue;
            }

            for (const auto& comment : element.comments) {
                line(1, commented(comment));
            }

            writeElement(element);
        }

        writeSharedAttributes();

        if (each == order.front()) {
            for (const auto& notation : notations_) {
                line(1, notation);
            }

            for (const auto& comment : lastComments_) {
                line(1, commented(comment));
            }
        }

        std::string head = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n";

        if ((each == order.front()) && !result_.diagnostics.empty()) {
            std::string remarks = " Remarks on the conversion from a DTD:\n";

            for (const auto& remark : result_.diagnostics) {
                remarks += "  * " + remark.message + ".\n";
            }

            head += commented(remarks) + '\n';
        }

        head += "<xs:schema xmlns:xs=\"http://www.w3.org/2001/XMLSchema\"";
        std::string imports;

        if (!each.empty()) {
            head += "\n    targetNamespace=" + quote(each);

            // The prefix "xml" always has its meaning, and nothing else may.
            if (each != xmlSpace) {
                head += "\n    xmlns" + (explicit_ ? ':' + shown_[each] : std::string()) + '=' + quote(each);
            }

            head += "\n    elementFormDefault=\"qualified\"";
        }

        for (const auto& other : order) {
            // The main file knows all others, and each knows those it uses.
            const bool used = (other == each) ? false
                              : (each == order.front())
                                  ? true
                                  : std::ranges::any_of(elements_, [&](const Element& element) {
                                        return (element.space == each) &&
                                               (std::ranges::any_of(element.children,
                                                                    [&](const std::string& child) {
                                                                        return elements_[index_.at(child)].space == other;
                                                                    }) ||
                                                std::ranges::any_of(element.attributes, [&](const Attribute& attribute) {
                                                    return !isDeclaration(attribute.name) &&
                                                           !prefixOf(attribute.name).empty() &&
                                                           (spaceOf(attribute) == other);
                                                }));
                                    });

            if (!used) {
                continue;
            }

            if (!other.empty() && (other != xmlSpace)) {
                head += "\n    xmlns:" + shown_[other] + '=' + quote(other);
            }

            imports += "  <xs:import" + (other.empty() ? std::string() : " namespace=" + quote(other)) +
                       " schemaLocation=" + quote(location(files[other])) + "/>\n";
        }

        result_.files.push_back({files[each], head + ">\n" + imports + out_ + "</xs:schema>\n"});
    }
}

void Converter::writeElement(const Element& element) {
    const auto start = "<xs:element name=" + quote(localOf(element.name));

    if (!declared_.contains(element.name)) {
        line(1, start + " type=\"xs:anyType\"/>");
        return;
    }

    const bool attributes = std::ranges::any_of(
        element.attributes, [](const Attribute& each) { return !isDeclaration(each.name); });
    const bool mixed = element.type == XML_ELEMENT_TYPE_MIXED;

    if (mixed && element.children.empty()) {
        if (!attributes) {
            line(1, start + " type=\"xs:string\"/>");
            return;
        }

        line(1, start + '>');
        line(2, "<xs:complexType>");
        line(3, "<xs:simpleContent>");
        line(4, "<xs:extension base=\"xs:string\">");
        writeAttributes(element, 5);
        line(4, "</xs:extension>");
        line(3, "</xs:simpleContent>");
        line(2, "</xs:complexType>");
        line(1, "</xs:element>");
        return;
    }

    line(1, start + '>');

    if ((element.type == XML_ELEMENT_TYPE_EMPTY) && !attributes) {
        line(2, "<xs:complexType/>");
        line(1, "</xs:element>");
        return;
    }

    const bool any = element.type == XML_ELEMENT_TYPE_ANY;
    line(2, (mixed || any) ? "<xs:complexType mixed=\"true\">" : "<xs:complexType>");

    if (any) {
        line(3, "<xs:sequence>");
        line(4, "<xs:any minOccurs=\"0\" maxOccurs=\"unbounded\"/>");
        line(3, "</xs:sequence>");
    }
    else if (mixed) {
        line(3, "<xs:choice minOccurs=\"0\" maxOccurs=\"unbounded\">");

        for (const auto* each = element.content; each; each = each->c2) {
            const auto* leaf = each->c1 ? each->c1 : each;

            if (leaf->type == XML_ELEMENT_CONTENT_ELEMENT) {
                writeContent(leaf, 4);
            }
        }

        line(3, "</xs:choice>");
    }
    else if (element.type == XML_ELEMENT_TYPE_ELEMENT) {
        writeGroup(element.content, 3);
    }

    writeAttributes(element, 3);
    line(2, "</xs:complexType>");
    line(1, "</xs:element>");
}

// The outermost part of a type must be a group, even around one element.
void Converter::writeGroup(const xmlElementContent* content, int depth) {
    if (content && (content->type == XML_ELEMENT_CONTENT_ELEMENT)) {
        line(depth, "<xs:sequence>");
        writeContent(content, depth + 1);
        line(depth, "</xs:sequence>");
        return;
    }

    writeContent(content, depth);
}

void Converter::writeContent(const xmlElementContent* content, int depth) {
    if (!content) {
        return;
    }

    if (content->type == XML_ELEMENT_CONTENT_ELEMENT) {
        const auto name = joined(content->prefix, content->name);
        line(depth, "<xs:element ref=" + quote(reference(elements_[index_.at(name)].space, localOf(name))) +
                        occurrence(content->ocur) + "/>");
        return;
    }

    const auto type = content->type;
    const std::string group = (type == XML_ELEMENT_CONTENT_OR) ? "xs:choice" : "xs:sequence";
    line(depth, '<' + group + occurrence(content->ocur) + '>');
    writeContent(content->c1, depth + 1);
    const auto* rest = content->c2;

    // A list is a chain of pairs.
    while (rest && (rest->type == type) && (rest->ocur == XML_ELEMENT_CONTENT_ONCE)) {
        writeContent(rest->c1, depth + 1);
        rest = rest->c2;
    }

    writeContent(rest, depth + 1);
    line(depth, "</" + group + '>');
}

void Converter::writeType(const std::vector<std::string>& choices, int depth) {
    line(depth, "<xs:simpleType>");
    line(depth + 1, "<xs:restriction base=\"xs:NMTOKEN\">");

    for (const auto& each : choices) {
        line(depth + 2, "<xs:enumeration value=" + quote(each) + "/>");
    }

    line(depth + 1, "</xs:restriction>");
    line(depth, "</xs:simpleType>");
}

void Converter::writeAttributes(const Element& element, int depth) {
    for (const auto& each : element.attributes) {
        if (isDeclaration(each.name)) {
            continue;
        }

        const bool shared = !prefixOf(each.name).empty();
        std::string text = "<xs:attribute ";
        text += shared ? "ref=" + quote((spaceOf(each) == xmlSpace)
                                             ? each.name
                                             : shown_.at(spaceOf(each)) + ':' + localOf(each.name))
                       : "name=" + quote(each.name);

        if (!shared && each.choices.empty()) {
            text += " type=\"xs:" + typeName(each.type) + '"';
        }

        if (each.rule == XML_ATTRIBUTE_REQUIRED) {
            text += " use=\"required\"";
        }
        else if (each.rule == XML_ATTRIBUTE_FIXED) {
            text += " fixed=" + quote(each.value);
        }
        else if (each.rule == XML_ATTRIBUTE_NONE) {
            text += " default=" + quote(each.value);
        }

        if (shared || each.choices.empty()) {
            line(depth, text + "/>");
            continue;
        }

        line(depth, text + '>');
        writeType(each.choices, depth + 1);
        line(depth, "</xs:attribute>");
    }
}

// Attributes with a prefix belong to the namespace, not to one element.
void Converter::writeSharedAttributes() {
    struct Shared {
        std::string type;
        std::vector<std::string> choices;
    };
    std::map<std::string, Shared> all;

    for (const auto& element : elements_) {
        for (const auto& each : element.attributes) {
            if (isDeclaration(each.name) || prefixOf(each.name).empty() || (spaceOf(each) != current_)) {
                continue;
            }

            const Shared own{each.choices.empty() ? typeName(each.type) : std::string(), each.choices};
            const auto [found, added] = all.try_emplace(localOf(each.name), own);
            auto& shared = found->second;

            if (added || ((shared.type == own.type) && (shared.choices == own.choices))) {
                continue;
            }

            warn(std::format("The attribute \"{}\" is declared in several ways. The schema accepts all of them on "
                             "every element that has it",
                             each.name));

            if (!shared.choices.empty() && !own.choices.empty()) {
                for (const auto& choice : own.choices) {
                    if (std::ranges::find(shared.choices, choice) == shared.choices.end()) {
                        shared.choices.push_back(choice);
                    }
                }
            }
            else {
                shared = {"string", {}};
            }
        }
    }

    for (const auto& [name, shared] : all) {
        const auto start = "<xs:attribute name=" + quote(name);

        if (shared.choices.empty()) {
            line(1, start + " type=\"xs:" + shared.type + "\"/>");
            continue;
        }

        line(1, start + '>');
        writeType(shared.choices, 2);
        line(1, "</xs:attribute>");
    }
}
}

ConvertedDtd convertDtd(const base::Path& path, const std::string& name,
                        const std::map<std::string, std::string>& prefixes, const Access& access) {
    Collector collector(Source{{}, path});
    const auto dtd = parseDtd(path, access, collector);

    if (!dtd || base::hasErrors(collector.diagnostics)) {
        return {{}, std::move(collector.diagnostics)};
    }

    return Converter(name, prefixes).convert(*dtd);
}

std::optional<base::Error> writeSchemas(const ConvertedDtd& converted, const base::Path& main) {
    for (const auto& each : converted.files) {
        const bool first = &each == &converted.files.front();
        const auto path = first ? main : main.parent_path() / base::pathFromUtf8(each.name);

        if (auto error = base::writeFile(path, each.text)) {
            return error;
        }
    }

    return {};
}
} // namespace qxe::xml
