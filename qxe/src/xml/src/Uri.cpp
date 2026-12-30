#include "Uri.hpp"
#include <algorithm>
#include <cctype>

namespace qxe::xml {
namespace {
bool alphanumeric(char ch) {
    return ((ch >= 'a') && (ch <= 'z')) || ((ch >= 'A') && (ch <= 'Z')) || ((ch >= '0') && (ch <= '9'));
}

std::optional<int> hexDigit(char ch) {
    if ((ch >= '0') && (ch <= '9')) {
        return ch - '0';
    }

    const auto lower = char(ch | 0x20);
    return ((lower >= 'a') && (lower <= 'f')) ? std::optional(lower - 'a' + 10) : std::nullopt;
}

std::string unescape(std::string_view text) {
    std::string result;

    for (std::size_t i = 0; i < text.size(); ++i) {
        if ((text[i] == '%') && (i + 2 < text.size())) {
            const auto high = hexDigit(text[i + 1]);
            const auto low = hexDigit(text[i + 2]);

            if (high && low) {
                result += char(*high * 16 + *low);
                i += 2;
                continue;
            }
        }

        result += text[i];
    }

    return result;
}

bool startsWithNoCase(std::string_view text, std::string_view prefix) {
    return (text.size() >= prefix.size()) &&
           std::ranges::equal(text.substr(0, prefix.size()), prefix, {},
                              [](char ch) { return std::tolower(static_cast<unsigned char>(ch)); });
}
}

std::string fileUri(const base::Path& path) {
    std::error_code error;
    const auto absolute = std::filesystem::absolute(path, error).lexically_normal();
    const auto wide = absolute.generic_u8string();
    const std::string text(wide.begin(), wide.end());
    std::string uri = "file:";

    // "//server/share" already has both slashes. "/usr" and "D:/x" do not.
    if (!text.starts_with("//")) {
        uri += text.starts_with('/') ? "//" : "///";
    }

    for (const char ch : text) {
        if (alphanumeric(ch) || (std::string_view("-._~/:").find(ch) != std::string_view::npos)) {
            uri += ch;
        }
        else {
            constexpr std::string_view digits = "0123456789ABCDEF";
            const auto byte = static_cast<unsigned char>(ch);
            uri += {'%', digits[byte >> 4], digits[byte & 15]};
        }
    }

    return uri;
}

std::optional<base::Path> pathFromUri(std::string_view uri) {
    const auto colon = uri.find(':');
    // One letter before the colon is a drive, not a scheme.
    const bool scheme = (colon != uri.npos) && (colon > 1) &&
                        std::ranges::all_of(uri.substr(0, colon), [](char ch) {
                            return alphanumeric(ch) || (ch == '+') || (ch == '-') || (ch == '.');
                        });

    if (!scheme) {
        return base::pathFromUtf8(uri);
    }

    if (!startsWithNoCase(uri, "file:")) {
        return {};
    }

    auto rest = uri.substr(5);

    if (startsWithNoCase(rest, "//localhost/")) {
        rest.remove_prefix(11);
    }
    else if (rest.starts_with("///")) {
        rest.remove_prefix(2);
    }

    auto text = unescape(rest);

    // "/D:/x" is a Windows path with a leading slash.
    if ((text.size() > 2) && (text[0] == '/') && alphanumeric(text[1]) && (text[2] == ':')) {
        text.erase(0, 1);
    }

    return base::pathFromUtf8(text);
}
} // namespace qxe::xml
