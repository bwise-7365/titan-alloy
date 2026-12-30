#include "TempDir.hpp"
#include <qxe/base/Diagnostic.hpp>

using namespace qxe::base;

TEST(File, RoundTripsBytesAndReplacesWithoutLeftovers) {
    const TempDir dir;
    const std::string bytes("a\r\nb\0c\n", 7);
    const auto file = dir.write("x.bin", "old");
    EXPECT_FALSE(writeFile(file, bytes));
    const auto read = readFile(file);
    ASSERT_TRUE(read);
    EXPECT_EQ(*read, bytes);
    EXPECT_EQ(std::distance(std::filesystem::directory_iterator(dir.path()), {}), 1);
}

TEST(File, ReportsWhatCannotBeReadOrWritten) {
    const TempDir dir;
    EXPECT_NE(readFile(dir.path() / "none.xml").error().find("none.xml"), std::string::npos);
    EXPECT_FALSE(readFile(dir.path()));
    EXPECT_TRUE(writeFile(dir.path() / "no" / "such" / "dir.xml", "x"));
    EXPECT_TRUE(writeFile(dir.path(), "x"));
}

TEST(Diagnostic, LeavesOutUnknownParts) {
    EXPECT_EQ(toText({Severity::Error, "bad", "a.xml", {3, 7}}), "a.xml:3:7: error: bad");
    EXPECT_EQ(toText({Severity::Warning, "odd", "a.xml", {3, 0}}), "a.xml:3: warning: odd");
    EXPECT_EQ(toText({Severity::Info, "note", "", {}}), "info: note");
}
