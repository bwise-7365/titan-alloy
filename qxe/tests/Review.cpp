#include "TempDir.hpp"
#include <qxe/app/Review.hpp>
#include <qxe/xml/Prose.hpp>

using namespace qxe;

namespace {
const std::string dictionary = QXE_DICTIONARY;

// Each remark as "found>replacement ", or "found " without one. The place is
// checked by taking the same part out of the document.
std::string summary(const app::Review& review) {
    std::string result;

    for (const auto& each : review.remarks) {
        result += each.found + (each.replacement ? '>' + *each.replacement : "") + '|';
    }

    for (const auto& each : review.problems) {
        result += "problem: " + each;
    }

    return result;
}

std::string rule(const std::string& find, const std::string& replace, const std::string& options = {}) {
    return "<rule><report>r</report><regex><find>" + find + "</find><replace " + options + ">" + replace +
           "</replace></regex></rule>";
}

class Review : public testing::Test {
protected:
    std::string style(const std::string& rules, std::string_view text) {
        const auto loaded = app::StyleRules::load(dir.write("r.xml", "<ruleset><title>T</title>" + rules + "</ruleset>"));
        return loaded ? summary(loaded->check(text)) : loaded.error();
    }

    std::string spell(std::string_view text) {
        const auto loaded = app::Spelling::load(base::pathFromUtf8(dictionary));
        return loaded ? summary((*loaded)->check(text)) : loaded.error();
    }

    TempDir dir;
};
}

TEST(Prose, LeavesOutMarkupAndFindsPlacesAgain) {
    const std::string text = "<?xml version='1.0'?><!-- no --><a t='no'>\n  <b>R&amp;D</b>x&#233;&eacute;y<c/>"
                             "<![CDATA[no]]>\n</a>";
    const auto prose = xml::prose(text);
    const std::string gap(xml::gapMark);
    EXPECT_EQ(prose.text, "R&D" + gap + "x\xc3\xa9" + std::string(xml::unknownMark) + "y" + gap);

    auto source = [&](const std::string& part) {
        const auto at = prose.text.find(part);
        const auto [from, to] = prose.source({at, at + part.size()});
        return text.substr(from, to - from);
    };
    EXPECT_EQ(source("R&D"), "R&amp;D");
    EXPECT_EQ(source("&"), "&amp;");
    EXPECT_EQ(source("D"), "D");
    EXPECT_EQ(source("x\xc3\xa9"), "x&#233;");
    EXPECT_EQ(source("y"), "y");
}

TEST(Prose, CanLeaveOutOtherLanguages) {
    const auto text = "<a xml:lang='en-GB'>one<b xml:lang='fr'>deux<i>trois</i></b>two</a>";
    EXPECT_EQ(xml::prose(text, "en_US").text, "one" + std::string(xml::gapMark) + "two" + std::string(xml::gapMark));
    EXPECT_NE(xml::prose(text).text.find("trois"), std::string::npos);
}

TEST(Prose, CopesWithBrokenText) {
    for (const auto* text : {"", "<", "a & b", "&;", "&#0;", "&#xD800;", "&#99999999999999;", "</a>x</b>", "<a>x<b"}) {
        const auto prose = xml::prose(text);
        const auto all = prose.source({0, prose.text.size()});
        EXPECT_LE(all.from, all.to) << text;
    }

    EXPECT_EQ(xml::prose("a & b").text, "a & b");
    EXPECT_EQ(xml::escapeText("a<b & c"), "a&lt;b &amp; c");
}

TEST_F(Review, AppliesRulesToTheTextOnly) {
    EXPECT_EQ(style(rule("colour", "color"), "<colour colour='colour'>my colour<!-- colour --></colour>"),
              "colour>color|");
    // A match cannot reach across a tag or an unknown entity.
    EXPECT_EQ(style(rule("a.b", ""), "<t>a<i/>b a&x;b a-b</t>"), "a-b|");
}

TEST_F(Review, UnderstandsReplacementsInTheOldSyntax) {
    EXPECT_EQ(style(rule("(a)(b)", "\\2$1\\1"), "<t>ab</t>"), "ab>b$1a|");
    EXPECT_EQ(style(rule("(a)|b", "[\\1]"), "<t>b</t>"), "b>[]|");
    EXPECT_EQ(style(rule("ab", "c\\d"), "<t>ab</t>"), "ab>c\\d|");
}

TEST_F(Review, KeepsCapitalsOnRequest) {
    const auto text = "<t>aeon Aeon AEON</t>";
    EXPECT_EQ(style(rule("a(eon)", "eon", "adjustcase='true'"), text), "aeon>eon|Aeon>Eon|AEON>EON|");
    EXPECT_EQ(style(rule("a(eon)", "eon"), text), "aeon>eon|Aeon>eon|AEON>eon|");
    // What a rule would leave as it is needs no remark.
    EXPECT_EQ(style(rule("eon", "eon"), "<t>eon Eon</t>"), "Eon>eon|");
}

