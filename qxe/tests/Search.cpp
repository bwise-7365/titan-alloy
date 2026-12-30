#include <qxe/text/Search.hpp>
#include <gtest/gtest.h>

using namespace qxe;
using text::Match;
using text::Search;

namespace {
constexpr text::SearchOptions regex{.regex = true};

std::vector<Match> all(std::string_view pattern, std::string_view in, text::SearchOptions options = {}) {
    const auto search = Search::compile(pattern, options);
    EXPECT_TRUE(search) << search.error();
    const auto found = search->all(in);
    EXPECT_TRUE(found) << found.error();
    return *found;
}

std::string replaced(std::string_view pattern, std::string in, std::string_view with, text::SearchOptions options = {},
                     std::optional<Match> only = {}) {
    const auto result = Search::compile(pattern, options)->replace(in, with, only);
    return result ? in.replace(result->replaced.from, result->replaced.to - result->replaced.from, result->text)
                  : result.error();
}
}

TEST(Search, FindsPlainTextInAnyCase) {
    EXPECT_EQ(all("a.b", "a.b axb A.B"), (std::vector<Match>{{0, 3}, {8, 11}}));
    EXPECT_EQ(all("a.b", "a.b axb A.B", {.matchCase = true}), (std::vector<Match>{{0, 3}}));
    // "É" and "é"
    EXPECT_EQ(all("\xc3\x89", "x\xc3\xa9"), (std::vector<Match>{{1, 3}}));
    EXPECT_TRUE(all("x", "").empty());
    EXPECT_EQ(all("\\E[$^ #", "\\E[$^ #").size(), 1u);
}

TEST(Search, KnowsWholeWords) {
    const text::SearchOptions words{.wholeWords = true};
    EXPECT_EQ(all("cat", "cat concat cat\xc3\xa9 <cat>", words), (std::vector<Match>{{0, 3}, {18, 21}}));
    EXPECT_EQ(all("<b>", "<b> <b>", words).size(), 2u);
    EXPECT_EQ(all("a|b # either", "a ab b", {.wholeWords = true, .regex = true}).size(), 1u);
    EXPECT_EQ(all("(?x)a|b # either", "a ab b", {.wholeWords = true, .regex = true}).size(), 2u);
}

TEST(Search, UnderstandsLinesAndEmptyMatches) {
    EXPECT_EQ(all("^", "a\r\nb\n\xc3\xa9", regex), (std::vector<Match>{{0, 0}, {3, 3}, {5, 5}}));
    EXPECT_EQ(all("$", "a\r\nb", regex), (std::vector<Match>{{1, 1}, {4, 4}}));
    EXPECT_EQ(all("x*", "ax\xc3\xa9", regex), (std::vector<Match>{{0, 0}, {1, 2}, {2, 2}, {4, 4}}));
    EXPECT_EQ(all("a\\Rb", "a\r\nb a\nb", regex).size(), 2u);
    EXPECT_EQ(all("(?<=a)b", "ab b", regex), (std::vector<Match>{{1, 2}}));
}

TEST(Search, MissesNothingInLongText) {
    // Wider than one stride, with characters that lie across its end.
    for (std::size_t before = 1015; before < 1035; ++before) {
        std::string text;

        while (text.size() < before) {
            text += "\xe6\x97\xa5";
        }

        const auto at = text.size();
        text += "needle" + std::string(5000, 'x') + "needle";
        EXPECT_EQ(all("needle", text), (std::vector<Match>{{at, at + 6}, {text.size() - 6, text.size()}}));
        EXPECT_EQ(all("(?s)needle.*needle", text, regex), (std::vector<Match>{{at, text.size()}}));
    }

    std::string lines;

    for (int i = 0; i < 100'000; ++i) {
        lines += "<a>text</a>\n";
    }

    EXPECT_EQ(all("text", lines).size(), 100'000u);
    EXPECT_EQ(all("^", lines, regex).size(), 100'000u);
}

TEST(Search, ReportsBadPatternsAndSlowOnes) {
    const auto bad = Search::compile("\xc3\xa9(", regex);
    ASSERT_FALSE(bad);
    EXPECT_NE(bad.error().find("after 2 characters"), std::string::npos) << bad.error();
    EXPECT_FALSE(Search::compile("a)|(b", {.wholeWords = true, .regex = true}));

    const auto slow = Search::compile("(a+)+$", regex)->all(std::string(5000, 'a') + "b");
    ASSERT_FALSE(slow);
    EXPECT_NE(slow.error().find("too long"), std::string::npos);

    auto hurried = *Search::compile("x", regex);
    hurried.setTimeLimit(std::chrono::milliseconds(-1));
    EXPECT_FALSE(hurried.all("abc"));
    EXPECT_FALSE(Search::compile("a", {})->all("a\xff"));
}

TEST(Search, Replaces) {
    EXPECT_EQ(replaced("b", "abcb!", "$1\\n"), "a$1\\nc$1\\n!");
    EXPECT_EQ(replaced("(\\w+)=(?<v>\\w+)", "a=1 b=2", "${v}=$1", regex), "1=a 2=b");
    EXPECT_EQ(replaced("(a)|(b)", "ab", "[$1$2]", regex), "[a][b]");
    EXPECT_EQ(replaced(", ", "a, b\r\n", ",\\n", regex), "a,\r\nb\r\n");
    EXPECT_EQ(replaced(", ", "a, b\n", ",\\n\\t", regex), "a,\n\tb\n");
    EXPECT_EQ(replaced("^", "a\nb", "  ", regex), "  a\n  b");
    EXPECT_EQ(replaced("a", "aba", "", {}), "b");
    EXPECT_EQ(replaced("a", "aba", std::string(1000, 'z'), {}).size(), 2001u);
    EXPECT_NE(replaced("a", "a", "${", regex).find("new text"), std::string::npos);
    EXPECT_EQ(Search::compile("z", {})->replace("abc", "y")->count, 0u);
}

TEST(Search, ReplacesOne) {
    EXPECT_EQ(replaced("(a)", "aaa", "<$1>", regex, Match{1, 2}), "a<a>a");
    // What comes before the match counts.
    EXPECT_EQ(replaced("(?<=b)a", "a ba ba", "c", regex, Match{6, 7}), "a ba bc");
    EXPECT_EQ(Search::compile("a", {})->replace("aba", "c", Match{1, 2})->count, 0u);
}
