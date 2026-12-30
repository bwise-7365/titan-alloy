#include <qxe/app/About.hpp>
#include <gtest/gtest.h>

using namespace qxe;

TEST(About, ReportsEveryComponentWithAVersion) {
    const auto components = app::components();
    ASSERT_EQ(components.size(), 5u);
    const auto report = app::versionReport("prog");

    for (const auto& component : components) {
        EXPECT_FALSE(component.version.empty()) << component.name;
        EXPECT_NE(report.find(component.name + ' ' + component.version), std::string::npos) << report;
    }
}

TEST(About, StartsWithProgramAndCreditsTheInspiration) {
    const auto report = app::versionReport("prog");
    EXPECT_TRUE(report.starts_with("prog " + std::string(base::version())));
    EXPECT_NE(report.find("XML Copy Editor"), std::string::npos);
}
