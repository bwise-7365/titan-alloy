#include "TempDir.hpp"
#include <qxe/app/Check.hpp>
#include <qxe/app/Draft.hpp>
#include <qxe/app/TextFile.hpp>
#include <qxe/xml/Validate.hpp>

using namespace qxe;

namespace {
std::string declaration(const std::string& encoding) {
    return "<?xml version=\"1.0\" encoding=\"" + encoding + "\"?>";
}

// Opens the bytes, saves them unchanged, and gives back what is on disk.
std::string resaved(const TempDir& dir, const std::string& bytes, const std::string& text) {
    auto file = app::openText(dir.write("x.xml", bytes));

    if (!file) {
        return file.error();
    }

    EXPECT_EQ(file->text, text);
    const auto error = app::saveText(*file);
    return error ? error->message : *base::readFile(file->path);
}
}

TEST(TextFile, RoundTripsEveryKindOfEncoding) {
    const TempDir dir;
    struct Case {
        const char* encoding;
        const char* bytes;
        const char* text;
    };

    for (const auto& each : {
             Case{"UTF-8", "\xc3\xa9\xf0\x9f\x98\x80", "\xc3\xa9\xf0\x9f\x98\x80"},
             Case{"ISO-8859-1", "\xe9", "\xc3\xa9"},
             Case{"iso-8859-15", "\xa4", "\xe2\x82\xac"},
             Case{"ISO-8859-16", "\xa4", "\xe2\x82\xac"},
             Case{"windows-1252", "\x80", "\xe2\x82\xac"},
             Case{"windows-1251", "\xcf", "\xd0\x9f"},
             Case{"KOI8-R", "\xf0", "\xd0\x9f"},
             Case{"Shift_JIS", "\x93\xfa\\~", "\xe6\x97\xa5\\~"},
             Case{"GB18030", "\xc8\xd5", "\xe6\x97\xa5"},
         }) {
        const auto start = declaration(each.encoding) + "\r\n<a>";
        const auto bytes = start + each.bytes + "</a>";
        EXPECT_EQ(resaved(dir, bytes, start + each.text + "</a>"), bytes) << each.encoding;
        // The validators have to agree with the editor about what they can read.
        EXPECT_TRUE(xml::checkWellFormed({bytes, {}}).empty()) << each.encoding;
    }

    EXPECT_EQ(resaved(dir, "\xef\xbb\xbf<a/>", "<a/>"), "\xef\xbb\xbf<a/>");
}

TEST(TextFile, RoundTripsUtf16) {
    const TempDir dir;

    for (const bool bigEndian : {false, true}) {
        for (const bool mark : {false, true}) {
            const auto text = declaration("UTF-16") + "<a>\xc3\xa9\xf0\x9f\x98\x80</a>";
            const auto bytes = xml::encode(text, {"UTF-16", mark, bigEndian});
            ASSERT_TRUE(bytes);
            EXPECT_EQ(resaved(dir, *bytes, text), *bytes);
        }
    }
}

TEST(TextFile, SavesInTheEncodingDeclaredNow) {
    const TempDir dir;
    auto file = app::openText(dir.write("x.xml", declaration("ISO-8859-1") + "<a>\xe9</a>"));
    ASSERT_TRUE(file);
    file->text = declaration("UTF-8") + "<a>\xc3\xa9</a>";
    EXPECT_FALSE(app::saveText(*file));
    EXPECT_EQ(*base::readFile(file->path), file->text);
    EXPECT_EQ(file->encoding.name, "UTF-8");
}

TEST(TextFile, RefusesToLoseCharacters) {
    const TempDir dir;

    for (const auto* encoding : {"ISO-8859-1", "windows-1251"}) {
        const auto before = declaration(encoding) + "\n<a/>";
        auto file = app::openText(dir.write("x.xml", before));
        ASSERT_TRUE(file);
        file->text = declaration(encoding) + "\n<a>\xe6\x97\xa5</a>";
        const auto error = app::saveText(*file);
        ASSERT_TRUE(error);
        EXPECT_NE(error->message.find("Line 2"), std::string::npos) << error->message;
        EXPECT_EQ(*base::readFile(file->path), before);
    }

    auto file = app::openText(dir.write("x.xml", "<a/>"));
    file->text = declaration("no-such") + "<a/>";
    EXPECT_TRUE(app::saveText(*file));
}

