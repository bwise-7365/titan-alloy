#include "TempDir.hpp"
#include <qxe/xml/Complete.hpp>

using namespace qxe;

namespace {
const std::set<std::string> entities{"amp", "lt"};

// With the cursor at the "|".
std::string labels(const xml::Vocabulary& grammar, std::string text) {
    const auto at = text.find('|');
    text.erase(at, 1);
    const auto completion = xml::complete({grammar}, entities, text, at);
    std::string result;

    for (const auto& each : completion.choices) {
        result += each.label + ' ';
    }

    return result;
}

// The text after taking a choice.
std::string taken(const xml::Vocabulary& grammar, std::string text, const std::string& label) {
    const auto at = text.find('|');
    text.erase(at, 1);

    for (const auto& [from, choices] = xml::complete({grammar}, entities, text, at); const auto& each : choices) {
        if (each.label == label) {
            auto inserted = each.text;
            inserted.insert(each.caret, "|");
            return text.substr(0, from) + inserted + text.substr(at);
        }
    }

    return "none";
}

std::string closed(std::string text) {
    const auto at = text.find('|');
    text.erase(at, 1);
    const auto edit = xml::closeTag(text, at);

    if (!edit) {
        return "nothing";
    }

    text.replace(edit->replaced.from, edit->replaced.to - edit->replaced.from, edit->text);
    return text.insert(edit->selection.from, "|");
}

class Complete : public testing::Test {
protected:
    TempDir dir;
    xml::Vocabulary dtd = xml::vocabularyOfDtd(
        dir.write("a.dtd", "<!ELEMENT book (p|img)*><!ELEMENT p (#PCDATA)><!ELEMENT img EMPTY>"
                           "<!ATTLIST img src CDATA #REQUIRED size (big|small) 'big' xml:lang CDATA #IMPLIED>"));
};
}

TEST_F(Complete, OffersElements) {
    EXPECT_EQ(labels(dtd, "<book><|</book>"), "img p ");
    EXPECT_EQ(labels(dtd, "<book><i|</book>"), "img p ");
    EXPECT_EQ(labels(dtd, "<|"), "book img p ");
    EXPECT_EQ(labels(dtd, "<book>a|</book>"), "");
    EXPECT_EQ(labels(dtd, "<book><!-- <|--></book>"), "");
    EXPECT_EQ(labels(dtd, "<book><?a <|?></book>"), "");
    EXPECT_EQ(labels(dtd, "|"), "");

    EXPECT_EQ(taken(dtd, "<book><i|</book>", "img"), "<book><img src=\"|\"</book>");
    EXPECT_EQ(taken(dtd, "<book><i|</book>", "p"), "<book><p|</book>");
    // The rest of the tag is there already.
    EXPECT_EQ(taken(dtd, "<book><| src='x'/></book>", "img"), "<book><img| src='x'/></book>");
}

TEST_F(Complete, OffersAttributesAndValues) {
    EXPECT_EQ(labels(dtd, "<book><img |</book>"), "size src xml:lang ");
    EXPECT_EQ(labels(dtd, "<book><img src='a > b' |/></book>"), "size xml:lang ");
    EXPECT_EQ(labels(dtd, "<book><img | src='a'/></book>"), "size xml:lang ");
    EXPECT_EQ(labels(dtd, "<book><img src='a'|/></book>"), "");
    EXPECT_EQ(labels(dtd, "<book><img src= |/></book>"), "");
    EXPECT_EQ(taken(dtd, "<book><img s|></book>", "src"), "<book><img src=\"|\"></book>");
    EXPECT_EQ(taken(dtd, "<book><img s|='a'></book>", "size"), "<book><img size|='a'></book>");

    EXPECT_EQ(labels(dtd, "<book><img src='' size = \"|\"/></book>"), "big small ");
    EXPECT_EQ(labels(dtd, "<book><img src='|'/></book>"), "");
    EXPECT_EQ(taken(dtd, "<book><img size='s|'/></book>", "small"), "<book><img size='small|'/></book>");
}

