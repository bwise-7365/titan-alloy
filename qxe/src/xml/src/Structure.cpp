#include <qxe/xml/Structure.hpp>
#include "Markup.hpp"
#include <algorithm>

namespace qxe::xml {
namespace {
constexpr std::size_t longestHint = 60;

// The first words, on one line.
std::string beginning(std::string_view text) {
    std::string result;

    for (const char ch : text) {
        const bool blank = blanks.find(ch) != blanks.npos;

        // Between characters, not within one.
        if ((result.size() >= longestHint) && ((static_cast<unsigned char>(ch) & 0xc0) != 0x80)) {
            return result + "\xe2\x80\xa6";
        }

        if (!blank) {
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

std::string identity(std::string_view tag) {
    const auto all = attributes(tag);

    for (const auto* name : {"xml:id", "id", "name", "key"}) {
        const auto found = std::ranges::find(all, name, [](const auto& each) { return each.first; });

        if ((found != all.end()) && !isBlank(found->second)) {
            return beginning(found->second);
        }
    }

    return {};
}
}

std::vector<Element> structure(std::string_view text) {
    std::vector<Element> elements;
    std::vector<int> open;
    Splitter splitter(text);
    auto closeAt = [&](std::size_t position) {
        elements[std::size_t(open.back())].to = position;
        open.pop_back();
    };

    for (Token token{}; splitter.next(token);) {
        if ((token.kind == TokenKind::Start) || (token.kind == TokenKind::Empty)) {
            elements.push_back({std::string(tagName(token.text)), identity(token.text), token.from, token.to(),
                                open.empty() ? -1 : open.back()});

            if (token.kind == TokenKind::Start) {
                open.push_back(int(elements.size()) - 1);
            }
        }
        else if (token.kind == TokenKind::End) {
            const auto name = tagName(token.text);
            const auto match = std::find_if(open.rbegin(), open.rend(), [&](int each) {
                return elements[std::size_t(each)].tag == name;
            });

            // An end tag without a start closes nothing.
            if (match != open.rend()) {
                for (auto unclosed = match - open.rbegin(); unclosed > 0; --unclosed) {
                    closeAt(token.from);
                }

                closeAt(token.to());
            }
        }
        else if ((token.kind == TokenKind::Text) && !open.empty() && !isBlank(token.text)) {
            auto& hint = elements[std::size_t(open.back())].hint;

            if (hint.empty()) {
                hint = beginning(token.text);
            }
        }
    }

    while (!open.empty()) {
        closeAt(text.size());
    }

    return elements;
}

int elementAt(const std::vector<Element>& elements, std::size_t position) {
    const auto next = std::ranges::upper_bound(elements, position, {}, &Element::from);
    int index = int(next - elements.begin()) - 1;

    while ((index >= 0) && (elements[std::size_t(index)].to <= position)) {
        index = elements[std::size_t(index)].parent;
    }

    return index;
}

std::vector<int> follow(const std::vector<Element>& before, const std::vector<Element>& after) {
    // One edit leaves the elements before it and after it as they were.
    const auto shorter = std::min(before.size(), after.size());
    std::size_t same = 0;

    while ((same < shorter) && (before[same].tag == after[same].tag) && (before[same].parent == after[same].parent)) {
        ++same;
    }

    std::size_t last = 0;

    while ((last < shorter - same) &&
           (before[before.size() - last - 1].tag == after[after.size() - last - 1].tag)) {
        ++last;
    }

    std::vector<int> result(before.size(), -1);

    for (std::size_t i = 0; i < same; ++i) {
        result[i] = int(i);
    }

    for (std::size_t i = 1; i <= last; ++i) {
        result[before.size() - i] = int(after.size() - i);
    }

    return result;
}
} // namespace qxe::xml
