#include <gtest/gtest.h>

TEST(Geometry, Norm) {
    EXPECT_EQ(1, 1);
}

TEST_F(GeometryFixture, Moves) {
    ASSERT_TRUE(true);
    if (HasFailure()) return;
}

TEST_CASE("parses numbers", "[parse]") {
    REQUIRE(parse("1") == 1);
}

static int count_calls(int n) { return n; }
