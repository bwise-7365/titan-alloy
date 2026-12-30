#include "TempDir.hpp"
#include <qxe/xml/Format.hpp>
#include <qxe/xml/Transform.hpp>
#include <qxe/xml/XPath.hpp>

using namespace qxe;

namespace {
std::string formatted(const std::string& text) {
    const auto result = xml::format({text, {}});
    return result ? *result : "ERROR " + result.error();
}

std::string sheet(const std::string& body) {
    return "<xsl:stylesheet version='1.0' xmlns:xsl='http://www.w3.org/1999/XSL/Transform'>" + body +
           "</xsl:stylesheet>";
}

std::string all(const base::Diagnostics& diagnostics) {
    std::string text;

    for (const auto& each : diagnostics) {
        text += toText(each) + '\n';
    }

    return text;
}
}

TEST(Format, IndentsElementsAndIsStable) {
    const std::string pretty = "<a>\n  <b x='1'/>\n  <!--c-->\n  <d>\n    <e>text</e>\n  </d>\n</a>\n";
    EXPECT_EQ(formatted("<a><b x='1'/><!--c--><d>\n\n<e>text</e></d></a>"), pretty);
    EXPECT_EQ(formatted(pretty), pretty);
}

TEST(Format, LeavesContentAlone) {
    for (const std::string text : {
             "<p>one <b>two</b> <i>three</i></p>\n",
             "<a xml:space=\"preserve\"><b/> <c/></a>\n",
             "<a>   </a>\n",
             "<a><![CDATA[ <x> ]]><b/></a>\n",
             "<!DOCTYPE a [\n<!ENTITY e \"v\">\n]>\n<a>&e;<b/></a>\n",
             "<?xml version=\"1.0\" encoding=\"ISO-8859-1\"?>\n<a>\xe9</a>\n",
             "<a>\xc3\xa9\xe4\xb8\xad</a>\n",
             "<?xml version='1.0'?>\n<?p i?>\n<!--c-->\n<a>\xc3\xa9</a>\n",
             "\xef\xbb\xbf<a/>\n",
             "<a x='1' y = \"it's > &#10;\">\n  <b></b>\n  <c>&#160;&#x2014;&amp;</c>\n</a >\n",
             "<!DOCTYPE a [\n<!-- don't -->\n<?p '?>\n<!ENTITY e '>]'>\n<!ELEMENT a ANY>\n]>\n<a/>\n",
             "<a>\n  <b y=' xml:space=' xml:space='preserve'> <c/></b>\n</a>\n",
             "<a>\n  <!-- <b> -->\n  <?p <c>?>\n</a>\n",
             "<?xml version='1.0' encoding='windows-1251'?>\n<a>\xcf</a>\n",
             "\xef\xbb\xbf<?xml version=\"1.0\"?>\n<a/>\n",
             "<?xml-stylesheet href=\"a.xsl\"?>\n<a/>\n",
             "<!DOCTYPE html PUBLIC \"-//W3C//DTD XHTML 1.0 Strict//EN\" "
             "\"http://www.w3.org/TR/xhtml1/DTD/xhtml1-strict.dtd\">\n<html>\n  <p>a&nbsp;b</p>\n  <hr/>\n</html>\n",
         }) {
        EXPECT_EQ(formatted(text), text);
    }
}

TEST(Format, KeepsWindowsLineEnds) {
    EXPECT_EQ(formatted("<a>\r\n<b/></a>\r\n"), "<a>\r\n  <b/>\r\n</a>\r\n");
}

TEST(Format, KeepsUtf16) {
    const std::u16string text = u"\ufeff<?xml version=\"1.0\" encoding=\"UTF-16\"?>\n<a>\u00e9</a>\n";
    std::string bytes;

    for (const auto unit : text) {
        bytes += {char(unit & 0xff), char(unit >> 8)};
    }

    EXPECT_EQ(formatted(bytes), bytes);
}

TEST(Format, RefusesMalformedText) {
    EXPECT_TRUE(formatted("<a>").starts_with("ERROR"));
}

TEST(XPath, FindsNodesWithPathAndLine) {
    const auto result = xml::evaluateXPath({"<a>\n<b i='1'/>\n<b i='2'>x</b></a>", {}}, "//b[2] | //@i");
    ASSERT_TRUE(result) << result.error();
    EXPECT_TRUE(result->nodes);
    ASSERT_EQ(result->matches.size(), 3u);
    EXPECT_EQ(result->matches[0].text, "1");
    EXPECT_EQ(result->matches[1].text, "<b i=\"2\">x</b>");
    EXPECT_EQ(result->matches[1].path, "/a/b[2]");
    EXPECT_EQ(result->matches[1].position.line, 3);
}

