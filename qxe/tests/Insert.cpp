#include "TempDir.hpp"
#include <qxe/app/Guide.hpp>
#include <qxe/xml/Insert.hpp>
#include <qxe/xml/Vocabulary.hpp>

using namespace qxe;

namespace {
// Text with "|" at the caret, or a pair of them around the selection.
struct Marked {
    explicit Marked(std::string marked) : text(std::move(marked)) {
        range.from = text.find('|');
        text.erase(range.from, 1);
        range.to = text.find('|');

        if (range.to == text.npos) {
            range.to = range.from;
        }
        else {
            text.erase(range.to, 1);
        }
    }

    std::string text;
    xml::Range range;
};

std::string applied(const std::string& text, const std::optional<xml::Edit>& edit) {
    if (!edit) {
        return "refused";
    }

    auto result = text.substr(0, edit->replaced.from) + edit->text + text.substr(edit->replaced.to);
    result.insert(edit->selection.to, "|");

    if (edit->selection.from != edit->selection.to) {
        result.insert(edit->selection.from, "|");
    }

    return result;
}

std::string child(const std::string& marked, const xml::Suggestion& element = xml::plainElement("n")) {
    const Marked at(marked);
    return applied(at.text, xml::insertChild(at.text, at.range, element));
}

std::string sibling(const std::string& marked) {
    const Marked at(marked);
    return applied(at.text, xml::insertSibling(at.text, at.range.from, xml::plainElement("n")));
}

std::string entity(const std::string& marked) {
    const Marked at(marked);
    return applied(at.text, xml::insertEntity(at.text, at.range, "e"));
}

std::string tags(const std::vector<xml::Suggestion>& suggestions) {
    std::string result;

    for (const auto& each : suggestions) {
        result += each.startTag + each.endTag + ' ';
    }

    return result;
}

std::string children(const xml::Vocabulary& grammar, const std::string& marked) {
    const Marked at(marked);
    return tags(xml::suggestChildren({grammar}, xml::contextAt(at.text, at.range.from)));
}

std::string siblings(const xml::Vocabulary& grammar, const std::string& marked) {
    const Marked at(marked);
    return tags(xml::suggestSiblings({grammar}, xml::contextAt(at.text, at.range.from)));
}
}

TEST(Insert, PutsAChildAtTheCaretOrAroundTheSelection) {
    EXPECT_EQ(child("<a>x|y</a>"), "<a>x<n>|</n>y</a>");
    EXPECT_EQ(child("<a>|x<b/>y|</a>"), "<a><n>|x<b/>y|</n></a>");
    EXPECT_EQ(child("<a>|</a>", {"br", "<br/>", ""}), "<a><br/>|</a>");
    EXPECT_EQ(child("|"), "<n>|</n>");
    EXPECT_EQ(child("<?xml version='1.0'?>\n|"), "<?xml version='1.0'?>\n<n>|</n>");
}

TEST(Insert, RefusesToBreakMarkup) {
    for (const auto* text : {"<a b='|'/>", "<a|></a>", "<a><!--|--></a>", "<a><![CDATA[|]]></a>", "<a>&am|p;</a>",
                             "<a>|x<b>y|</b></a>", "<a><b>|x</b><b>y|</b></a>", "<a/>|", "|<a/>", "<?p |?><a/>",
                             "<a><b |</a>"}) {
        EXPECT_EQ(child(text), "refused") << text;
    }

    EXPECT_EQ(child("<a>R & D|</a>"), "<a>R & D<n>|</n></a>");
}

TEST(Insert, PutsASiblingAfterTheRightEndTag) {
    EXPECT_EQ(sibling("<a>\n  <b>|<b>x</b></b>\n</a>"), "<a>\n  <b><b>x</b></b>\n  <n>|</n>\n</a>");
    EXPECT_EQ(sibling("<a>\r\n\t<b|>x</b></a>"), "refused");
    EXPECT_EQ(sibling("<a>\r\n\t<b>|x</b></a>"), "<a>\r\n\t<b>x</b>\r\n\t<n>|</n></a>");
    EXPECT_EQ(sibling("<a>text <b>|x</b> more</a>"), "<a>text <b>x</b><n>|</n> more</a>");
    EXPECT_EQ(sibling("<a>|</a>"), "refused");
    EXPECT_EQ(sibling("<a><b>|</a>"), "refused");
}

