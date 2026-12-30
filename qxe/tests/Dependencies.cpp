#define PCRE2_CODE_UNIT_WIDTH 8
#include <gtest/gtest.h>
#include <hunspell.hxx>
#include <libxml/parser.h>
#include <libxml/relaxng.h>
#include <libxslt/transform.h>
#include <libxslt/xsltutils.h>
#include <pcre2.h>
#include <xercesc/framework/MemBufInputSource.hpp>
#include <xercesc/parsers/XercesDOMParser.hpp>
#include <xercesc/sax/HandlerBase.hpp>
#include <xercesc/util/PlatformUtils.hpp>
#include <filesystem>
#include <fstream>
#include <memory>
#include <string>
#include <string_view>

namespace {
using Doc = std::unique_ptr<xmlDoc, decltype(&xmlFreeDoc)>;

Doc parse(std::string_view text) {
    return {xmlReadMemory(text.data(), int(text.size()), "test.xml", nullptr, XML_PARSE_NONET | XML_PARSE_NOERROR),
            &xmlFreeDoc};
}
}

TEST(LibXml2, ParsesLatin1AndRejectsMalformedText) {
    const auto doc = parse("<?xml version='1.0' encoding='ISO-8859-1'?><a>\xe9</a>");
    ASSERT_TRUE(doc);
    const std::unique_ptr<xmlChar, decltype(xmlFree)> text(xmlNodeGetContent(xmlDocGetRootElement(doc.get())), xmlFree);
    EXPECT_STREQ(reinterpret_cast<const char*>(text.get()), "\xc3\xa9");
    EXPECT_FALSE(parse("<a><b></a>"));
}

TEST(LibXml2, ValidatesRelaxNg) {
    const std::string_view grammar = "<element name='a' xmlns='http://relaxng.org/ns/structure/1.0'><empty/></element>";
    auto* parser = xmlRelaxNGNewMemParserCtxt(grammar.data(), int(grammar.size()));
    auto* schema = xmlRelaxNGParse(parser);
    ASSERT_NE(schema, nullptr);
    auto* context = xmlRelaxNGNewValidCtxt(schema);
    xmlRelaxNGSetValidErrors(context, nullptr, nullptr, nullptr);
    EXPECT_EQ(xmlRelaxNGValidateDoc(context, parse("<a/>").get()), 0);
    EXPECT_GT(xmlRelaxNGValidateDoc(context, parse("<b/>").get()), 0);
    xmlRelaxNGFreeValidCtxt(context);
    xmlRelaxNGFree(schema);
    xmlRelaxNGFreeParserCtxt(parser);
}

TEST(LibXslt, TransformsADocument) {
    auto style = parse("<xsl:stylesheet version='1.0' xmlns:xsl='http://www.w3.org/1999/XSL/Transform'>"
                       "<xsl:output method='text'/>"
                       "<xsl:template match='/'><xsl:value-of select='sum(//n)'/></xsl:template></xsl:stylesheet>");
    ASSERT_TRUE(style);
    // The stylesheet takes ownership of its document.
    const std::unique_ptr<xsltStylesheet, decltype(&xsltFreeStylesheet)> sheet(
        xsltParseStylesheetDoc(style.release()), &xsltFreeStylesheet);
    ASSERT_TRUE(sheet);
    const auto input = parse("<a><n>2</n><n>40</n></a>");
    const Doc result(xsltApplyStylesheet(sheet.get(), input.get(), nullptr), &xmlFreeDoc);
    ASSERT_TRUE(result);
    xmlChar* output = nullptr;
    int length = 0;
    ASSERT_EQ(xsltSaveResultToString(&output, &length, result.get(), sheet.get()), 0);
    EXPECT_EQ(std::string(reinterpret_cast<char*>(output), std::size_t(length)), "42");
    xmlFree(output);
}

TEST(XercesC, ValidatesXmlSchema) {
    using namespace xercesc;
    XMLPlatformUtils::Initialize();
    {
        constexpr std::string_view schema = "<xs:schema xmlns:xs='http://www.w3.org/2001/XMLSchema'>"
                                            "<xs:element name='n' type='xs:positiveInteger'/></xs:schema>";
        auto bytes = [](std::string_view text) { return reinterpret_cast<const XMLByte*>(text.data()); };
        const MemBufInputSource grammar(bytes(schema), schema.size(), "n.xsd");
        XercesDOMParser parser;
        HandlerBase handler; // its fatalError throws, error does not
        parser.setErrorHandler(&handler);
        parser.setDoNamespaces(true);
        parser.setDoSchema(true);
        parser.setValidationScheme(XercesDOMParser::Val_Always);
        ASSERT_NE(parser.loadGrammar(grammar, Grammar::SchemaGrammarType, true), nullptr);
        parser.useCachedGrammarInParse(true);

        auto errors = [&](std::string_view text) {
            parser.parse(MemBufInputSource(bytes(text), text.size(), "n.xml"));
            return parser.getErrorCount();
        };
        EXPECT_EQ(errors("<n>5</n>"), 0u);
        EXPECT_GT(errors("<n>-5</n>"), 0u);
    }
    XMLPlatformUtils::Terminate();
}

TEST(Pcre2, MatchesUnicodeAndIsBuiltWithJit) {
    int error = 0;
    PCRE2_SIZE offset = 0;
    const std::string pattern = R"(\b(\p{L}+) \1\b)";
    const std::string subject = "the \xc3\xa9t\xc3\xa9 \xc3\xa9t\xc3\xa9 end";
    auto* code = pcre2_compile(reinterpret_cast<PCRE2_SPTR>(pattern.data()), pattern.size(), PCRE2_UTF | PCRE2_UCP,
                               &error, &offset, nullptr);
    ASSERT_NE(code, nullptr);
    EXPECT_EQ(pcre2_jit_compile(code, PCRE2_JIT_COMPLETE), 0);
    auto* match = pcre2_match_data_create_from_pattern(code, nullptr);
    EXPECT_EQ(pcre2_match(code, reinterpret_cast<PCRE2_SPTR>(subject.data()), subject.size(), 0, 0, match, nullptr), 2);
    EXPECT_EQ(pcre2_get_ovector_pointer(match)[0], 4u);
    pcre2_match_data_free(match);
    pcre2_code_free(code);
}

TEST(Hunspell, ChecksAndSuggests) {
    const auto dir = std::filesystem::temp_directory_path() / "qxe-hunspell-test";
    std::filesystem::create_directories(dir);
    std::ofstream(dir / "t.aff") << "SET UTF-8\nTRY aeiou\n";
    std::ofstream(dir / "t.dic") << "2\neditor\nschema\n";
    {
        Hunspell speller((dir / "t.aff").string().c_str(), (dir / "t.dic").string().c_str());
        EXPECT_TRUE(speller.spell(std::string("schema")));
        EXPECT_FALSE(speller.spell(std::string("schemo")));
        const auto suggestions = speller.suggest(std::string("schemo"));
        ASSERT_FALSE(suggestions.empty());
        EXPECT_EQ(suggestions.front(), "schema");
    }
    std::filesystem::remove_all(dir);
}
