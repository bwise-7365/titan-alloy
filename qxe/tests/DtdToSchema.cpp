#include "TempDir.hpp"
#include <qxe/xml/DtdToSchema.hpp>
#include <qxe/xml/Validate.hpp>
#include <gtest/gtest.h>

using namespace qxe;

namespace {
// Compares what the DTD and the schema made from it say about documents.
class Pair {
public:
    explicit Pair(const std::string& dtd, const std::map<std::string, std::string>& prefixes = {})
        : dtd_(dir_.write("my book.dtd", dtd)), xsd_(dir_.path() / "my book.xsd"),
          converted(xml::convertDtd(dtd_, "my book.xsd", prefixes)) {
        EXPECT_FALSE(base::hasErrors(converted.diagnostics)) << converted.diagnostics.front().message;
        EXPECT_FALSE(xml::writeSchemas(converted, xsd_));
    }

    void expect(bool valid, const std::string& document) const {
        const auto byDtd = xml::validateDtd({document, {}}, dtd_);
        const auto bySchema = xml::validateSchema({document, {}}, xsd_);
        EXPECT_EQ(!base::hasErrors(byDtd), valid) << document << '\n' << text(byDtd);
        EXPECT_EQ(!base::hasErrors(bySchema), valid) << document << '\n' << text(bySchema) << all();
    }

    [[nodiscard]] std::string all() const {
        std::string result;

        for (const auto& each : converted.files) {
            result += "\n== " + each.name + '\n' + each.text;
        }

        return result;
    }

private:
    static std::string text(const base::Diagnostics& diagnostics) {
        std::string result;

        for (const auto& each : diagnostics) {
            result += base::toText(each) + '\n';
        }

        return result;
    }

    TempDir dir_;
    base::Path dtd_;
    base::Path xsd_;

public:
    xml::ConvertedDtd converted;
};
}

TEST(DtdToSchema, KeepsContentModels) {
    const Pair pair("<!ELEMENT r (a, (b | c+)?, (a, d)*, e?)>"
                    "<!ELEMENT a (#PCDATA)><!ELEMENT b EMPTY><!ELEMENT c (#PCDATA | a | b)*>"
                    "<!ELEMENT d ANY><!ELEMENT e (a+)>");
    pair.expect(true, "<r><a/></r>");
    pair.expect(true, "<r><a>x</a><b/><a/><d/><a/><d>x<a/><b/></d><e><a/><a/></e></r>");
    pair.expect(true, "<r><a/><c>x<a/>y<b/></c><c/></r>");
    pair.expect(false, "<r/>");
    pair.expect(false, "<r><a/><b/><c/></r>");
    pair.expect(false, "<r><a/><a/></r>");
    pair.expect(false, "<r><a><b/></a></r>");
    pair.expect(false, "<r><a/><b>x</b></r>");
    pair.expect(false, "<r><a/><c><d/></c></r>");
    pair.expect(false, "<r><a/><a/><d><unknown/></d></r>");
    pair.expect(false, "<r><a/><e/></r>");
    pair.expect(false, "<r>x<a/></r>");
    EXPECT_TRUE(pair.converted.diagnostics.empty());
}

TEST(DtdToSchema, KeepsAttributes) {
    const Pair pair("<!NOTATION gif PUBLIC 'image/gif'><!NOTATION png SYSTEM 'png.exe'>"
                    "<!ENTITY e 'c'><!ELEMENT r (a*)><!ELEMENT a (#PCDATA)>"
                    "<!ATTLIST a id ID #REQUIRED to IDREFS #IMPLIED kind (one|two) 'one' v CDATA #FIXED '&#97;b&e;'"
                    " n NMTOKENS #IMPLIED f NOTATION (gif|png) #IMPLIED>");
    pair.expect(true, "<r><a id='x' to='x y' kind='two' v='abc' n='1 2' f='gif'>text</a><a id='y'/></r>");
    pair.expect(false, "<r><a/></r>");
    pair.expect(false, "<r><a id='x'/><a id='x'/></r>");
    pair.expect(false, "<r><a id='x' to='z'/></r>");
    pair.expect(false, "<r><a id='x' kind='three'/></r>");
    pair.expect(false, "<r><a id='x' v='c'/></r>");
    pair.expect(false, "<r><a id='x' n='!'/></r>");
    pair.expect(false, "<r><a id='x' f='jpg'/></r>");
    pair.expect(false, "<r><a id='x' other=''/></r>");
    pair.expect(false, "<r id='x'/>");
}

