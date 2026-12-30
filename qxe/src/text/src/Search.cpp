#include <qxe/text/Search.hpp>
#include <pcre2.h>
#include <algorithm>
#include <array>

namespace qxe::text {
namespace {
template <auto Free>
struct Freed {
    template <typename T>
    void operator()(T* pointer) const {
        Free(pointer);
    }
};

using CodePtr = std::unique_ptr<pcre2_code, Freed<pcre2_code_free>>;
using CompileContext = std::unique_ptr<pcre2_compile_context, Freed<pcre2_compile_context_free>>;
using MatchContext = std::unique_ptr<pcre2_match_context, Freed<pcre2_match_context_free>>;
using MatchData = std::unique_ptr<pcre2_match_data, Freed<pcre2_match_data_free>>;
using JitStack = std::unique_ptr<pcre2_jit_stack, Freed<pcre2_jit_stack_free>>;

// How many places to try before looking at the clock.
constexpr std::size_t stride = 1024;
constexpr std::uint32_t mostSteps = 1'000'000;

PCRE2_SPTR units(std::string_view text) {
    // An empty view may have no address, which PCRE2 rejects.
    return reinterpret_cast<PCRE2_SPTR>(text.data() ? text.data() : "");
}

std::string message(int code) {
    std::array<PCRE2_UCHAR, 256> buffer{};
    pcre2_get_error_message(code, buffer.data(), buffer.size());
    return reinterpret_cast<const char*>(buffer.data());
}

base::Error tooSlow() {
    return {"This pattern takes too long here"};
}

base::Result<std::shared_ptr<pcre2_code>> build(const std::string& pattern, bool matchCase) {
    const CompileContext context(pcre2_compile_context_create(nullptr));
    pcre2_set_newline(context.get(), PCRE2_NEWLINE_ANYCRLF);
    const auto options = PCRE2_UTF | PCRE2_UCP | PCRE2_MULTILINE | PCRE2_USE_OFFSET_LIMIT |
                         (matchCase ? 0u : PCRE2_CASELESS);
    int error = 0;
    PCRE2_SIZE offset = 0;
    CodePtr code(pcre2_compile(units(pattern), pattern.size(), options, &error, &offset, context.get()));

    if (!code) {
        // Count characters, not bytes.
        const auto before = std::count_if(pattern.begin(), pattern.begin() + std::ptrdiff_t(offset),
                                          [](char c) { return (c & 0xC0) != 0x80; });
        return base::Error{message(error) + " (after " + std::to_string(before) + " characters)"};
    }

    // Only a matter of speed, so it may fail.
    pcre2_jit_compile(code.get(), PCRE2_JIT_COMPLETE);
    return std::shared_ptr<pcre2_code>(std::move(code));
}

// A new line should look like the others in the text.
std::string withLineEnds(std::string_view with, std::string_view text) {
    const auto end = text.find_first_of("\r\n");
    const bool windows = (end != text.npos) && (text.substr(end, 2) == "\r\n");
    std::string result;

    for (std::size_t i = 0; i < with.size(); ++i) {
        if ((with[i] != '\\') || (i + 1 == with.size())) {
            result += with[i];
        }
        else {
            ++i;
            result += (windows && (with[i] == 'n')) ? "\\r\\n" : std::string{'\\', with[i]};
        }
    }

    return result;
}
}

struct Search::Code {
    std::shared_ptr<pcre2_code> pattern;

