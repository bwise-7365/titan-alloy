#include "TempDir.hpp"
#include <qxe/app/Check.hpp>
#include <qxe/xml/Catalog.hpp>
#include <qxe/xml/Validate.hpp>
#include <chrono>

using namespace qxe;

namespace {
std::string all(const base::Diagnostics& diagnostics) {
    std::string text;

    for (const auto& each : diagnostics) {
        text += toText(each) + '\n';
    }

    return text;
}

bool mentions(const base::Diagnostics& diagnostics, std::string_view text) {
    return all(diagnostics).find(text) != std::string::npos;
}

constexpr std::string_view numberSchema = "<xs:schema xmlns:xs='http://www.w3.org/2001/XMLSchema'>\n"
                                          "<xs:include schemaLocation='type.xsd'/>\n"
                                          "<xs:element name='n' type='small'/></xs:schema>";
constexpr std::string_view typeSchema = "<xs:schema xmlns:xs='http://www.w3.org/2001/XMLSchema'>"
                                        "<xs:simpleType name='small'><xs:restriction base='xs:int'>"
                                        "<xs:maxInclusive value='9'/></xs:restriction></xs:simpleType></xs:schema>";
}

TEST(WellFormed, AcceptsGoodAndLocatesBad) {
    EXPECT_TRUE(xml::checkWellFormed({"<a/>", {}}).empty());
    const auto found = xml::checkWellFormed({"<a>\n  <b></c>\n</a>", "dir/x.xml"});
    ASSERT_FALSE(found.empty());
    EXPECT_EQ(found.front().position.line, 2);
    EXPECT_GT(found.front().position.column, 0);
    EXPECT_EQ(found.front().file, base::toUtf8(base::Path("dir/x.xml")));
    EXPECT_TRUE(hasErrors(xml::checkWellFormed({"", {}})));
}

TEST(WellFormed, KnowsLinesPast65535) {
    const auto found = xml::checkWellFormed({"<a>" + std::string(70000, '\n') + "<b></a>", {}});
    ASSERT_FALSE(found.empty());
    EXPECT_EQ(found.front().position.line, 70001);
}

TEST(WellFormed, ReadsEncodings) {
    EXPECT_TRUE(xml::checkWellFormed({"<?xml version='1.0' encoding='ISO-8859-15'?><a>\xa4</a>", {}}).empty());
    EXPECT_TRUE(hasErrors(xml::checkWellFormed({"<a>\xe9</a>", {}})));
    EXPECT_TRUE(mentions(xml::checkWellFormed({"<?xml version='1.0' encoding='no-such'?><a/>", {}}), "no-such"));
}

TEST(WellFormed, StopsEntityBombs) {
    std::string text = "<!DOCTYPE a [<!ENTITY e0 'xxxxxxxxxxxxxxxxxxxx'>";

    for (int i = 1; i < 12; ++i) {
        text += "<!ENTITY e" + std::to_string(i) + " '";

        for (int j = 0; j < 10; ++j) {
            text += "&e" + std::to_string(i - 1) + ";";
        }

        text += "'>";
    }

    const auto start = std::chrono::steady_clock::now();
    EXPECT_TRUE(hasErrors(xml::checkWellFormed({text + "]><a>&e11;</a>", {}})));
    EXPECT_LT(std::chrono::steady_clock::now() - start, std::chrono::seconds(5));
}

TEST(Access, KeepsExternalEntitiesOutUnlessAllowed) {
    const TempDir dir;
    // Malformed, so that loading it is noticed.
    dir.write("part.xml", "<open>");
    const xml::Source source{"<!DOCTYPE a [<!ENTITY p SYSTEM 'part.xml'>]><a>&p;</a>", dir.path() / "a.xml"};
    EXPECT_FALSE(mentions(xml::checkWellFormed(source), "part.xml:"));
    EXPECT_TRUE(mentions(xml::checkWellFormed(source, {true, nullptr}), "part.xml:"));
}