TEST(Insert, PutsEntitiesInTextAndAttributes) {
    EXPECT_EQ(entity("<a>x|y</a>"), "<a>x&e;|y</a>");
    EXPECT_EQ(entity("<a>|xy|</a>"), "<a>&e;|</a>");
    EXPECT_EQ(entity("<a b='|'/>"), "<a b='&e;|'/>");
    EXPECT_EQ(entity("<a>|</a>"), "<a>&e;|</a>");

    for (const auto* text : {"<a |b=''/>", "<!--|--><a/>", "<a/>|", "|<a/>", "<a><![CDATA[|]]></a>", "<a>&l|t;</a>"}) {
        EXPECT_EQ(entity(text), "refused") << text;
    }
}

TEST(Insert, FindsTheContextInUnfinishedText) {
    const Marked at("<a><b><c></b><d x='1' <e>|");
    const auto context = xml::contextAt(at.text, at.range.from);
    ASSERT_EQ(context.open.size(), 2u);
    EXPECT_EQ(context.open[1].tag, "e");
    EXPECT_TRUE(context.insertable);
}

TEST(Vocabulary, ReadsDtds) {
    const TempDir dir;
    dir.write("mod.ent", "<!ELEMENT p (#PCDATA|b|x:i)*><!ENTITY nbsp '&#160;'>");
    const auto dtd = xml::vocabularyOfDtd(dir.write(
        "a.dtd", "<!ENTITY % m SYSTEM 'mod.ent'>%m;<!ELEMENT book (title, (p | img)+)><!ELEMENT title (#PCDATA)>"
                 "<!ELEMENT img EMPTY><!ATTLIST img src CDATA #REQUIRED alt CDATA #IMPLIED xml:lang CDATA #REQUIRED>"
                 "<!ELEMENT any ANY>"));
    EXPECT_EQ(children(dtd, "<book>|</book>"), "<img src=\"\" xml:lang=\"\"/> <p></p> <title></title> ");
    EXPECT_EQ(children(dtd, "<book><p>|</p></book>"), "<b></b> <x:i></x:i> ");
    EXPECT_EQ(siblings(dtd, "<book><p>|</p></book>"), children(dtd, "<book>|</book>"));
    EXPECT_EQ(children(dtd, "<title>|</title>"), "");
    EXPECT_EQ(children(dtd, "<other>|</other>"), "");
    EXPECT_NE(children(dtd, "<any>|</any>").find("<book>"), std::string::npos);
    EXPECT_NE(children(dtd, "|").find("<book>"), std::string::npos);
    EXPECT_TRUE(dtd.entities.contains("nbsp"));
    EXPECT_FALSE(dtd.entities.contains("m"));
}

TEST(Vocabulary, FollowsTheDocumentTypeOnlyWhenAllowed) {
    const TempDir dir;
    dir.write("a.dtd", "<!ELEMENT a (b)><!ELEMENT b EMPTY>");
    const xml::Source source{xml::outline("<!DOCTYPE a SYSTEM 'a.dtd' [<!ENTITY e 'x'>]><a><broken"), dir.path() / "a.xml"};
    const auto closed = xml::vocabularyOfDeclaredDtd(source);
    EXPECT_TRUE(closed.elements.empty());
    EXPECT_TRUE(closed.entities.contains("e"));
    const auto open = xml::vocabularyOfDeclaredDtd(source, {true, nullptr});
    EXPECT_EQ(children(open, "<a>|</a>"), "<b/> ");
    EXPECT_EQ(children(open, "|"), "<a></a> ");
}

TEST(Vocabulary, ReadsSchemas) {
    const TempDir dir;
    dir.write("other.xsd", "<xs:schema xmlns:xs='http://www.w3.org/2001/XMLSchema' targetNamespace='urn:o'>"
                           "<xs:element name='far'/></xs:schema>");
    const auto path = dir.write("a.xsd", R"(<xs:schema xmlns:xs='http://www.w3.org/2001/XMLSchema' xmlns='urn:a'
        xmlns:o='urn:o' targetNamespace='urn:a' elementFormDefault='qualified'>
        <xs:import namespace='urn:o' schemaLocation='other.xsd'/>
        <xs:element name='book'><xs:complexType><xs:sequence>
            <xs:element ref='block' maxOccurs='unbounded'/>
            <xs:group ref='g'/>
            <xs:element ref='o:far'/>
            <xs:element name='plain' form='unqualified' type='xs:string'/>
        </xs:sequence></xs:complexType></xs:element>
        <xs:group name='g'><xs:choice><xs:element name='sub' type='rec'/></xs:choice></xs:group>
        <xs:complexType name='rec'><xs:sequence><xs:element name='sub' type='rec' minOccurs='0'/></xs:sequence>
            <xs:attribute name='id' use='required'/><xs:attribute name='opt'/></xs:complexType>
        <xs:element name='block' abstract='true'/>
        <xs:element name='para' substitutionGroup='block' type='xs:string'/>
        <xs:element name='rule' substitutionGroup='block'><xs:complexType/></xs:element>
    </xs:schema>)");
    const auto schema = xml::vocabularyOfSchema(path);
    EXPECT_EQ(children(schema, "<book xmlns='urn:a' xmlns:o='urn:o'>|</book>"),
              "<o:far></o:far> <para></para> <plain xmlns=\"\"></plain> <rule/> <sub id=\"\"></sub> ");
    EXPECT_EQ(children(schema, "<x:book xmlns:x='urn:a'>|</x:book>"),
              "<far xmlns=\"urn:o\"></far> <plain></plain> <x:para></x:para> <x:rule/> <x:sub id=\"\"></x:sub> ");
    EXPECT_EQ(children(schema, "<book xmlns='urn:a'><sub>|</sub></book>"), "<sub id=\"\"></sub> ");
    EXPECT_EQ(children(schema, "<book>|</book>"), "");
    EXPECT_NE(children(schema, "|").find("<book xmlns=\"urn:a\"></book>"), std::string::npos);

    const xml::Source document{xml::outline("<book xmlns='urn:a' xmlns:i='http://www.w3.org/2001/XMLSchema-instance' "
                                            "i:schemaLocation='urn:a a.xsd'><unfinished"),
                               dir.path() / "a.xml"};
    EXPECT_NE(children(xml::vocabularyOfDeclaredSchema(document), "<book xmlns='urn:a'>|</book>").find("<para>"),
              std::string::npos);
    EXPECT_TRUE(xml::vocabularyOfSchema(dir.path() / "none.xsd").elements.empty());
}

