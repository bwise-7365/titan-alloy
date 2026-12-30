#include <qxe/xml/Insert.hpp>
#include "Markup.hpp"
#include "Rules.hpp"
#include <algorithm>

namespace qxe::xml {
namespace {
void close(std::vector<OpenElement>& open, std::string_view tag) {
    const auto match = std::ranges::find(open.rbegin(), open.rend(), tag, &OpenElement::tag);

    // An end tag without a start closes nothing. Otherwise whatever is open
    // inside is missing its own end tag.
    if (match != open.rend()) {
        open.erase(std::prev(match.base()), open.end());
    }
}

struct Resolved {
    Name name;
    bool known = false;
};

Resolved resolve(const OpenElement& element, bool prefixed) {
    if (prefixed) {
        return {{element.tag, {}}, true};
    }

    const auto colon = element.tag.find(':');
    const auto prefix = (colon == element.tag.npos) ? std::string() : element.tag.substr(0, colon);
    const auto space = element.namespaces.find(prefix);
    const auto local = (colon == element.tag.npos) ? element.tag : element.tag.substr(colon + 1);

    if (space != element.namespaces.end()) {
        return {{local, space->second}, true};
    }

    return {{local, {}}, prefix.empty()};
}

Suggestion suggestion(const Vocabulary& grammar, const Name& name, const Prefixes& prefixes) {
    auto tag = name.local;
    std::string declaration;

    if (!grammar.prefixed) {
        const auto standard = prefixes.find("");
        const auto current = (standard == prefixes.end()) ? std::string() : standard->second;

        if (name.space != current) {
            const auto bound = std::ranges::find_if(
                prefixes, [&](const auto& each) { return !each.first.empty() && (each.second == name.space); });

            if (!name.space.empty() && (bound != prefixes.end())) {
                tag = bound->first + ':' + tag;
            }
            else {
                declaration = " xmlns=\"" + name.space + '"';
            }
        }
    }

    auto start = '<' + tag + declaration;
    const auto rule = grammar.elements.find(name);

    if (rule == grammar.elements.end()) {
        return {tag, start + '>', "</" + tag + '>'};
    }

    for (const auto& attribute : rule->second.requiredAttributes) {
        start += ' ' + attribute + "=\"\"";
    }

    return rule->second.empty ? Suggestion{tag, start + "/>", {}} : Suggestion{tag, start + '>', "</" + tag + '>'};
}

std::vector<Suggestion> suggest(const std::vector<Vocabulary>& grammars, const Context& context, std::size_t depth) {
    const Prefixes none;
    // The first grammar to offer a tag decides how it is written.
    std::map<std::string, Suggestion> found;

    for (const auto& grammar : grammars) {
        const std::set<Name>* names = &grammar.roots;

        if (depth > 0) {
            const auto* rule = ruleFor(grammar, context.open[depth - 1]);

            if (!rule) {
                continue;
            }

            names = &rule->children;
        }

        for (const auto& name : *names) {
            auto each = suggestion(grammar, name, (depth > 0) ? context.open[depth - 1].namespaces : none);
            found.emplace(each.tag, std::move(each));
        }
    }

    std::vector<Suggestion> result;

    for (auto& [tag, each] : found) {
        result.push_back(std::move(each));
    }

    return result;
}
}

const ElementRule* ruleFor(const Vocabulary& grammar, const OpenElement& element) {
    const auto resolved = resolve(element, grammar.prefixed);
    const auto rule = resolved.known ? grammar.elements.find(resolved.name) : grammar.elements.end();
    return (rule == grammar.elements.end()) ? nullptr : &rule->second;
}

bool inReference(std::string_view text, std::size_t from, std::size_t position) {
    const auto before = text.substr(from, position - from);
    const auto start = before.find_last_of("&; \t\r\n<>");

    if ((start == before.npos) || (before[start] != '&')) {
        return false;
    }

    const auto end = text.find_first_of("&; \t\r\n<>", position);
    return (end != text.npos) && (text[end] == ';');
}

Context contextAt(std::string_view text, std::size_t position) {
    Context context;
    Splitter splitter(text);
    bool rootSeen = false;
    context.insertable = true;

    for (Token token{}; splitter.next(token);) {
        if (token.from >= position) {
            // Only whether a document element follows still matters.
            if (rootSeen || !context.open.empty()) {
                break;
            }

            rootSeen = (token.kind == TokenKind::Start) || (token.kind == TokenKind::Empty);
            continue;
        }

        if (token.to() > position) {
            context.insertable = (token.kind == TokenKind::Text) && !inReference(text, token.from, position);
            rootSeen = rootSeen || (token.kind == TokenKind::Start) || (token.kind == TokenKind::Empty);
            continue;
        }

        if (token.kind == TokenKind::Start) {
            rootSeen = true;
            OpenElement element{std::string(tagName(token.text)), {token.from, token.to()}, {}};

            if (!context.open.empty()) {
                element.namespaces = context.open.back().namespaces;
            }

            declare(element.namespaces, token.text);
            context.open.push_back(std::move(element));
        }
        else if (token.kind == TokenKind::Empty) {
            rootSeen = true;
        }
        else if (token.kind == TokenKind::End) {
            close(context.open, tagName(token.text));
        }
        else if ((token.kind == TokenKind::Other) && !token.text.ends_with('>')) {
            // The position is at the end of an unfinished tag.
            context.insertable = context.insertable && (token.to() < position);
        }
    }

    context.needsRoot = context.open.empty() && !rootSeen;
    return context;
}

std::vector<Suggestion> suggestChildren(const std::vector<Vocabulary>& grammars, const Context& context) {
    if (!context.insertable || (context.open.empty() && !context.needsRoot)) {
        return {};
    }

    return suggest(grammars, context, context.open.size());
}

std::vector<Suggestion> suggestSiblings(const std::vector<Vocabulary>& grammars, const Context& context) {
    // Nothing but comments can follow the document element.
    return (context.open.size() < 2) ? std::vector<Suggestion>()
                                     : suggest(grammars, context, context.open.size() - 1);
}

Suggestion plainElement(const std::string& tag) {
    return {tag, '<' + tag + '>', "</" + tag + '>'};
}

bool isName(std::string_view text) {
    auto letter = [](char ch) {
        return ((ch >= 'a') && (ch <= 'z')) || ((ch >= 'A') && (ch <= 'Z')) || (ch == '_') || (ch == ':') ||
               (static_cast<unsigned char>(ch) >= 0x80);
    };
    auto other = [&](char ch) { return letter(ch) || ((ch >= '0') && (ch <= '9')) || (ch == '-') || (ch == '.'); };
    return !text.empty() && letter(text.front()) && std::ranges::all_of(text, other);
}

std::optional<Edit> insertChild(std::string_view text, Range selection, const Suggestion& element) {
    const auto before = contextAt(text, selection.from);

    if (!before.insertable || (before.open.empty() && !before.needsRoot)) {
        return {};
    }

    if ((selection.from == selection.to) || element.endTag.empty()) {
        const auto caret = selection.from + element.startTag.size();
        return Edit{{selection.from, selection.from}, element.startTag + element.endTag, {caret, caret}};
    }

    const auto after = contextAt(text, selection.to);
    auto starts = [](const Context& context) {
        std::vector<std::size_t> result;
        std::ranges::transform(context.open, std::back_inserter(result), [](const auto& each) { return each.start.from; });
        return result;
    };

    if (!after.insertable || (starts(before) != starts(after))) {
        return {};
    }

    // Leaving an element and entering another of its kind also ends up at the
    // same depth, but then the start tags differ, which the test above finds.
    const auto inside = selection.from + element.startTag.size();
    const auto content = text.substr(selection.from, selection.to - selection.from);
    return Edit{selection,
                element.startTag + std::string(content) + element.endTag,
                {inside, inside + content.size()}};
}

std::optional<Edit> insertSibling(std::string_view text, std::size_t position, const Suggestion& element) {
    const auto context = contextAt(text, position);

    if (context.open.size() < 2) {
        return {};
    }

    // Find the end tag that belongs to the innermost element.
    const auto& current = context.open.back();
    Splitter splitter(text, current.start.from);
    std::vector<std::string_view> open;
    std::size_t end = text.npos;

    for (Token token{}; (end == text.npos) && splitter.next(token);) {
        if (token.kind == TokenKind::Start) {
            open.push_back(tagName(token.text));
        }
        else if (token.kind == TokenKind::End) {
            if (tagName(token.text) != open.back()) {
                return {};
            }

            open.pop_back();

            if (open.empty()) {
                end = token.to();
            }
        }
    }

    if (end == text.npos) {
        return {};
    }

    const auto lineEnd = (current.start.from == 0) ? text.npos : text.rfind('\n', current.start.from - 1);
    const auto line = (lineEnd == text.npos) ? 0 : lineEnd + 1;
    const auto indent = text.substr(line, current.start.from - line);
    std::string gap;

    if (isBlank(indent) && (lineEnd != text.npos)) {
        gap = ((lineEnd > 0) && (text[lineEnd - 1] == '\r')) ? "\r\n" : "\n";
        gap += indent;
    }

    const auto caret = end + gap.size() + element.startTag.size();
    return Edit{{end, end}, gap + element.startTag + element.endTag, {caret, caret}};
}

std::optional<Edit> insertEntity(std::string_view text, Range selection, const std::string& entity) {
    // Also useful inside an attribute value, so ask only about the ends.
    Splitter splitter(text);
    auto allowed = [&](const Token& token, std::size_t position) {
        if (token.kind == TokenKind::Text) {
            return !inReference(text, token.from, position);
        }

        if ((token.kind != TokenKind::Start) && (token.kind != TokenKind::Empty)) {
            return false;
        }

        return std::ranges::any_of(attributes(token.text), [&](const auto& each) {
            const auto from = std::size_t(each.second.data() - text.data());
            return (position >= from) && (position <= from + each.second.size()) && !inReference(text, from, position);
        });
    };
    bool good = false;

    for (Token token{}; splitter.next(token);) {
        if ((selection.from >= token.from) && (selection.to <= token.to())) {
            const bool edge = (selection.from == selection.to) &&
                              ((selection.from == token.from) || (selection.from == token.to()));
            good = good || edge || (allowed(token, selection.from) && allowed(token, selection.to));
        }
    }

    // References are for content, so not before or after the document element.
    const auto context = contextAt(text, selection.from);

    if (!good || (context.open.empty() && context.insertable)) {
        return {};
    }

    const auto reference = '&' + entity + ';';
    const auto caret = selection.from + reference.size();
    return Edit{selection, reference, {caret, caret}};
}
} // namespace qxe::xml
