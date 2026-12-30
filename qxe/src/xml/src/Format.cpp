#include <qxe/xml/Format.hpp>
#include <qxe/xml/Encoding.hpp>
#include "LibXml.hpp"
#include "Markup.hpp"
#include <algorithm>
#include <vector>

namespace qxe::xml {
namespace {
bool preserves(std::string_view tag) {
    return std::ranges::any_of(attributes(tag), [](const auto& each) {
        return (each.first == "xml:space") && (each.second == "preserve");
    });
}

struct Element {
    bool content = false;
    bool children = false;
    bool preserve = false;
};

// One for each start tag, in order.
std::vector<Element> survey(const std::vector<Token>& tokens) {
    std::vector<Element> elements;
    std::vector<std::size_t> open;

    for (const auto& token : tokens) {
        if (token.kind == TokenKind::End) {
            open.pop_back();
            continue;
        }

        if (!open.empty()) {
            auto& parent = elements[open.back()];

            if ((token.kind != TokenKind::Text) && (token.kind != TokenKind::Cdata)) {
                parent.children = true;
            }
            else if (!isBlank(token.text)) {
                // Text, CDATA or an entity: here, white space is content.
                parent.content = true;
            }
        }

        if (token.kind == TokenKind::Start) {
            open.push_back(elements.size());
            elements.push_back({.preserve = preserves(token.text)});
        }
    }

    return elements;
}

std::string reindent(std::string_view text, const std::string& indent) {
    const auto tokens = split(text);
    const auto elements = survey(tokens);
    const auto firstLine = text.find('\n');
    const bool windows = (firstLine != text.npos) && (firstLine > 0) && (text[firstLine - 1] == '\r');
    const std::string lineEnd = windows ? "\r\n" : "\n";

    enum class State { Indented, Untouched, Frozen };
    std::vector<State> open;
    std::size_t started = 0;
    std::string result;
    result.reserve(text.size() + text.size() / 4);

    auto newLine = [&](std::size_t depth) {
        if (!result.empty()) {
            result += lineEnd;
        }

        for (std::size_t i = 0; i < depth; ++i) {
            result += indent;
        }
    };

    for (const auto& token : tokens) {
        const bool indented = open.empty() || (open.back() == State::Indented);

        if ((token.kind == TokenKind::Text) || (token.kind == TokenKind::Cdata)) {
            if (!indented) {
                result += token.text;
            }

            continue;
        }

        if (token.kind == TokenKind::End) {
            open.pop_back();

            if (indented) {
                newLine(open.size());
            }
        }
        else if (indented) {
            newLine(open.size());
        }

        result += token.text;

        if (token.kind == TokenKind::Start) {
            const auto& element = elements[started++];
            const bool frozen = !indented || element.content || element.preserve;
            open.push_back(frozen ? State::Frozen : element.children ? State::Indented : State::Untouched);
        }
    }

    return result + lineEnd;
}
}

base::Result<std::string> format(const Source& source, const std::string& indent) {
    auto decoded = source.utf8 ? base::Result<Decoded>(Decoded{source.bytes, {}}) : decode(source.bytes);

    if (!decoded) {
        return base::Error{displayName(source) + ": " + decoded.error()};
    }

    const Source text{std::move(decoded->text), source.path, true};
    Collector collector(text);
    Loader loader({}, collector);

    if (!parse(text, loader)) {
        return base::Error{firstError(collector.diagnostics)};
    }

    return encode(reindent(text.bytes, indent), decoded->encoding);
}
} // namespace qxe::xml
