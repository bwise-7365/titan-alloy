#include "Codepage.hpp"
#include <limits>

#ifdef _WIN32
#ifndef NOMINMAX
#define NOMINMAX
#endif
#define WIN32_LEAN_AND_MEAN
#include <windows.h>
#include <algorithm>
#include <map>
#else
#include <iconv.h>
#include <cerrno>
#endif

namespace qxe::xml::system {
#ifdef _WIN32
namespace {
UINT codePage(std::string name) {
    static const std::map<std::string, UINT, std::less<>> pages{
        {"WINDOWS-1250", 1250}, {"WINDOWS-1251", 1251}, {"WINDOWS-1252", 1252}, {"WINDOWS-1253", 1253},
        {"WINDOWS-1254", 1254}, {"WINDOWS-1255", 1255}, {"WINDOWS-1256", 1256}, {"WINDOWS-1257", 1257},
        {"WINDOWS-1258", 1258}, {"WINDOWS-874", 874},   {"WINDOWS-31J", 932},   {"SHIFT_JIS", 932},
        {"SHIFT-JIS", 932},     {"GBK", 936},           {"GB2312", 936},        {"GB18030", 54936},
        {"BIG5", 950},          {"EUC-JP", 20932},      {"EUC-KR", 949},        {"KS_C_5601-1987", 949},
        {"KOI8-R", 20866},      {"KOI8-U", 21866},      {"IBM437", 437},        {"IBM850", 850},
        {"IBM852", 852},        {"IBM866", 866},        {"MACINTOSH", 10000},
    };
    std::ranges::transform(name, name.begin(),
                           [](char ch) { return ((ch >= 'a') && (ch <= 'z')) ? char(ch - 'a' + 'A') : ch; });
    const auto found = pages.find(name);
    return ((found != pages.end()) && IsValidCodePage(found->second)) ? found->second : 0;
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
    return convert("", name.c_str(), "UTF-8").has_value();
}

std::optional<std::string> toUtf8(std::string_view bytes, const std::string& name) {
    return convert(bytes, name.c_str(), "UTF-8");
}

std::optional<std::string> fromUtf8(std::string_view text, const std::string& name) {
    return convert(text, "UTF-8", name.c_str());
}
#endif
} // namespace qxe::xml::system
