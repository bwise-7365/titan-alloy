#include <qxe/xml/Lock.hpp>
#include <qxe/xml/Prose.hpp>
#include "Markup.hpp"
#include <algorithm>
#include <vector>

namespace qxe::xml {
namespace {
bool nextMarkup(Splitter& splitter, Token& token) {
    while (splitter.next(token)) {
        if (token.kind != TokenKind::Text) {
            return true;
        }
    }

    return false;
}

// The end of a reference that starts here, or the same place if none does.
std::size_t referenceEnd(std::string_view text, std::size_t start) {
    const auto end = text.find_first_of("; \t\r\n&<", start + 1);
    const bool good = (text[start] == '&') && (end != text.npos) && (text[end] == ';') && (end > start + 1);
    return good ? end + 1 : start;
}

// The reference that a place is strictly inside of, or an empty range there.
Range referenceAround(std::string_view text, std::size_t place) {
    if (place > 0) {
        const auto start = text.find_last_of("&; \t\r\n>", place - 1);

        if ((start != text.npos) && (text[start] == '&')) {
            if (const auto end = referenceEnd(text, start); end > place) {
                return {start, end};
            }
        }
    }

    return {place, place};
}

bool continuesCharacter(char ch) {
    return (static_cast<unsigned char>(ch) & 0xC0) == 0x80;
}

// Of a text that is not empty.
Range lastCharacter(std::string_view text) {
    const auto end = text.size();
    auto start = end - 1;

    while ((start > 0) && continuesCharacter(text[start])) {
        --start;
    }

    if ((start > 0) && (text[start] == '\n') && (text[start - 1] == '\r')) {
        --start;
    }

    return {referenceAround(text, start).from, end};
}

std::size_t firstCharacterEnd(std::string_view text) {
    if (const auto end = referenceEnd(text, 0); end > 0) {
        return end;
    }

    if (text.starts_with("\r\n")) {
        return 2;
    }

    std::size_t end = 1;

    while ((end < text.size()) && continuesCharacter(text[end])) {
        ++end;
    }

    return end;
}

Edit deletion(Range range) {
    return {range, {}, {range.from, range.from}};
}
}

bool sameMarkup(std::string_view a, std::string_view b) {
    Splitter first(a);
    Splitter second(b);
    Token one{};
    Token other{};

    while (nextMarkup(first, one)) {
        if (!nextMarkup(second, other) || (one.text != other.text)) {
            return false;
        }
    }

    return !nextMarkup(second, other);
}

std::optional<Edit> replaceText(std::string_view text, Range range, std::string_view replacement) {
    if (range.from == range.to) {
        const auto around = referenceAround(text, range.from);

        if (around.from != around.to) {
            // It may only look like one, inside a tag. That is no place either.
            return {};
        }
    }

    // The markup in the range, before and after the new text.
    std::string before;
    std::string after;
    std::vector<Token> tokens;
    Splitter splitter(text);

    for (Token token{}; splitter.next(token) && (token.from < range.to);) {
        const bool inside = (token.from < range.from) && (token.to() > range.to);

        if ((token.kind != TokenKind::Text) && inside) {
            return {};
        }

        if (token.to() > range.from) {
            tokens.push_back(token);
        }
    }

    const bool markup = std::ranges::any_of(tokens, [](const Token& each) { return each.kind != TokenKind::Text; });

    for (const auto& each : tokens) {
        const auto from = std::max(each.from, range.from);
        const auto to = std::min(each.to(), range.to);
        const bool whole = (from == each.from) && (to == each.to());

        if (each.kind != TokenKind::Text) {
            (each.from < range.from ? before : after) += text.substr(from, to - from);
        }
        else if (markup && whole && isBlank(each.text) && (each.text.find_first_of("\r\n") != each.text.npos)) {
            after += each.text;
        }
    }

    if (!tokens.empty() && (range.from != range.to)) {
        if (tokens.front().kind == TokenKind::Text) {
            range.from = referenceAround(text, range.from).from;
        }

        if (tokens.back().kind == TokenKind::Text) {
            range.to = referenceAround(text, range.to).to;
        }
    }

    const auto caret = range.from + before.size() + replacement.size();
    return Edit{range, before + std::string(replacement) + after, {caret, caret}};
}

std::optional<Edit> deleteBefore(std::string_view text, std::size_t position) {
    std::optional<Token> last;
    Splitter splitter(text);

    for (Token token{}; splitter.next(token) && (token.from < position);) {
        if (token.kind == TokenKind::Text) {
            last = token;
        }
        else if (token.to() > position) {
            return {};
        }
    }

    if (!last) {
        return {};
    }

    // The whole reference if the place is inside one.
    const auto end = (last->to() > position) ? referenceAround(text, position).to : last->to();
    const auto [from, to] = lastCharacter(text.substr(last->from, end - last->from));
    return deletion({last->from + from, last->from + to});
}

std::optional<Edit> deleteAfter(std::string_view text, std::size_t position) {
    Splitter splitter(text);

    for (Token token{}; splitter.next(token);) {
        if (token.to() <= position) {
            continue;
        }

        if (token.kind == TokenKind::Text) {
            const auto from = (token.from < position) ? referenceAround(text, position).from : token.from;
            return deletion({from, from + firstCharacterEnd(text.substr(from, token.to() - from))});
        }

        if (token.from < position) {
            return {};
        }
    }

    return {};
}

std::size_t textPlace(std::string_view text, std::size_t position) {
    // Markup without any text in between, and the text on both sides.
    std::vector<Token> run;
    std::string_view before;
    std::string_view after;
    Splitter splitter(text);

    for (Token token{}; splitter.next(token);) {
        if (token.kind != TokenKind::Text) {
            run.push_back(token);
            continue;
        }

        if (!run.empty() && (run.back().to() >= position)) {
            after = token.text;
            break;
        }

        if (token.to() > position) {
            return position;
        }

        run.clear();
        before = token.text;
    }

    if (run.empty() || (run.back().to() < position)) {
        return position;
    }

    const auto start = run.front().from;
    const auto end = run.back().to();
    const bool left = !isBlank(before);
    const bool right = !isBlank(after);

    if (left && (!right || (position < end))) {
        return start;
    }

    if (right) {
        return end;
    }

    const auto empty = std::ranges::adjacent_find(run, [](const Token& a, const Token& b) {
        return (a.kind == TokenKind::Start) && (b.kind == TokenKind::End);
    });

    if (empty != run.end()) {
        return empty->to();
    }

    return ((position > start) && (position < end)) ? end : position;
}

std::string withoutMarkup(std::string_view text, Range range) {
    std::string result;
    Splitter splitter(text);

    for (Token token{}; splitter.next(token) && (token.from < range.to);) {
        const auto from = std::max(token.from, range.from);
        const auto to = std::min(token.to(), range.to);

        if ((token.kind == TokenKind::Text) && (from < to)) {
            result += text.substr(from, to - from);
        }
    }

    return result;
}

std::string escapeAroundReferences(std::string_view text) {
    std::string result;

    for (std::size_t at = 0; at < text.size();) {
        const auto start = std::min(text.find('&', at), text.size());
        result += escapeText(text.substr(at, start - at));
        at = start;

        if (at < text.size()) {
            const auto end = referenceEnd(text, at);
            result += (end > at) ? text.substr(at, end - at) : std::string_view("&amp;");
            at = std::max(end, at + 1);
        }
    }

    return result;
}
} // namespace qxe::xml
