#pragma once

#include <qxe/base/Result.hpp>
#include <chrono>
#include <cstddef>
#include <memory>
#include <optional>
#include <string>
#include <string_view>
#include <vector>

namespace qxe::text {
struct SearchOptions {
    bool matchCase = false;
    bool wholeWords = false;
    // Perl syntax. "^" and "$" match at each line, and \R is any line break.
    bool regex = false;
};

// In bytes. May be empty, as for "^".
struct Match {
    std::size_t from = 0;
    std::size_t to = 0;
    bool operator==(const Match&) const = default;
};

// What to put in place of everything from the first match to the last.
struct Replacement {
    Match replaced;
    std::string text;
    std::size_t count = 0;
};

// A pattern that is ready to use. All text is UTF-8.
class Search {
public:
    static base::Result<Search> compile(std::string_view pattern, const SearchOptions& options);
    // A regular expression that finds just this text.
    static std::string quote(std::string_view text);

    // Fails if the pattern would take too long, as some do on long lines.
    [[nodiscard]] base::Result<std::vector<Match>> all(std::string_view text) const;
    // With a regular expression, the new text can use $1, ${name}, \n and \t.
    // Changes a single match if one is given. The count is 0 if there is none.
    [[nodiscard]] base::Result<Replacement> replace(std::string_view text, std::string_view with,
                                                    std::optional<Match> only = {}) const;

    // One for each match, to be used or not.
    [[nodiscard]] base::Result<std::vector<Replacement>> each(std::string_view text, std::string_view with) const;

    // For each call. The default suits a person who waits.
    void setTimeLimit(std::chrono::milliseconds limit) { limit_ = limit; }

private:
    struct Code;
    struct Changes;
    Search(std::shared_ptr<const Code> code, bool regex) : code_(std::move(code)), regex_(regex) {}

    std::shared_ptr<const Code> code_;
    bool regex_;
    std::chrono::milliseconds limit_{2000};
};
} // namespace qxe::text