TEST(TextFile, ExplainsBadBytesAndCanReadThemAsWindows1252) {
    const TempDir dir;
    const auto bad = dir.write("bad.xml", "<a>\n\xe9</a>");
    EXPECT_NE(app::openText(bad).error().find("Line 2 has bytes that are not valid UTF-8"), std::string::npos);
    const auto file = app::openMislabelled(bad);
    ASSERT_TRUE(file);
    EXPECT_EQ(file->text, "<a>\n\xc3\xa9</a>");

    EXPECT_FALSE(app::openMislabelled(dir.write("fine.xml", "<a/>")));
    EXPECT_FALSE(app::openMislabelled(dir.write("odd.xml", declaration("no-such") + "<a/>")));
    const auto binary = dir.write("binary", std::string_view("a\0b", 3));
    EXPECT_FALSE(app::openText(binary));
    EXPECT_FALSE(app::openMislabelled(binary));

    // Overlong, surrogate, beyond Unicode, and cut short.
    for (const auto* bytes : {"\xc0\x80", "\xed\xa0\x80", "\xf4\x90\x80\x80", "\xe6\x97"}) {
        EXPECT_FALSE(xml::decode(bytes));
    }
}

TEST(TextFile, NoticesOtherWriters) {
    const TempDir dir;
    auto file = app::openText(dir.write("x.xml", "<a/>"));
    ASSERT_TRUE(file);
    EXPECT_FALSE(app::changedOnDisk(*file));
    std::filesystem::last_write_time(file->path, file->time + std::chrono::seconds(5));
    EXPECT_TRUE(app::changedOnDisk(*file));
    EXPECT_FALSE(app::saveText(*file));
    EXPECT_FALSE(app::changedOnDisk(*file));
    std::filesystem::remove(file->path);
    EXPECT_TRUE(app::changedOnDisk(*file));
}

TEST(Check, ReadsEditorTextAsUtf8WhateverItDeclares) {
    const TempDir dir;
    const auto schema = dir.write("a.xsd", "<xs:schema xmlns:xs='http://www.w3.org/2001/XMLSchema'><xs:element name='a'>"
                                           "<xs:simpleType><xs:restriction base='xs:string'><xs:length value='1'/>"
                                           "</xs:restriction></xs:simpleType></xs:element></xs:schema>");
    app::CheckOptions options;
    options.grammars = {schema};

    for (const auto* encoding : {"UTF-16", "ISO-8859-1", "windows-1251"}) {
        const auto found = app::check({declaration(encoding) + "<a>\xd0\x9f</a>", {}, true}, options);
        EXPECT_TRUE(found.empty()) << encoding << ' ' << (found.empty() ? "" : toText(found.front()));
    }

    EXPECT_TRUE(app::check({declaration("windows-1251") + "<a>\xcf</a>", {}}, options).empty());
}

TEST(Check, StopsBetweenSteps) {
    std::stop_source stop;
    stop.request_stop();
    app::CheckOptions options;
    options.grammars = {"missing.xsd"};
    EXPECT_TRUE(app::check({"<a/>", {}}, options, stop.get_token()).empty());
}

TEST(Draft, KeepsEverything) {
    const TempDir dir;
    const auto draft = dir.path() / "1.draft";
    app::TextFile file{base::pathFromUtf8("C:/a b\n\xc3\xa9.xml"), "<a>\r\n\xc3\xa9</a>\n", {"UTF-16", true, true}, {}};
    file.time = std::filesystem::last_write_time(dir.write("x", ""));
    ASSERT_FALSE(app::writeDraft(draft, file));
    const auto read = app::readDraft(draft);
    ASSERT_TRUE(read) << read.error();
    EXPECT_EQ(read->path, file.path);
    EXPECT_EQ(read->text, file.text);
    EXPECT_EQ(read->encoding, file.encoding);
    EXPECT_EQ(read->time, file.time);

    const auto bytes = *base::readFile(draft);

    for (std::size_t size = 0; size < bytes.size(); ++size) {
        EXPECT_FALSE(app::readDraft(dir.write("cut", bytes.substr(0, size)))) << size;
    }

    EXPECT_FALSE(app::readDraft(dir.write("cut", "QXE-draft-1 0 0 0 -1 9 9\nabc")));
    EXPECT_FALSE(app::readDraft(dir.path() / "none"));
}