TEST(Vocabulary, ReadsRelaxNg) {
    const TempDir dir;
    dir.write("inc.rng", "<grammar xmlns='http://relaxng.org/ns/structure/1.0' ns='urn:a'>"
                         "<define name='inline'><element name='old'><empty/></element></define>"
                         "<define name='p'><element name='p'><zeroOrMore><choice><text/><ref name='inline'/></choice>"
                         "</zeroOrMore></element></define></grammar>");
    const auto path = dir.write(
        "a.rng", "<grammar xmlns='http://relaxng.org/ns/structure/1.0' ns='urn:a'><start><ref name='book'/></start>"
                 "<include href='inc.rng'><define name='inline'><element><choice><name>b</name><name>i</name></choice>"
                 "<ref name='inline'/></element></define></include>"
                 "<define name='book'><element name='book'><attribute name='id'/><optional><attribute name='opt'/>"
                 "</optional><oneOrMore><ref name='p'/></oneOrMore><element name='hr'><empty/></element></element>"
                 "</define></grammar>");
    const auto schema = xml::vocabularyOfRelaxNg(path);
    EXPECT_EQ(children(schema, "|"), "<book xmlns=\"urn:a\" id=\"\"></book> ");
    EXPECT_EQ(children(schema, "<book xmlns='urn:a'>|</book>"), "<hr/> <p></p> ");
    EXPECT_EQ(children(schema, "<book xmlns='urn:a'><p>|</p></book>"), "<b></b> <i></i> ");
}

TEST(Guide, PrefersGrammarsAndReusesThem) {
    const TempDir dir;
    const auto dtd = dir.write("a.dtd", "<!ELEMENT a (b)><!ELEMENT b EMPTY><!ENTITY e 'x'>");
    app::CheckOptions options;
    const auto learned = app::guide({"<a><z/>", {}, true}, options);
    EXPECT_TRUE(learned->fromText);
    EXPECT_EQ(learned->entities.size(), 5u);

    options.grammars = {dtd};
    const auto first = app::guide({"<a><z/>", {}, true}, options, learned);
    EXPECT_FALSE(first->fromText);
    EXPECT_EQ(children(first->grammars.at(0), "<a>|</a>"), "<b/> ");
    EXPECT_TRUE(first->entities.contains("e"));
    EXPECT_EQ(app::guide({"<a><z/>more", {}, true}, options, first), first);

    std::filesystem::last_write_time(dtd, std::filesystem::last_write_time(dtd) + std::chrono::seconds(5));
    EXPECT_NE(app::guide({"<a><z/>more", {}, true}, options, first), first);

    options.grammars = {dir.path() / "none.xsd"};
    EXPECT_TRUE(app::guide({"<a><z/>", {}, true}, options)->fromText);
}

TEST(Vocabulary, LearnsFromTheTextItself) {
    const auto text = xml::vocabularyOfText("<a xmlns:p='urn:p'><b><c/></b><p:d/><b><e></b>");
    EXPECT_EQ(children(text, "<a xmlns:q='urn:p'>|</a>"), "<b></b> <q:d></q:d> ");
    EXPECT_EQ(children(text, "<a><b>|</b></a>"), "<c></c> <e></e> ");
}
