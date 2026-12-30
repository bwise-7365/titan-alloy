#include <qxe/xml/Complete.hpp>
#include "Markup.hpp"
#include "Rules.hpp"
#include <algorithm>

namespace qxe::xml {
namespace {
constexpr std::string_view nameEnds = " \t\r\n<>/=\"'&;";

Completion sorted(std::size_t from, std::vector<Choice> choices) {
    std::ranges::sort(choices, {}, &Choice::label);
    return {from, std::move(choices)};
}

Completion elements(const std::vector<Vocabulary>& grammars, std::string_view text, std::size_t start,
                    std::size_t position) {
    // Do not add attributes to a tag that may have them already.
    const bool alone = (position == text.size()) || (text[position] == '<') || (text[position] == '\r') ||
                       (text[position] == '\n');
    std::vector<Choice> choices;

    for (const auto& each : suggestChildren(grammars, contextAt(text, start))) {
        auto inside = each.startTag.substr(1, each.startTag.find_last_not_of("/>"));
        // To the first value that is still to be typed.
        const auto value = inside.find("\"\"");

        if (alone) {
            choices.push_back({each.tag, inside, (value == inside.npos) ? inside.size() : value + 1});
        }
        else {
            choices.push_back({each.tag, each.tag, each.tag.size()});
        }
    }

    return sorted(start + 1, std::move(choices));
}

// The value that is open at the end of an unfinished tag, and its attribute.
struct Value {
    std::string_view attribute;
    std::size_t from;
};

std::optional<Value> openValue(std::string_view tag) {
    std::size_t at = 0;

    while (true) {
        const auto open = tag.find_first_of("\"'", at);

        if (open == tag.npos) {
            return {};
        }

        const auto close = tag.find(tag[open], open + 1);

        if (close != tag.npos) {
            at = close + 1;
            continue;
        }

        auto name = tag.substr(at, open - at);
        const auto last = name.find_last_not_of(" \t\r\n=");
        name = name.substr(0, (last == name.npos) ? 0 : last + 1);
        const auto first = name.find_last_of(blanks);
        return Value{name.substr((first == name.npos) ? 0 : first + 1), open + 1};
    }
}

Completion references(const std::set<std::string>& entities, std::string_view text, std::size_t from,
                      std::size_t position) {
    const auto before = text.substr(from, position - from);
    const auto start = before.find_last_of("&; \t\r\n<>");

    if ((start == before.npos) || (before[start] != '&')) {
        return {};
    }

    const bool finished = (position < text.size()) && (text[position] == ';');
    std::vector<Choice> choices;

    for (const auto& each : entities) {
        choices.push_back({each, finished ? each : each + ';', each.size() + 1});
    }

    if (finished) {
        for (auto& each : choices) {
            each.caret = each.text.size();
        }
    }

    return sorted(from + start + 1, std::move(choices));
}

// Whether each of these open elements has its end tag after the position.
bool closedAfter(std::vector<std::string> open, std::string_view text, std::size_t position) {
    Splitter splitter(text, position);

    for (Token token{}; !open.empty() && splitter.next(token);) {
        if (token.kind == TokenKind::Start) {
            open.emplace_back(tagName(token.text));
        }
        else if (token.kind == TokenKind::End) {
            if (tagName(token.text) != open.back()) {
                return false;
            }

            open.pop_back();
        }
    }

    return open.empty();
}

std::vector<std::string> tagsOf(const Context& context) {
    std::vector<std::string> tags;
    std::ranges::transform(context.open, std::back_inserter(tags), &OpenElement::tag);
    return tags;
}
}

Completion complete(const std::vector<Vocabulary>& grammars, const std::set<std::string>& entities,
                    std::string_view text, std::size_t position) {
    const auto before = text.substr(0, position);
    Splitter splitter(before);
    Token last{};
    bool any = false;

    for (Token token{}; splitter.next(token);) {
        last = token;
        any = true;
    }

    if (!any) {
        return {};
    }

    if (last.kind == TokenKind::Text) {
        return references(entities, text, last.from, position);
    }

    // Only an unfinished tag is left. A "?" or "!" begins something else.
    const auto tag = last.text;

    if ((last.kind != TokenKind::Other) || tag.starts_with("<?") || tag.starts_with("<!") || tag.starts_with("</")) {
        return {};
    }

    if (tag.find_first_of(blanks) == tag.npos) {
        return elements(grammars, text, last.from, position);
    }

    // What the attributes belong to. Its own declarations count.
    OpenElement element{std::string(tagName(tag)), {}, {}};

    if (auto context = contextAt(text, last.from); !context.open.empty()) {
        element.namespaces = std::move(context.open.back().namespaces);
    }

    Splitter whole(text, last.from);
    Token full{};
    whole.next(full);
    declare(element.namespaces, full.text);

    std::map<std::string, std::set<std::string>> known;

    for (const auto& grammar : grammars) {
        if (const auto* rule = ruleFor(grammar, element)) {
            for (const auto& [name, values] : rule->attributes) {
                known[name].insert(values.begin(), values.end());
            }
        }
    }

    std::vector<Choice> choices;

    if (const auto value = openValue(tag)) {
        const auto from = last.from + value->from;

        if (auto found = references(entities, text, from, position); !found.choices.empty()) {
            return found;
        }

        if (const auto found = known.find(std::string(value->attribute)); found != known.end()) {
            for (const auto& each : found->second) {
                choices.push_back({each, each, each.size()});
            }
        }

        return sorted(from, std::move(choices));
    }

    const auto word = tag.find_last_of(nameEnds) + 1;

    // A name can only follow a blank, and not the one after a "=".
    if (blanks.find(tag[word - 1]) == blanks.npos) {
        return {};
    }

    if (const auto sign = tag.find_last_not_of(blanks, word - 1); tag[sign] == '=') {
        return {};
    }

    for (const auto& [name, value] : attributes(full.text)) {
        // Not the one that is being typed.
        if (std::size_t(name.data() - full.text.data()) != word) {
            known.erase(std::string(name));
        }
    }

    const bool assigned = (position < text.size()) && (text[position] == '=');

    for (const auto& [name, values] : known) {
        choices.push_back(assigned ? Choice{name, name, name.size()} : Choice{name, name + "=\"\"", name.size() + 2});
    }

    return sorted(last.from + word, std::move(choices));
}

std::optional<Edit> closeTag(std::string_view text, std::size_t position) {
    const auto before = text.substr(0, position);

    if (before.ends_with("</")) {
        const auto start = position - 2;
        const auto context = contextAt(text, start);

        // A comment, or a name that is there already.
        if (context.open.empty() || !context.insertable ||
            ((position < text.size()) && (nameEnds.find(text[position]) == nameEnds.npos))) {
            return {};
        }

        const auto end = "</" + context.open.back().tag + '>';

        if (!closedAfter(tagsOf(context), text, position)) {
            const auto caret = start + end.size();
            return Edit{{position, position}, end.substr(2), {caret, caret}};
        }

        if (text.substr(position).starts_with(end)) {
            // Take back what was typed, and go past the tag.
            const auto caret = start + end.size();
            return Edit{{start, position}, {}, {caret, caret}};
        }

        return {};
    }

    if (!before.ends_with('>')) {
        return {};
    }

    const auto context = contextAt(text, position);

    // Only if this is what finished a start tag.
    if (context.open.empty() || (context.open.back().start.to != position) ||
        closedAfter(tagsOf(context), text, position)) {
        return {};
    }

    return Edit{{position, position}, "</" + context.open.back().tag + '>', {position, position}};
}
} // namespace qxe::xml
