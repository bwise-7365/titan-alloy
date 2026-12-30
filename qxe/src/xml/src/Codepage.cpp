#include "Codepage.hpp"
#include <algorithm>
#include <limits>
#include <map>

#ifdef _WIN32
#ifndef NOMINMAX
#define NOMINMAX
#endif
#define WIN32_LEAN_AND_MEAN
#include <windows.h>
#else
#include <iconv.h>
#include <cerrno>
#endif

namespace qxe::xml::system {
namespace {
struct Known {
    unsigned int page;
    const char* iconv;
};

// The same names on every system. iconv alone would also take names such as
// "X//IGNORE", which drops characters, and reads some of these differently.
const Known* find(std::string name) {
    static const std::map<std::string, Known, std::less<>> all{
        {"WINDOWS-1250", {1250, "CP1250"}}, {"WINDOWS-1251", {1251, "CP1251"}},
        {"WINDOWS-1252", {1252, "CP1252"}}, {"WINDOWS-1253", {1253, "CP1253"}},
        {"WINDOWS-1254", {1254, "CP1254"}}, {"WINDOWS-1255", {1255, "CP1255"}},
        {"WINDOWS-1256", {1256, "CP1256"}}, {"WINDOWS-1257", {1257, "CP1257"}},
        {"WINDOWS-1258", {1258, "CP1258"}}, {"WINDOWS-874", {874, "CP874"}},
        {"WINDOWS-31J", {932, "CP932"}},    {"SHIFT_JIS", {932, "CP932"}},
        {"SHIFT-JIS", {932, "CP932"}},      {"GBK", {936, "GBK"}},
        {"GB2312", {936, "GBK"}},           {"GB18030", {54936, "GB18030"}},
        {"BIG5", {950, "BIG5"}},            {"EUC-JP", {20932, "EUC-JP"}},
        {"EUC-KR", {949, "CP949"}},         {"KS_C_5601-1987", {949, "CP949"}},
        {"KOI8-R", {20866, "KOI8-R"}},      {"KOI8-U", {21866, "KOI8-U"}},
        {"IBM437", {437, "CP437"}},         {"IBM850", {850, "CP850"}},
        {"IBM852", {852, "CP852"}},         {"IBM866", {866, "CP866"}},
        {"MACINTOSH", {10000, "MACINTOSH"}},
    };
    std::ranges::transform(name, name.begin(),
                           [](char ch) { return ((ch >= 'a') && (ch <= 'z')) ? char(ch - 'a' + 'A') : ch; });
    const auto found = all.find(name);
    return (found != all.end()) ? &found->second : nullptr;
}
}

#ifdef _WIN32
namespace {
UINT codePage(const std::string& name) {
    const auto* found = find(name);
    return (found && IsValidCodePage(found->page)) ? found->page : 0;
}

constexpr auto longest = std::size_t(std::numeric_limits<int>::max() / 4);

std::optional<std::wstring> widen(std::string_view bytes, UINT page) {
    if (bytes.empty()) {
        return std::wstring();
    }

    const int size = MultiByteToWideChar(page, MB_ERR_INVALID_CHARS, bytes.data(), int(bytes.size()), nullptr, 0);

    if (size == 0) {
        return {};
    }

    std::wstring wide(std::size_t(size), L'\0');
    MultiByteToWideChar(page, MB_ERR_INVALID_CHARS, bytes.data(), int(bytes.size()), wide.data(), size);
    return wide;
}

std::optional<std::string> narrow(const std::wstring& wide, UINT page) {
    if (wide.empty()) {
        return std::string();
    }

    // These two cover all of Unicode, and accept neither the flag nor the pointer.
    const bool complete = (page == CP_UTF8) || (page == 54936);
    const DWORD flags = complete ? WC_ERR_INVALID_CHARS : WC_NO_BEST_FIT_CHARS;
    BOOL replaced = FALSE;
    auto* lost = complete ? nullptr : &replaced;
    const int size = WideCharToMultiByte(page, flags, wide.data(), int(wide.size()), nullptr, 0, nullptr, lost);

    if ((size == 0) || replaced) {
        return {};
    }

    std::string bytes(std::size_t(size), '\0');
    WideCharToMultiByte(page, flags, wide.data(), int(wide.size()), bytes.data(), size, nullptr, lost);
    return bytes;
}

std::optional<std::string> convert(std::string_view bytes, UINT from, UINT to) {
    if ((from == 0) || (to == 0) || (bytes.size() > longest)) {
        return {};
    }

    const auto wide = widen(bytes, from);
    return wide ? narrow(*wide, to) : std::nullopt;
}
}

bool supports(const std::string& name) {
    return codePage(name) != 0;
}

std::optional<std::string> toUtf8(std::string_view bytes, const std::string& name) {
    return convert(bytes, codePage(name), CP_UTF8);
}

std::optional<std::string> fromUtf8(std::string_view text, const std::string& name) {
    return convert(text, CP_UTF8, codePage(name));
}
#else
namespace {
std::optional<std::string> convert(std::string_view bytes, const char* from, const char* to) {
    const auto converter = iconv_open(to, from);

    if (converter == iconv_t(-1)) {
        return {};
    }

    std::string result(bytes.size() * 2 + 16, '\0');
    auto* in = const_cast<char*>(bytes.data());
    auto inLeft = bytes.size();
    std::size_t used = 0;
    bool flushing = false;
    bool good = true;

    while (true) {
        auto* out = result.data() + used;
        auto outLeft = result.size() - used;
        const auto status = iconv(converter, flushing ? nullptr : &in, flushing ? nullptr : &inLeft, &out, &outLeft);
        used = result.size() - outLeft;

        if ((status == std::size_t(-1)) && (errno == E2BIG)) {
            result.resize(result.size() * 2);
        }
        else if (status != 0) {
            // Failed, or replaced something it could not convert.
            good = false;
            break;
        }
        else if (flushing) {
            break;
        }
        else {
            flushing = true;
        }
    }

    iconv_close(converter);
    result.resize(used);
    return good ? std::optional(std::move(result)) : std::nullopt;
}
}

bool supports(const std::string& name) {
    return toUtf8("", name).has_value();
}

std::optional<std::string> toUtf8(std::string_view bytes, const std::string& name) {
    const auto* found = find(name);
    return found ? convert(bytes, found->iconv, "UTF-8") : std::nullopt;
}

std::optional<std::string> fromUtf8(std::string_view text, const std::string& name) {
    const auto* found = find(name);
    return found ? convert(text, "UTF-8", found->iconv) : std::nullopt;
}
#endif
} // namespace qxe::xml::system