TEST_F(Complete, OffersEntities) {
    EXPECT_EQ(labels(dtd, "<p>&|</p>"), "amp lt ");
    EXPECT_EQ(labels(dtd, "<p>& |</p>"), "");
    EXPECT_EQ(labels(dtd, "<img src='a&|'/>"), "amp lt ");
    EXPECT_EQ(taken(dtd, "<p>x&a|</p>", "amp"), "<p>x&amp;|</p>");
    EXPECT_EQ(taken(dtd, "<p>&a|;</p>", "lt"), "<p>&lt|;</p>");
}

TEST_F(Complete, KnowsAttributesOfOtherGrammars) {
    const auto xsd = xml::vocabularyOfSchema(dir.write("a.xsd", R"(
        <xs:schema xmlns:xs="http://www.w3.org/2001/XMLSchema" targetNamespace="urn:a">
          <xs:element name="a"><xs:complexType>
            <xs:attribute name="on" type="xs:boolean"/>
            <xs:attribute name="size"><xs:simpleType><xs:restriction base="xs:string">
              <xs:enumeration value="extra large"/><xs:enumeration value="small"/>
            </xs:restriction></xs:simpleType></xs:attribute>
            <xs:attribute name="any"/>
          </xs:complexType></xs:element>
        </xs:schema>)"));
    EXPECT_EQ(labels(xsd, "<a | xmlns='urn:a'/>"), "any on size ");
    EXPECT_EQ(labels(xsd, "<a |/>"), "");
    EXPECT_EQ(labels(xsd, "<a xmlns='urn:a' on='|'/>"), "false true ");
    EXPECT_EQ(taken(xsd, "<a xmlns='urn:a' size='|'/>", "extra large"), "<a xmlns='urn:a' size='extra large|'/>");

    const auto rng = xml::vocabularyOfRelaxNg(dir.write("a.rng", R"(
        <grammar xmlns="http://relaxng.org/ns/structure/1.0">
          <start><element name="a">
            <optional><attribute name="size"><ref name="sizes"/></attribute></optional>
            <optional><attribute name="xml:lang"/></optional><attribute name="id"/>
          </element></start>
          <define name="sizes"><choice><value>big</value><value>small</value></choice></define>
        </grammar>)"));
    EXPECT_EQ(labels(rng, "<a |/>"), "id size xml:lang ");
    EXPECT_EQ(labels(rng, "<a size='|'/>"), "big small ");

    EXPECT_EQ(labels(xml::vocabularyOfText("<a x='1' xmlns:q='u'><b y=''/></a>"), "<a |/>"), "x ");
}

TEST(CloseTag, AddsWhatIsMissing) {
    EXPECT_EQ(closed("<a>|"), "<a>|</a>");
    EXPECT_EQ(closed("<a><b x='1'>|</a>"), "<a><b x='1'>|</b></a>");
    EXPECT_EQ(closed("<a><a>|</a>"), "<a><a>|</a></a>");
    EXPECT_EQ(closed("<a>|</a>"), "nothing");
    EXPECT_EQ(closed("<a><b/>|</a>"), "nothing");
    EXPECT_EQ(closed("<a>x</a>|"), "nothing");
    EXPECT_EQ(closed("<a>1 >|</a>"), "nothing");
    EXPECT_EQ(closed("<a b='x>|"), "nothing");
    EXPECT_EQ(closed("<!-- <a>| -->"), "nothing");
}

TEST(CloseTag, FinishesAnEndTag) {
    EXPECT_EQ(closed("<a><b>x</|</a>"), "<a><b>x</b>|</a>");
    EXPECT_EQ(closed("<x:a></|"), "<x:a></x:a>|");
    // It is there already, so go past it.
    EXPECT_EQ(closed("<a><b>x</|</b></a>"), "<a><b>x</b>|</a>");
    EXPECT_EQ(closed("<a>x</|a>"), "nothing");
    EXPECT_EQ(closed("<a>x</|y</a>"), "nothing");
    EXPECT_EQ(closed("<a/|"), "nothing");
    EXPECT_EQ(closed("</|"), "nothing");
}