TEST(Access, NeverUsesTheNetwork) {
    const xml::Source source{"<!DOCTYPE a SYSTEM 'http://example.invalid/a.dtd'><a/>", {}};
    EXPECT_TRUE(xml::checkWellFormed(source).empty());
    EXPECT_TRUE(mentions(xml::validateDeclaredDtd(source), "Will not fetch http://example.invalid/a.dtd"));

    const xml::Source schema{"<a xmlns:i='http://www.w3.org/2001/XMLSchema-instance' "
                             "i:noNamespaceSchemaLocation='http://example.invalid/a.xsd'/>",
                             {}};
    EXPECT_TRUE(mentions(xml::validateDeclaredSchema(schema), "Will not fetch http://example.invalid/a.xsd"));
}

TEST(Dtd, ValidatesAgainstAChosenFileWithModules) {
    const TempDir dir;
    dir.write("mod.ent", "<!ELEMENT b EMPTY>");
    const auto dtd = dir.write("a.dtd", "<!ENTITY % m SYSTEM 'mod.ent'>%m;<!ELEMENT a (b+)>");
    EXPECT_EQ(all(xml::validateDtd({"<a><b/></a>", {}}, dtd)), "");
    const auto found = xml::validateDtd({"<a>\n<c/></a>", "doc.xml"}, dtd);
    EXPECT_TRUE(hasErrors(found));
    EXPECT_TRUE(mentions(found, "doc.xml:2: error: No declaration for element c")) << all(found);
}

TEST(Dtd, FollowsTheDocumentsOwnDeclaration) {
    const TempDir dir;
    dir.write("a.dtd", "<!ELEMENT a EMPTY>");
    const auto path = dir.path() / "a.xml";
    EXPECT_EQ(all(xml::validateDeclaredDtd({"<!DOCTYPE a SYSTEM 'a.dtd'><a/>", path})), "");
    EXPECT_TRUE(hasErrors(xml::validateDeclaredDtd({"<!DOCTYPE a SYSTEM 'a.dtd'><a>x</a>", path})));
    EXPECT_TRUE(hasErrors(xml::validateDeclaredDtd({"<!DOCTYPE a SYSTEM 'gone.dtd'><a/>", path})));
}

TEST(RelaxNg, ValidatesWithIncludesAndReportsBadSchemas) {
    const TempDir dir;
    dir.write("inc.rng", "<grammar xmlns='http://relaxng.org/ns/structure/1.0'>"
                         "<define name='b'><element name='b'><text/></element></define></grammar>");
    const auto schema = dir.write("a.rng", "<grammar xmlns='http://relaxng.org/ns/structure/1.0'>"
                                           "<include href='inc.rng'/><start><element name='a'>"
                                           "<ref name='b'/></element></start></grammar>");
    EXPECT_EQ(all(xml::validateRelaxNg({"<a><b/></a>", {}}, schema)), "");
    const auto found = xml::validateRelaxNg({"<a>\n<c/></a>", "doc.xml"}, schema);
    EXPECT_TRUE(mentions(found, "doc.xml:2: error")) << all(found);

    const auto broken = dir.write("bad.rng", "<grammar xmlns='http://relaxng.org/ns/structure/1.0'/>");
    EXPECT_TRUE(mentions(xml::validateRelaxNg({"<a/>", {}}, broken), "bad.rng"));
}

TEST(Schema, ValidatesWithIncludesAndLocatesErrors) {
    const TempDir dir;
    dir.write("type.xsd", typeSchema);
    const auto schema = dir.write("n.xsd", numberSchema);
    EXPECT_EQ(all(xml::validateSchema({"<n>5</n>", {}}, schema)), "");
    const auto found = xml::validateSchema({"<n>\n12</n>", "doc.xml"}, schema);
    ASSERT_TRUE(hasErrors(found));
    EXPECT_EQ(found.front().file, "doc.xml");
    EXPECT_EQ(found.front().position.line, 2);
    EXPECT_TRUE(hasErrors(xml::validateSchema({"<other/>", {}}, schema)));

    const auto broken = dir.write("bad.xsd", "<xs:schema xmlns:xs='http://www.w3.org/2001/XMLSchema'>"
                                             "<xs:element name='n' type='missing'/></xs:schema>");
    EXPECT_TRUE(mentions(xml::validateSchema({"<n/>", {}}, broken), "bad.xsd"));
}

