#include <qxe/xml/Lock.hpp>
#include <gtest/gtest.h>
#include <array>

using namespace qxe::xml;

namespace {
// The place or range is marked with one or two bars.
struct Marked {
    std::string text;
    Range range;
};

Marked marked(std::string text) {
    const auto from = text.find('|');
    text.erase(from, 1);
    const auto to = text.find('|');

    if (to == text.npos) {
        return {text, {from, from}};
    }

    text.erase(to, 1);
    return {text, {from, to}};
}

std::string done(const std::string& text, const std::optional<Edit>& edit) {
    if (!edit) {
        return "refused";
    }

    auto result = text;
    result.replace(edit->replaced.from, edit->replaced.to - edit->replaced.from, edit->text);
    EXPECT_TRUE(sameMarkup(text, result)) << result;
    return result.insert(edit->selection.to, "|");
}

std::string replaced(const std::string& example, const std::string& replacement) {
    const auto [text, range] = marked(example);
    return done(text, replaceText(text, range, replacement));
}

std::string before(const std::string& example) {
    const auto [text, range] = marked(example);
    return done(text, deleteBefore(text, range.from));
}

std::string after(const std::string& example) {
    const auto [text, range] = marked(example);
    return done(text, deleteAfter(text, range.from));
}

std::string place(const std::string& example) {
    const auto [text, range] = marked(example);
    return std::string(text).insert(textPlace(text, range.from), "|");
}
}

TEST(Lock, ComparesOnlyMarkup) {
    EXPECT_TRUE(sameMarkup("<a>x<b/>y</a>", "<a><b/>other &amp; more</a>\n"));
    EXPECT_FALSE(sameMarkup("<a>x</a>", "<a>x</a><b/>"));
    EXPECT_FALSE(sameMarkup("<a>x</a><b/>", "<a>x</a>"));
    EXPECT_FALSE(sameMarkup("<a x='1'/>", "<a x='2'/>"));
    EXPECT_FALSE(sameMarkup("<a><!--1--></a>", "<a><!--2--></a>"));
    EXPECT_FALSE(sameMarkup("<a><![CDATA[1]]></a>", "<a><![CDATA[2]]></a>"));
    EXPECT_TRUE(sameMarkup("", "text"));
}

TEST(Lock, ReplacesTextAndKeepsTags) {
    EXPECT_EQ(replaced("<a>o|e</a>", "n"), "<a>on|e</a>");
    EXPECT_EQ(replaced("<a>|</a>", "n"), "<a>n|</a>");
    EXPECT_EQ(replaced("<a>|one|</a>", "two"), "<a>two|</a>");
    EXPECT_EQ(replaced("<a>o|ne <b>two</b> th|ree</a>", "X"), "<a>oX|<b></b>ree</a>");
    // The range starts or ends in a tag.
    EXPECT_EQ(replaced("<a>one<|b>two|</b></a>", "X"), "<a>one<b>X|</b></a>");
    EXPECT_EQ(replaced("<a>|one<|b>two</b></a>", ""), "<a>|<b>two</b></a>");
    // Layout stays.
    EXPECT_EQ(replaced("<a>\n  <b>|x</b>\n  <b>y|</b>\n</a>", ""), "<a>\n  <b>|</b>\n  <b></b>\n</a>");
    EXPECT_EQ(replaced("<a>one|\n|two</a>", ""), "<a>one|two</a>");
    EXPECT_EQ(replaced("<a>x|&am|p;y</a>", ""), "<a>x|y</a>");
    EXPECT_EQ(replaced("<a>x&a|mp;y|</a>", ""), "<a>x|</a>");

    EXPECT_EQ(replaced("<a|>one</a>", "n"), "refused");
    EXPECT_EQ(replaced("<a |x=''|>one</a>", ""), "refused");
    EXPECT_EQ(replaced("<a>one<!-- |two --></a>", "n"), "refused");
    EXPECT_EQ(replaced("<a>&a|mp;</a>", "n"), "refused");
}

