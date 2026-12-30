#pragma once

#include <map>
#include <string>
#include <string_view>
#include <utility>
#include <vector>

namespace qxe::xml {
enum class TokenKind { Text, Cdata, Start, Empty, End, Other };

struct Token {
    TokenKind kind;
    std::size_t from;
    std::string_view text;

    [[nodiscard]] std::size_t to() const { return from + text.size(); }
};

// Splits a document into tags, text and the rest. Together the tokens are the
// whole text. Text that is not well-formed gives the most likely reading.
class Splitter {
public:
    explicit Splitter(std::string_view text, std::size_t at = 0) : text_(text), at_(at) {}

    // False at the end.
    bool next(Token& token);

private:
    [[nodiscard]] bool here(std::string_view expected) const { return text_.substr(at_).starts_with(expected); }
    void past(std::string_view end);
    TokenKind advance();
    // False if the tag is never finished.
    bool pastTag();
    void pastDoctype();

    std::string_view text_;
    std::size_t at_;
};

std::vector<Token> split(std::string_view text);

constexpr std::string_view blanks = " \t\r\n";

inline bool isBlank(std::string_view text) {
    return text.find_first_not_of(blanks) == text.npos;
}

// The name in a start, empty or end tag.
std::string_view tagName(std::string_view tag);

// Attribute names and raw values, in order.
std::vector<std::pair<std::string_view, std::string_view>> attributes(std::string_view tag);

using Prefixes = std::map<std::string, std::string>;

// Adds the namespace declarations in a start tag.
void declare(Prefixes& prefixes, std::string_view tag);
} // namespace qxe::xml
