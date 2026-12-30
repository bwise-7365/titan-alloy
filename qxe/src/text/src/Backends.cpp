#include <qxe/text/Backends.hpp>
#include <hunversion.h>
#include <pcre2.h>
#include <array>

namespace qxe::text {
namespace {
std::string pcreVersion() {
    std::array<char, 64> buffer{};
    pcre2_config(PCRE2_CONFIG_VERSION, buffer.data());
    // The text is "10.50 2026-12-14". Keep the number.
    const std::string text = buffer.data();
    return text.substr(0, text.find(' '));
}
}

base::Components backends() {
    return {
        {"PCRE2", pcreVersion()},
        {"Hunspell", HUNSPELL_VERSION_STRING},
    };
}
} // namespace qxe::text