TEST(Lock, DeletesCharactersBesideTags) {
    EXPECT_EQ(before("<a>one|</a>"), "<a>on|</a>");
    EXPECT_EQ(before("<a>one<b>|two</b></a>"), "<a>on|<b>two</b></a>");
    EXPECT_EQ(before("<a>caf\xC3\xA9|</a>"), "<a>caf|</a>");
    EXPECT_EQ(before("<a>one\r\n|</a>"), "<a>one|</a>");
    EXPECT_EQ(before("<a>R&amp;|D</a>"), "<a>R|D</a>");
    EXPECT_EQ(before("<a>R&am|p;D</a>"), "<a>R|D</a>");
    EXPECT_EQ(before("<a>a & b;|</a>"), "<a>a & b|</a>");
    EXPECT_EQ(before("<a>|one</a>"), "refused");
    EXPECT_EQ(before("x<a|>one</a>"), "refused");

    EXPECT_EQ(after("<a>|one</a>"), "<a>|ne</a>");
    EXPECT_EQ(after("<a>one|<b>two</b></a>"), "<a>one<b>|wo</b></a>");
    EXPECT_EQ(after("<a>|\xC3\xA9t</a>"), "<a>|t</a>");
    EXPECT_EQ(after("<a>|\r\none</a>"), "<a>|one</a>");
    EXPECT_EQ(after("<a>R|&#38;D</a>"), "<a>R|D</a>");
    EXPECT_EQ(after("<a>one|</a>"), "refused");
    EXPECT_EQ(after("<a|>one</a>"), "refused");
}

TEST(Lock, FindsThePlaceBesideTheWords) {
    EXPECT_EQ(place("<a>\n  |<p>One</p>\n</a>"), "<a>\n  <p>|One</p>\n</a>");
    EXPECT_EQ(place("<a>\n  <p>One</p>|\n</a>"), "<a>\n  <p>One|</p>\n</a>");
    EXPECT_EQ(place("<a>\n  <p>One<b>two</b></p>|\n</a>"), "<a>\n  <p>One<b>two|</b></p>\n</a>");
    EXPECT_EQ(place("<a>\n  <p></p>|\n</a>"), "<a>\n  <p>|</p>\n</a>");
    EXPECT_EQ(place("<p>O|ne</p>"), "<p>O|ne</p>");
    // Both are beside words, so take it literally.
    EXPECT_EQ(place("<p>one|<b>two</b></p>"), "<p>one|<b>two</b></p>");
    EXPECT_EQ(place("<p>one<b>|two</b></p>"), "<p>one<b>|two</b></p>");
    EXPECT_EQ(place("|"), "|");
    EXPECT_EQ(place("<p>one</|p>"), "<p>one|</p>");
}

TEST(Lock, HandlesWhatIsCopiedAndPasted) {
    const auto [text, range] = marked("<a>o|ne <b x='1'>R&amp;D</b> t|wo</a>");
    EXPECT_EQ(withoutMarkup(text, range), "ne R&amp;D t");
    EXPECT_EQ(escapeAroundReferences("R&amp;D & <b> &#38; &;"), "R&amp;D &amp; &lt;b> &#38; &amp;;");
}

// Every place and range in documents with mistakes, too.
TEST(Lock, NeverChangesMarkup) {
    for (const std::string text :
         {"<?xml version='1.0'?><!DOCTYPE a [<!ENTITY e 'x'>]>\n<a b='&lt;'>x&e;y<!-- c -->z<![CDATA[&d;]]></a>\n",
          "<a>1 & 2; <b>\r\n</a", "a < b <c>&x</c>"}) {
        for (std::size_t from = 0; from <= text.size(); ++from) {
            for (const auto& edit : {deleteBefore(text, from), deleteAfter(text, from)}) {
                done(text, edit);
            }

            for (std::size_t to = from + 1; to <= text.size(); ++to) {
                done(text, replaceText(text, {from, to}, ""));
            }
        }
    }
}