TEST_F(Review, IncludesOtherRuleFiles) {
    dir.write("One_two.xml", "<ruleset><title>1</title><exclude>c.xml</exclude><include>main.xml</include>"
                             "<include>c.xml</include><include>gone.xml</include>" + rule("one", "1") + "</ruleset>");
    dir.write("c.xml", "<ruleset><title>c</title>" + rule("two", "2") + "</ruleset>");
    const auto rules = app::StyleRules::load(
        dir.write("main.xml", "<ruleset><title>Main</title><include>One two.xml</include>" + rule("(", "") + "</ruleset>"));
    ASSERT_TRUE(rules) << rules.error();
    EXPECT_EQ(rules->title(), "Main");
    EXPECT_EQ(rules->size(), 1u);
    const auto review = rules->check("<t>one two</t>");
    ASSERT_EQ(review.remarks.size(), 1u);
    ASSERT_EQ(review.problems.size(), 2u);
    EXPECT_NE(review.problems[0].find("main.xml"), std::string::npos);
    EXPECT_NE(review.problems[1].find("gone.xml"), std::string::npos);

    EXPECT_FALSE(app::StyleRules::load(dir.path() / "none.xml"));
    EXPECT_FALSE(app::StyleRules::load(dir.write("bad.xml", "<a/>")));
}

TEST_F(Review, OwnRuleFileWorks) {
    const auto rules = app::StyleRules::load(base::pathFromUtf8(QXE_RULES));
    ASSERT_TRUE(rules) << rules.error();
    EXPECT_EQ(summary(rules->check("<t>This is is it , or not,yes.  Two  gaps - and a well-known 3.5, .5 ... ?\?</t>")),
              "is is>is| ,>,|,y>, y|  > |  > | - >\xe2\x80\x94|??|");
    EXPECT_EQ(summary(rules->check("<t>Nothing wrong here: \"really\", at 10:30, e.g. this.</t>")), "");
}

TEST_F(Review, FindsMisspelledWords) {
    EXPECT_EQ(spell("<speling>The speling of a wrod, isn't it? It isn\xe2\x80\x99t.</speling>"), "speling|wrod|");
    EXPECT_EQ(spell("<t>See http://exampel.org/wrod or me@exampel.org, x86 and B2B.</t>"), "");
    EXPECT_EQ(spell("<t>word<b xml:lang='de'>Rechtschreibung</b></t>"), "");
    // An unknown reference may be any letter.
    EXPECT_EQ(spell("<t>caf&eacute;s</t>"), "");
}

TEST_F(Review, JoinsWordsThatTagsDivide) {
    EXPECT_EQ(spell("<t><b>E</b>lephant and un<i>believ</i>able</t>"), "");
    EXPECT_EQ(spell("<t><b>good</b><b>wrod</b><b>good</b></t>"), "wrod|");
}

TEST_F(Review, SuggestsAndLearnsWords) {
    const auto spelling = app::Spelling::load(base::pathFromUtf8(dictionary));
    ASSERT_TRUE(spelling) << spelling.error();
    const auto words = (*spelling)->suggest("speling");
    EXPECT_NE(std::ranges::find(words, "spelling"), words.end());
    EXPECT_EQ((*spelling)->check("<t>Knuthian</t>").remarks.size(), 1u);
    (*spelling)->add("Knuthian");
    EXPECT_TRUE((*spelling)->check("<t>Knuthian</t>").remarks.empty());
}

TEST_F(Review, ReadsDictionariesInOtherEncodingsAndFolders) {
    // The folder of this test has a name that no code page can write.
    dir.write("fr_FR.aff", "SET ISO8859-1\n");
    const auto path = dir.write("fr_FR.dic", "2\n\xe9t\xe9\nl'an\n");
    dir.write("alone.dic", "1\nx\n");
    const auto found = app::dictionariesIn({dir.path(), dir.path() / "none"});
    ASSERT_EQ(found.size(), 1u);
    EXPECT_EQ(found.at("fr_FR"), path);
    const auto spelling = app::Spelling::load(path);
    ASSERT_TRUE(spelling) << spelling.error();
    EXPECT_EQ(summary((*spelling)->check("<t>\xc3\xa9t\xc3\xa9 et l\xe2\x80\x99""an</t>")), "et|");
    EXPECT_FALSE(app::Spelling::load(dir.path() / "alone.dic"));
}

TEST_F(Review, SaysWhereAndStopsOnRequest) {
    const std::string text = "<t>\n\xc3\xa9 wrod</t>";
    const auto spelling = app::Spelling::load(base::pathFromUtf8(dictionary));
    ASSERT_TRUE(spelling);
    const auto found = app::toDiagnostics((*spelling)->check(text), text, "f");
    ASSERT_FALSE(found.empty());
    EXPECT_EQ(found.back().position, (base::Position{2, 3}));

    std::stop_source stop;
    stop.request_stop();
    EXPECT_TRUE((*spelling)->check(text, stop.get_token()).remarks.empty());
}
