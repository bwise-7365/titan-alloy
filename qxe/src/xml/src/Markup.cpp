#include "Markup.hpp"
#include <algorithm>

namespace qxe::xml {
bool Splitter::next(Token& token) {
    if (at_ >= text_.size()) {
        return false;
    }

    const auto start = at_;
    const auto kind = advance();
    token = {kind, start, text_.substr(start, at_ - start)};
    return true;
}

void Splitter::past(std::string_view end) {
    const auto found = text_.find(end, at_);
    at_ = (found == text_.npos) ? text_.size() : found + end.size();
}

TokenKind Splitter::advance() {
    if (text_[at_] != '<') {
        at_ = std::min(text_.find('<', at_), text_.size());
        return TokenKind::Text;
    }

    if (here("<!--")) {
        at_ += 4;
        past("-->");
        return TokenKind::Other;
    }

    if (here("<![CDATA[")) {
        past("]]>");
        return TokenKind::Cdata;
    }

    if (here("<?")) {
        past("?>");
        return TokenKind::Other;
    }

    if (here("<!")) {
        pastDoctype();
        return TokenKind::Other;
    }

    const auto start = at_;

    if (!pastTag()) {
        // It opens nothing.
        return TokenKind::Other;
    }

    const auto tag = text_.substr(start, at_ - start);

    return tag.starts_with("</") ? TokenKind::End : tag.ends_with("/>") ? TokenKind::Empty : TokenKind::Start;
}

bool Splitter::pastTag() {
    char quote = 0;
    ++at_;

    for (; at_ < text_.size(); ++at_) {
        const char ch = text_[at_];

        if (ch == '<') {
            // Not allowed even in quotes, so the tag must be unfinished.
            return false;
        }

        if (quote != 0) {
            quote = (ch == quote) ? '\0' : quote;
        }
        else if ((ch == '"') || (ch == '\'')) {
            quote = ch;
        }
        else if (ch == '>') {
            ++at_;
            return true;
        }
    }

    return false;
}

void Splitter::pastDoctype() {
    int depth = 0;

    while (at_ < text_.size()) {
        // Quotes mean nothing inside these two.
        if (here("<!--")) {
            at_ += 4;
            past("-->");
            continue;
        }

        if (here("<?")) {
            past("?>");
            continue;
        }

        const char ch = text_[at_++];

        if ((ch == '"') || (ch == '\'')) {
            past({&ch, 1});
        }
        else if (ch == '<') {
            ++depth;
        }
        else if ((ch == '>') && (--depth == 0)) {
            return;
        }
    }
}

std::vector<Token> split(std::string_view text) {
    std::vector<Token> tokens;
    Splitter splitter(text);

    for (Token token{}; splitter.next(token);) {
        tokens.push_back(token);
    }

    return tokens;
}

std::string_view tagName(std::string_view tag) {
    tag.remove_prefix(tag.starts_with("</") ? 2 : 1);
    return tag.substr(0, tag.find_first_of(" \t\r\n/>"));
}

std::vector<std::pair<std::string_view, std::string_view>> attributes(std::string_view tag) {
    std::vector<std::pair<std::string_view, std::string_view>> found;
    auto at = tag.find_first_of(blanks);

    while (at < tag.size()) {
        const auto name = tag.find_first_not_of(blanks, at);
        const auto equals = tag.find('=', at);
        const auto open = tag.find_first_of("\"'", at);

        if ((name == tag.npos) || (equals == tag.npos) || (open == tag.npos) || (equals < name) || (open < equals)) {
            break;
        }

        const auto close = tag.find(tag[open], open + 1);

        if (close == tag.npos) {
            break;
        }

        auto text = tag.substr(name, equals - name);
        text = text.substr(0, text.find_last_not_of(blanks) + 1);
        found.emplace_back(text, tag.substr(open + 1, close - open - 1));
        at = close + 1;
    }

    return found;
}

void declare(Prefixes& prefixes, std::string_view tag) {
    if (tag.find("xmlns") == tag.npos) {
        return;
    }

    for (const auto& [name, value] : attributes(tag)) {
        if (name == "xmlns") {
            prefixes[""] = value;
        }
        else if (name.starts_with("xmlns:")) {
            prefixes[std::string(name.substr(6))] = value;
        }
    }
}
} // namespace qxe::xml