TEST(Schema, FollowsTheDocumentsOwnDeclaration) {
    const TempDir dir;
    dir.write("type.xsd", typeSchema);
    dir.write("n.xsd", numberSchema);
    auto document = [&](const char* value) {
        return xml::Source{std::string("<n xmlns:i='http://www.w3.org/2001/XMLSchema-instance' "
                                       "i:noNamespaceSchemaLocation='n.xsd'>") +
                               value + "</n>",
                           dir.path() / "n.xml"};
    };
    EXPECT_EQ(all(xml::validateDeclaredSchema(document("5"))), "");
    EXPECT_TRUE(hasErrors(xml::validateDeclaredSchema(document("50"))));
}

TEST(Catalog, MapsIdentifiersToLocalFiles) {
    const TempDir dir;
    dir.write("a.dtd", "<!ELEMENT a EMPTY>");
    const auto file = dir.write("catalog.xml", "<catalog xmlns='urn:oasis:names:tc:entity:xmlns:xml:catalog'>"
                                               "<system systemId='http://example.invalid/a.dtd' uri='a.dtd'/>"
                                               "<public publicId='-//X//A//EN' uri='a.dtd'/></catalog>");
    const auto catalog = xml::Catalog::load(file);
    ASSERT_TRUE(catalog) << catalog.error();
    const xml::Access access{false, &*catalog};
    EXPECT_EQ(all(xml::validateDeclaredDtd({"<!DOCTYPE a SYSTEM 'http://example.invalid/a.dtd'><a/>", {}}, access)), "");
    EXPECT_EQ(all(xml::validateDeclaredDtd(
                  {"<!DOCTYPE a PUBLIC '-//X//A//EN' 'http://elsewhere.invalid/z.dtd'><a/>", {}}, access)),
              "");
    EXPECT_FALSE(xml::Catalog::load(dir.path() / "none.xml"));
    EXPECT_FALSE(xml::Catalog::load(dir.write("not.xml", "<a/>")));
}

TEST(Catalog, RewritesDelegatesAndFollowsOthersWithoutLooping) {
    const TempDir dir;
    const std::string start = "<catalog xmlns='urn:oasis:names:tc:entity:xmlns:xml:catalog'>";
    dir.write("next.xml", start + "<nextCatalog catalog='main.xml'/><uri name='urn:u' uri='http://u/'/></catalog>");
    dir.write("part.xml", start + "<system systemId='http://d/1' uri='http://one/'/></catalog>");
    const auto file = dir.write(
        "main.xml", start + "<rewriteSystem systemIdStartString='http://r/' rewritePrefix='http://short/'/>"
                            "<rewriteSystem systemIdStartString='http://r/long/' rewritePrefix='http://long/'/>"
                            "<systemSuffix systemIdSuffix='x.dtd' uri='http://suffix/'/>"
                            "<delegateSystem systemIdStartString='http://d/' catalog='part.xml'/>"
                            "<group prefer='system'><public publicId='-//P' uri='http://p/'/></group>"
                            "<nextCatalog catalog='gone.xml'/><nextCatalog catalog='next.xml'/></catalog>");
    const auto catalog = xml::Catalog::load(file);
    ASSERT_TRUE(catalog) << catalog.error();
    EXPECT_EQ(catalog->resolve("", "http://r/long/a"), "http://long/a");
    EXPECT_EQ(catalog->resolve("", "http://r/a"), "http://short/a");
    EXPECT_EQ(catalog->resolve("", "http://any/x.dtd"), "http://suffix/");
    EXPECT_EQ(catalog->resolve("", "http://d/1"), "http://one/");
    EXPECT_EQ(catalog->resolve("", "http://d/2"), "");
    EXPECT_EQ(catalog->resolve(" -//P\n", ""), "http://p/");
    EXPECT_EQ(catalog->resolve("-//P", "http://other/"), "");
    EXPECT_EQ(catalog->resolve("", "urn:u"), "http://u/");
}

TEST(Check, PicksTheValidatorAndNoticesMissingDeclarations) {
    EXPECT_EQ(app::grammarKind("A.XSD"), app::GrammarKind::Schema);
    EXPECT_FALSE(app::grammarKind("a.rnc"));
    app::CheckOptions options;
    options.declared = true;
    EXPECT_TRUE(mentions(app::check({"<a/>", {}}, options), "names no DTD"));
    EXPECT_EQ(all(app::check({"<!DOCTYPE a [<!ELEMENT a EMPTY>]><a/>", {}}, options)), "");
}