    // Calls found(match, data, context) for each match until it gives false.
    template <typename Found>
    std::optional<base::Error> scan(std::string_view text, std::chrono::milliseconds limit, Found found) const {
        const MatchData data(pcre2_match_data_create_from_pattern(pattern.get(), nullptr));
        const MatchContext context(pcre2_match_context_create(nullptr));
        const JitStack stack(pcre2_jit_stack_create(32 * 1024, 4 * 1024 * 1024, nullptr));
        pcre2_set_match_limit(context.get(), mostSteps);
        pcre2_jit_stack_assign(context.get(), nullptr, stack.get());

        const auto deadline = std::chrono::steady_clock::now() + limit;
        PCRE2_SIZE start = 0;
        std::uint32_t options = 0;
        // Checking the whole text once is enough.
        std::uint32_t checked = 0;

        while (true) {
            const auto last = std::min(start + stride, text.size());
            pcre2_set_offset_limit(context.get(), last);
            const int result = pcre2_match(pattern.get(), units(text), text.size(), start, options | checked,
                                           data.get(), context.get());

            if ((result == PCRE2_ERROR_MATCHLIMIT) || (result == PCRE2_ERROR_JIT_STACKLIMIT) ||
                (result == PCRE2_ERROR_HEAPLIMIT) || (std::chrono::steady_clock::now() > deadline)) {
                return tooSlow();
            }

            if ((result < 0) && (result != PCRE2_ERROR_NOMATCH)) {
                return base::Error{message(result)};
            }

            checked = PCRE2_NO_UTF_CHECK;

            if (result == PCRE2_ERROR_NOMATCH) {
                if (last == text.size()) {
                    return {};
                }

                // The next place to try is after "last", at a whole character.
                start = last + 1;

                while ((start < text.size()) && ((text[start] & 0xC0) == 0x80)) {
                    ++start;
                }

                options = 0;
                continue;
            }

            const auto* ends = pcre2_get_ovector_pointer(data.get());

            if (!found(Match{ends[0], ends[1]}, data.get(), context.get(), start, options | checked)) {
                return {};
            }

            // This knows how to get past an empty match.
            if (!pcre2_next_match(data.get(), &start, &options)) {
                return {};
            }
        }
    }
};

std::string Search::quote(std::string_view text) {
    std::string result;

    for (const char c : text) {
        const bool plain = ((c >= '0') && (c <= '9')) || ((c >= 'A') && (c <= 'Z')) || ((c >= 'a') && (c <= 'z')) ||
                           (c == '_') || ((c & 0x80) != 0);

        if (!plain) {
            result += '\\';
        }

        result += c;
    }

    return result;
}

base::Result<Search> Search::compile(std::string_view pattern, const SearchOptions& options) {
    const auto own = options.regex ? std::string(pattern) : quote(pattern);
    auto code = build(own, options.matchCase);

    // By now any mistake has been reported where the user made it.
    if (code && options.wholeWords) {
        // Unlike \b, this also suits text that begins with a "<". The line
        // break ends a comment, if the pattern allows those.
        code = build("(?<!\\w)(?:" + own + (options.regex ? "\n" : "") + ")(?!\\w)", options.matchCase);
    }

    if (!code) {
        return base::Error{code.error()};
    }

    return Search(std::make_shared<const Code>(Code{*code}), options.regex);
}

base::Result<std::vector<Match>> Search::all(std::string_view text) const {
    std::vector<Match> matches;
    auto error = code_->scan(text, limit_, [&](Match match, auto&&...) {
        matches.push_back(match);
        return true;
    });

    if (error) {
        return *error;
    }

    return matches;
}

struct Search::Changes {
    const Search& search;
    std::string_view text;
    std::string wanted;
    std::uint32_t syntax;
    std::string buffer = std::string(256, '\0');
    int failure = 0;

    Changes(const Search& owner, std::string_view all, std::string_view with)
        : search(owner), text(all), wanted(owner.regex_ ? withLineEnds(with, all) : std::string(with)),
          syntax(owner.regex_ ? (PCRE2_SUBSTITUTE_EXTENDED | PCRE2_SUBSTITUTE_UNSET_EMPTY)
                              : PCRE2_SUBSTITUTE_LITERAL) {}

    // The new text for the match that was just found. Empty if that fails.
    std::optional<std::string_view> make(pcre2_match_data* data, pcre2_match_context* context, std::size_t start,
                                         std::uint32_t options) {
        while (true) {
            PCRE2_SIZE size = buffer.size();
            const int code = pcre2_substitute(
                search.code_->pattern.get(), units(text), text.size(), start,
                options | syntax | PCRE2_SUBSTITUTE_MATCHED | PCRE2_SUBSTITUTE_REPLACEMENT_ONLY |
                    PCRE2_SUBSTITUTE_OVERFLOW_LENGTH,
                data, context, units(wanted), wanted.size(), reinterpret_cast<PCRE2_UCHAR*>(buffer.data()), &size);

            if (code == PCRE2_ERROR_NOMEMORY) {
                buffer.resize(size);
                continue;
            }

            if (code < 0) {
                failure = code;
                return {};
            }

            return std::string_view(buffer).substr(0, size);
        }
    }

    [[nodiscard]] base::Error error() const { return {"In the new text: " + message(failure)}; }
};

base::Result<Replacement> Search::replace(std::string_view text, std::string_view with,
                                          std::optional<Match> only) const {
    Changes changes(*this, text, with);
    Replacement result;

    auto error = code_->scan(text, limit_, [&](Match match, pcre2_match_data* data, pcre2_match_context* context,
                                               std::size_t start, std::uint32_t options) {
        if (only && (match != *only)) {
            // They come in order.
            return match.from <= only->from;
        }

        const auto made = changes.make(data, context, start, options);

        if (!made) {
            return false;
        }

        if (result.count == 0) {
            result.replaced.from = match.from;
        }
        else {
            result.text += text.substr(result.replaced.to, match.from - result.replaced.to);
        }

        result.text += *made;
        result.replaced.to = match.to;
        ++result.count;
        return !only;
    });

    if (error) {
        return *error;
    }

    if (changes.failure != 0) {
        return changes.error();
    }

    return result;
}

base::Result<std::vector<Replacement>> Search::each(std::string_view text, std::string_view with) const {
    Changes changes(*this, text, with);
    std::vector<Replacement> result;

    auto error = code_->scan(text, limit_, [&](Match match, pcre2_match_data* data, pcre2_match_context* context,
                                               std::size_t start, std::uint32_t options) {
        const auto made = changes.make(data, context, start, options);

        if (made) {
            result.push_back({match, std::string(*made), 1});
        }

        return made.has_value();
    });

    if (error) {
        return *error;
    }

    if (changes.failure != 0) {
        return changes.error();
    }

    return result;
}
} // namespace qxe::text