TEST(DtdToSchema, ExpandsReferencesInValues) {
    const TempDir dir;
    const auto dtd = dir.write("a.dtd", "<!ELEMENT r EMPTY><!ATTLIST r a CDATA #FIXED 'R&#38;D &#60;'>");
    const auto xsd = dir.path() / "a.xsd";
    ASSERT_FALSE(xml::writeSchemas(xml::convertDtd(dtd, "a.xsd"), xsd));
    EXPECT_FALSE(base::hasErrors(xml::validateSchema({"<r a='R&amp;D &lt;'/>", {}}, xsd)));
    EXPECT_TRUE(base::hasErrors(xml::validateSchema({"<r a='R'/>", {}}, xsd)));
}

TEST(DtdToSchema, WritesAFileForEachNamespace) {
    const Pair pair("<!ELEMENT doc (p*, m:math?)><!ATTLIST doc xmlns CDATA #FIXED 'urn:doc' xml:lang NMTOKEN #IMPLIED"
                    " xmlns:m CDATA #FIXED 'urn:math'>"
                    "<!ELEMENT p (#PCDATA)><!ATTLIST p xmlns:xlink CDATA #FIXED 'http://www.w3.org/1999/xlink'"
                    " xlink:type (simple) #FIXED 'simple' xlink:href CDATA #REQUIRED xml:space (default|preserve) 'default'>"
                    "<!ELEMENT m:math (m:n+)><!ELEMENT m:n (#PCDATA)>");
    ASSERT_EQ(pair.converted.files.size(), 4u) << pair.all();
    const std::string start = "<doc xmlns='urn:doc' xmlns:m='urn:math' xml:lang='en'>";
    const std::string link = "<p xmlns:xlink='http://www.w3.org/1999/xlink' xml:space='preserve' xlink:href='x'";
    pair.expect(true, start + link + ">x</p><m:math><m:n>1</m:n></m:math></doc>");
    pair.expect(false, start + link + " xlink:type='complex'/></doc>");
    pair.expect(false, start + "<p/></doc>");
    pair.expect(false, start + "<m:math/></doc>");
}

TEST(DtdToSchema, MixesNamesWithAndWithoutNamespace) {
    const Pair pair("<!ELEMENT doc (p, math)><!ELEMENT p (#PCDATA)>"
                    "<!ELEMENT math (n)><!ATTLIST math xmlns CDATA #FIXED 'urn:math'><!ELEMENT n EMPTY>");
    ASSERT_EQ(pair.converted.files.size(), 2u);
    pair.expect(true, "<doc><p/><math xmlns='urn:math'><n/></math></doc>");
    pair.expect(false, "<doc><p/><math xmlns='urn:math'><p/></math></doc>");
}

TEST(DtdToSchema, SaysWhatItCannotDo) {
    const Pair pair("<!-- A note --><!ENTITY co 'Company'><!ELEMENT r (missing?)>");
    ASSERT_EQ(pair.converted.diagnostics.size(), 2u);
    EXPECT_NE(pair.converted.files.at(0).text.find("need a DTD: co."), std::string::npos);
}

TEST(DtdToSchema, KeepsComments) {
    const Pair pair("<!-- The root - really --><!ELEMENT r EMPTY><!-- The end -->");
    const auto& text = pair.converted.files.at(0).text;
    EXPECT_LT(text.find("<!-- The root - really -->"), text.find("name=\"r\""));
    EXPECT_NE(text.find("<!-- The end -->"), std::string::npos);
}

TEST(DtdToSchema, RefusesWhatIsUnclear) {
    const TempDir dir;
    const std::string unknown = "<!ELEMENT x:r EMPTY>";
    auto convert = [&](const std::string& dtd) { return xml::convertDtd(dir.write("a.dtd", dtd), "a.xsd"); };
    const auto prefix = convert(unknown);
    EXPECT_TRUE(prefix.files.empty());
    ASSERT_EQ(prefix.diagnostics.size(), 1u);
    EXPECT_NE(prefix.diagnostics[0].message.find("\"x\""), std::string::npos);
    EXPECT_EQ(Pair(unknown, {{"x", "urn:x"}}).converted.files.size(), 1u);

    EXPECT_TRUE(convert("<!ELEMENT r").files.empty());
    EXPECT_TRUE(convert("").files.empty());
    EXPECT_TRUE(xml::convertDtd(dir.path() / "none.dtd", "a.xsd").files.empty());
}
