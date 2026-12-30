#include <qxe/xml/Structure.hpp>
#include <gtest/gtest.h>

using namespace qxe::xml;

namespace {
// Each element as its tag, hint and text, indented by depth.
std::string shown(const std::string& text) {
    std::string result;
    const auto elements = structure(text);

    for (const auto& each : elements) {
        for (int i = each.parent; i >= 0; i = elements[std::size_t(i)].parent) {
            result += ' ';
        }

        result += each.tag + '(' + each.hint + ") " + text.substr(each.from, each.to - each.from) + '\n';
    }

    return result;
}
}

TEST(Structure, ListsElements) {
    EXPECT_EQ(shown("<?xml version='1.0'?><!DOCTYPE a [<!ELEMENT a ANY>]><!-- <x> --><a><b id='1'/>t <c>u</c></a>"),
              "a(t) <a><b id='1'/>t <c>u</c></a>\n b(1) <b id='1'/>\n c(u) <c>u</c>\n");
    EXPECT_EQ(shown(""), "");
    EXPECT_EQ(shown("text"), "");
}

TEST(Structure, ChoosesHints) {
    EXPECT_EQ(shown("<a name='n' id=' '>t</a>"), "a(n) <a name='n' id=' '>t</a>\n");
    EXPECT_EQ(structure("<a>\n  one\n  two </a>").front().hint, "one two");
    // Cut after a whole character.
    std::string text;
    for (int i = 0; i < 50; ++i) {
        text += "\xc3\xa9";
    }
    EXPECT_EQ(structure("<a>x" + text + "</a>").front().hint, "x" + text.substr(0, 60) + "\xe2\x80\xa6");
}

TEST(Structure, ReadsBrokenText) {
    EXPECT_EQ(shown("<a><b>1<c>2</b></x></a>"), "a() <a><b>1<c>2</b></x></a>\n b(1) <b>1<c>2</b>\n  c(2) <c>2\n");
    EXPECT_EQ(shown("<a><b><"), "a() <a><b><\n b() <b><\n");
    EXPECT_EQ(shown("<a><b x='</a>"), "a() <a><b x='</a>\n");
}

TEST(Structure, FindsTheElementAtAPlace) {
    const auto elements = structure(" <a><b/>x<c>y</c></a> ");
    const std::vector<int> expected{-1, 0, 0, 0, 1, 1, 1, 1, 0, 2, 2, 2, 2, 2, 2, 2, 2, 0, 0, 0, 0, -1, -1};

    for (std::size_t i = 0; i < expected.size(); ++i) {
        EXPECT_EQ(elementAt(elements, i), expected[i]) << i;
    }

    EXPECT_EQ(elementAt({}, 0), -1);
}

TEST(Structure, FollowsElementsThroughAnEdit) {
    const auto before = structure("<a><b/><c/><d/></a>");
    EXPECT_EQ(follow(before, structure("<a><b/><x/><c/><d/></a>")), (std::vector<int>{0, 1, 3, 4}));
    EXPECT_EQ(follow(before, structure("<a><b/><d/></a>")), (std::vector<int>{0, 1, -1, 2}));
    EXPECT_EQ(follow(before, before), (std::vector<int>{0, 1, 2, 3}));
    EXPECT_EQ(follow(before, {}), (std::vector<int>{-1, -1, -1, -1}));
    EXPECT_TRUE(follow({}, before).empty());
}