TEST(XPath, GivesValuesAndExplainsMistakes) {
    const xml::Source source{"<a><b/><b/></a>", {}};
    EXPECT_EQ(xml::evaluateXPath(source, "count(//b)")->matches.at(0).text, "2");
    EXPECT_TRUE(xml::evaluateXPath(source, "//none")->matches.empty());
    EXPECT_FALSE(xml::evaluateXPath(source, "//b["));
    EXPECT_NE(xml::evaluateXPath(source, "//z:b").error().find("z"), std::string::npos);
}

TEST(XPath, UsesNamespaces) {
    const xml::Source source{"<a xmlns='urn:d' xmlns:p='urn:p'><p:b>1</p:b><c>2</c></a>", {}};
    EXPECT_EQ(xml::evaluateXPath(source, "string(//p:b)")->matches.at(0).text, "1");
    EXPECT_EQ(xml::evaluateXPath(source, "string(//d:c)", {{"d", "urn:d"}})->matches.at(0).text, "2");
}

TEST(Transform, ImportsTakesParametersAndPassesMessages) {
    const TempDir dir;
    dir.write("lib.xsl", sheet("<xsl:template name='t'>lib:</xsl:template>"));
    const auto main = dir.write("main.xsl", sheet("<xsl:import href='lib.xsl'/><xsl:output method='text'/>"
                                                  "<xsl:param name='who'/><xsl:template match='/'>"
                                                  "<xsl:message>hello</xsl:message><xsl:call-template name='t'/>"
                                                  "<xsl:value-of select='$who'/></xsl:template>"));
    const auto result = xml::transform({"<a/>", {}}, main, {{"who", "it's \"me\""}});
    ASSERT_TRUE(result.output) << all(result.diagnostics);
    EXPECT_EQ(*result.output, "lib:it's \"me\"");
    ASSERT_EQ(result.diagnostics.size(), 1u) << all(result.diagnostics);
    EXPECT_EQ(result.diagnostics[0].severity, base::Severity::Info);
    EXPECT_EQ(result.diagnostics[0].message, "hello");
}

TEST(Transform, ReportsBrokenAndRunawayStylesheets) {
    const TempDir dir;
    const auto broken = dir.write("bad.xsl", sheet("<xsl:template match='/'><xsl:value-of select='1 +'/></xsl:template>"));
    auto result = xml::transform({"<a/>", {}}, broken);
    EXPECT_FALSE(result.output);
    EXPECT_TRUE(hasErrors(result.diagnostics));

    const auto endless = dir.write("loop.xsl", sheet("<xsl:template match='/' name='t'><x><xsl:call-template name='t'/></x>"
                                                     "</xsl:template>"));
    result = xml::transform({"<a/>", {}}, endless);
    EXPECT_FALSE(result.output);
    EXPECT_TRUE(hasErrors(result.diagnostics));

    const auto stop = dir.write("stop.xsl", sheet("<xsl:template match='/'><xsl:message terminate='yes'>halt"
                                                  "</xsl:message></xsl:template>"));
    result = xml::transform({"<a/>", {}}, stop);
    EXPECT_FALSE(result.output);
    EXPECT_NE(all(result.diagnostics).find("halt"), std::string::npos);
}

TEST(Transform, ReadsOtherFilesOnlyWhenAllowedAndNeverWrites) {
    const TempDir dir;
    dir.write("other.xml", "<o>secret</o>");
    const auto reads = dir.write("read.xsl", sheet("<xsl:output method='text'/><xsl:template match='/'>"
                                                   "<xsl:value-of select=\"document('other.xml')/o\"/></xsl:template>"));
    EXPECT_FALSE(xml::transform({"<a/>", {}}, reads).output);
    const auto allowed = xml::transform({"<a/>", {}}, reads, {}, {true, nullptr});
    ASSERT_TRUE(allowed.output) << all(allowed.diagnostics);
    EXPECT_EQ(*allowed.output, "secret");

    const auto writes = dir.write("write.xsl", "<xsl:stylesheet version='1.0' xmlns:xsl='http://www.w3.org/1999/XSL/Transform' "
                                         "xmlns:e='http://exslt.org/common' extension-element-prefixes='e'>"
                                         "<xsl:template match='/'><e:document href='out.xml'><x/></e:document>"
                                         "</xsl:template></xsl:stylesheet>");
    const auto refused = xml::transform({"<a/>", dir.path() / "a.xml"}, writes, {}, {true, nullptr});
    EXPECT_FALSE(refused.output);
    EXPECT_NE(all(refused.diagnostics).find("out.xml"), std::string::npos);
    EXPECT_FALSE(std::filesystem::exists(dir.path() / "out.xml"));
    EXPECT_FALSE(std::filesystem::exists("out.xml"));
}
