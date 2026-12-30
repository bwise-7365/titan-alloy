#include <qxe/app/About.hpp>
#include <qxe/text/Backends.hpp>
#include <qxe/xml/Backends.hpp>
#include <format>

namespace qxe::app {
std::string_view credit() {
    return "Inspired by XML Copy Editor by Gerald Schmidt, Zane U. Ji and contributors.";
}

base::Components components() {
    auto all = xml::backends();
    const auto more = text::backends();
    all.insert(all.end(), more.begin(), more.end());
    return all;
}

std::string versionReport(std::string_view program) {
    auto report = std::format("{} {}\n{}\n\n", program, base::version(), credit());

    for (const auto& component : components()) {
        report += std::format("{} {}\n", component.name, component.version);
    }

    return report;
}
} // namespace qxe::app
