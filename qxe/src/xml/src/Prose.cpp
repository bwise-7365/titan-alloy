#include <qxe/xml/Prose.hpp>
#include "Markup.hpp"
#include <algorithm>
#include <charconv>
#include <optional>

namespace qxe::xml {
namespace {
// "en-US" and "EN" are both "en".
std::string primary(std::string_view language) {
    std::string result(language.substr(0, language.find_first_of("-_")));
    std::ranges::transform(result, result.begin(),
                           [](char ch) { return ((ch >= 'A') && (ch <= 'Z')) ? char(ch - 'A' + 'a') : ch; });
    return result;
}

void append(std::string& text, char32_t character) {
    if (character < 0x80) {
        text += char(character);
    }
    else if (character < 0x800) {
        text += char(0xC0 | (character >> 6));
        text += char(0x80 | (character & 0x3F));
    }
    else if (character < 0x10000) {
        text += char(0xE0 | (character >> 12));
        text += char(0x80 | ((character >> 6) & 0x3F));
        text += char(0x80 | (character & 0x3F));
    }
    else {
        text += char(0xF0 | (character >> 18));
        text += char(0x80 | ((character >> 12) & 0x3F));
        text += char(0x80 | ((character >> 6) & 0x3F));
        text += char(0x80 | (character & 0x3F));
    }
}

// The name is what stands between "&" and ";".
std::string meaning(std::string_view name) {
    if (name == "amp") {
        return "&";
    }

    if (name == "lt") {
        return "<";
    }

    if (name == "gt") {
        return ">";
    }

    if (name == "quot") {
        return "\"";
    }

    if (name == "apos") {
        return "'";
    }

    if (name.starts_with('#')) {
        const bool hex = name.starts_with("#x");
        name.remove_prefix(hex ? 2 : 1);
        unsigned long value = 0;
        const auto [end, error] = std::from_chars(name.data(), name.data() + name.size(), value, hex ? 16 : 10);
        const bool surrogate = (value >= 0xD800) && (value < 0xE000);

        if ((error == std::errc()) && (end == name.data() + name.size()) && (value != 0) && (value < 0x110000) &&
            !surrogate) {
            std::string text;
            append(text, char32_t(value));
            return text;
        }
    }

    return std::string(unknownMark);
}

void addText(Prose& prose, std::string_view text, std::size_t from) {
    prose.places.push_back({prose.text.size(), from});

    for (std::size_t at = 0; at < text.size();) {
        const auto start = std::min(text.find('&', at), text.size());
        prose.text += text.substr(at, start - at);

        if (start == text.size()) {
            return;
        }

        const auto end = text.find_first_of("; \t\r\n&", start + 1);

        if ((end == text.npos) || (text[end] != ';') || (end == start + 1)) {
            // Not a reference, only a mistake.
            prose.text += '&';
            at = start + 1;
            continue;
        }

        prose.places.push_back({prose.text.size(), from + start});
        prose.text += meaning(text.substr(start + 1, end - start - 1));
        at = end + 1;
        prose.places.push_back({prose.text.size(), from + at});
    }
}

std::optional<std::string> languageOf(std::string_view tag) {
    if (tag.find("xml:lang") == tag.npos) {
        return {};
    }

    for (const auto& [name, value] : attributes(tag)) {
        if (name == "xml:lang") {
            return primary(value);
        }
    }

    return {};
}
}

Range Prose::source(Range part) const {
    auto find = [this](std::size_t at) {
        const auto after = std::ranges::upper_bound(places, at, {}, &Place::at);

        if (after == places.begin()) {
            return at;
        }

        const auto& place = *std::prev(after);
        return place.source + (at - place.at);
    };

    return {find(part.from), find(part.to)};
}

Prose prose(std::string_view text, std::string_view language) {
    const auto wanted = primary(language);
    Prose result;
    Splitter splitter(text);

    struct Open {
        std::string_view name;
        // Empty if nothing says.
        std::string language;
    };
    std::vector<Open> open;

    for (Token token{}; splitter.next(token);) {
        if (token.kind == TokenKind::Start) {
            auto own = languageOf(token.text);
            open.push_back({tagName(token.text), own ? *own : open.empty() ? std::string() : open.back().language});
        }
        else if (token.kind == TokenKind::End) {
            // Ignore an end tag that ends nothing.
            const auto start = std::find_if(open.rbegin(), open.rend(), [name = tagName(token.text)](const auto& each) {
                return each.name == name;
            });

            if (start != open.rend()) {
                open.erase(std::prev(start.base()), open.end());
            }
        }

        if (token.kind == TokenKind::Text) {
            const bool foreign = !wanted.empty() && !open.empty() && !open.back().language.empty() &&
                                 (open.back().language != wanted);

            if (!foreign && !isBlank(token.text)) {
                addText(result, token.text, token.from);
            }
        }
        else if (!result.text.empty() && !result.text.ends_with(gapMark)) {
            result.text += gapMark;
        }
    }

    return result;
}

std::string escapeText(std::string_view text) {
    std::string result;

    for (const char ch : text) {
        if (ch == '&') {
            result += "&amp;";
        }
        else if (ch == '<') {
            result += "&lt;";
        }
        else {
            result += ch;
        }
    }

    return result;
}
} // namespace qxe::xml
