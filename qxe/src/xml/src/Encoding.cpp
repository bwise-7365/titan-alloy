#include <qxe/xml/Encoding.hpp>
#include "Codepage.hpp"
#include "LibXml.hpp"
#include <libxml/encoding.h>
#include <algorithm>
#include <array>
#include <format>
#include <map>
#include <utility>

namespace qxe::xml {
namespace {
constexpr std::string_view utf8Mark = "\xef\xbb\xbf";
constexpr std::string_view blanks = " \t\r\n";
constexpr char32_t invalid = 0xffffffff;

// Reads one character and moves past it.
char32_t next(std::string_view text, std::size_t& at) {
    const auto first = static_cast<unsigned char>(text[at++]);

    if (first < 0x80) {
        return first;
    }

    const int extra = (first >= 0xf0) ? 3 : (first >= 0xe0) ? 2 : 1;
    constexpr std::array<char32_t, 4> least{0, 0x80, 0x800, 0x10000};

    if ((first < 0xc2) || (first > 0xf4) || (text.size() - at < std::size_t(extra))) {
        return invalid;
    }

    char32_t value = first & (0x3f >> extra);

    for (int i = 0; i < extra; ++i) {
        const auto byte = static_cast<unsigned char>(text[at]);

        if ((byte & 0xc0) != 0x80) {
            return invalid;
        }

        value = (value << 6) | (byte & 0x3f);
        ++at;
    }

    const bool surrogate = (value >= 0xd800) && (value < 0xe000);
    return ((value < least[std::size_t(extra)]) || surrogate || (value > 0x10ffff)) ? invalid : value;
}

void append(std::string& text, char32_t value) {
    if (value < 0x80) {
        text += char(value);
    }
    else if (value < 0x800) {
        text += {char(0xc0 | (value >> 6)), char(0x80 | (value & 0x3f))};
    }
    else if (value < 0x10000) {
        text += {char(0xe0 | (value >> 12)), char(0x80 | ((value >> 6) & 0x3f)), char(0x80 | (value & 0x3f))};
    }
    else {
        text += {char(0xf0 | (value >> 18)), char(0x80 | ((value >> 12) & 0x3f)), char(0x80 | ((value >> 6) & 0x3f)),
                 char(0x80 | (value & 0x3f))};
    }
}

std::string upper(std::string text) {
    std::ranges::transform(text, text.begin(),
                           [](char ch) { return ((ch >= 'a') && (ch <= 'z')) ? char(ch - 'a' + 'A') : ch; });
    return text;
}

bool isUtf8(const std::string& name) {
    return name.empty() || (upper(name) == "UTF-8") || (upper(name) == "UTF8");
}

bool isUtf16(const std::string& name) {
    return upper(name).starts_with("UTF-16");
}

// What each byte means in an encoding with one byte for each character.
struct Table {
    std::array<char32_t, 256> characters{};
    std::map<char32_t, char> bytes;
};

// Null if the encoding is not one that libxml2 has a table for.
std::shared_ptr<const Table> tableFor(const std::string& name) {
    const auto wanted = upper(name);
    const bool ascii = (wanted == "US-ASCII") || (wanted == "ASCII");

    if (!ascii && !wanted.starts_with("ISO-8859-") && (wanted != "WINDOWS-1252")) {
        return {};
    }

    initialize();
    auto table = std::make_shared<Table>();
    xmlCharEncodingHandler* found = nullptr;

    if (!ascii && (xmlOpenCharEncodingHandler(wanted.c_str(), 0, &found) != XML_ERR_OK)) {
        return {};
    }

    const std::unique_ptr<xmlCharEncodingHandler, decltype(&xmlCharEncCloseFunc)> handler(found, &xmlCharEncCloseFunc);

    for (int byte = 0; byte < 256; ++byte) {
        auto character = (byte < 0x80) ? char32_t(byte) : invalid;

        if ((byte >= 0x80) && handler) {
            const std::unique_ptr<xmlBuffer, Freer<xmlBufferFree>> in(xmlBufferCreate());
            const std::unique_ptr<xmlBuffer, Freer<xmlBufferFree>> out(xmlBufferCreate());
            const auto raw = static_cast<xmlChar>(byte);
            xmlBufferAdd(in.get(), &raw, 1);
            const auto converted =
                (xmlCharEncInFunc(handler.get(), out.get(), in.get()) > 0) ? toStd(xmlBufferContent(out.get())) : "";

            if (!converted.empty()) {
                std::size_t at = 0;
                character = next(converted, at);
            }
        }

        table->characters[std::size_t(byte)] = character;

        if (character != invalid) {
            table->bytes.emplace(character, char(byte));
        }
    }

    return table;
}

long lineAt(std::string_view text, std::size_t at) {
    return 1 + long(std::ranges::count(text.substr(0, at), '\n'));
}

base::Result<std::string> toUtf8(std::string_view bytes, const Encoding& encoding) {
    std::string text;
    auto wrong = [&](std::size_t at) {
        return base::Error{std::format("Line {} has bytes that are not valid {}", lineAt(bytes, at), encoding.name)};
    };

    if (isUtf8(encoding.name)) {
        for (std::size_t at = 0; at < bytes.size();) {
            const auto start = at;

            if (next(bytes, at) == invalid) {
                return wrong(start);
            }
        }

        return std::string(bytes);
    }

    if (isUtf16(encoding.name)) {
        auto unit = [&](std::size_t at) {
            const auto a = static_cast<unsigned char>(bytes[at]);
            const auto b = static_cast<unsigned char>(bytes[at + 1]);
            return char32_t(encoding.bigEndian ? (a << 8) | b : (b << 8) | a);
        };
        text.reserve(bytes.size());

        for (std::size_t at = 0; at < bytes.size(); at += 2) {
            if (at + 1 == bytes.size()) {
                return wrong(at);
            }

            auto value = unit(at);

            if ((value >= 0xd800) && (value < 0xe000)) {
                const auto low = ((value < 0xdc00) && (at + 3 < bytes.size())) ? unit(at + 2) : 0;

                if ((low < 0xdc00) || (low >= 0xe000)) {
                    return wrong(at);
                }

                value = 0x10000 + ((value - 0xd800) << 10) + (low - 0xdc00);
                at += 2;
            }

            append(text, value);
        }

        return text;
    }

    if (const auto table = tableFor(encoding.name)) {
        text.reserve(bytes.size() + bytes.size() / 8);

        for (std::size_t at = 0; at < bytes.size(); ++at) {
            const auto character = table->characters[static_cast<unsigned char>(bytes[at])];

            if (character == invalid) {
                return wrong(at);
            }

            append(text, character);
        }

        return text;
    }

    if (!system::supports(encoding.name)) {
        return base::Error{"The encoding " + encoding.name + " is not supported"};
    }

    if (auto converted = system::toUtf8(bytes, encoding.name)) {
        return std::move(*converted);
    }

    return base::Error{"The file is not valid " + encoding.name};
}
}

std::string declaredEncoding(std::string_view text) {
    if (!text.starts_with("<?xml") || (text.size() < 6) || (blanks.find(text[5]) == blanks.npos)) {
        return {};
    }

    text = text.substr(0, text.find("?>"));
    const auto name = text.find("encoding");

    if (name == text.npos) {
        return {};
    }

    const auto equals = text.find_first_not_of(blanks, name + 8);

    if ((equals == text.npos) || (text[equals] != '=')) {
        return {};
    }

    const auto open = text.find_first_not_of(blanks, equals + 1);

    if ((open == text.npos) || ((text[open] != '"') && (text[open] != '\''))) {
        return {};
    }

    const auto close = text.find(text[open], open + 1);
    return (close == text.npos) ? std::string() : std::string(text.substr(open + 1, close - open - 1));
}

bool isSupported(const std::string& name) {
    return isUtf8(name) || isUtf16(name) || tableFor(name) || system::supports(name);
}

base::Result<Decoded> decode(std::string_view bytes, const std::string& name) {
    Encoding encoding;

    if (!name.empty()) {
        encoding.name = name;
    }
    else if (bytes.starts_with(utf8Mark)) {
        encoding.mark = true;
        bytes.remove_prefix(utf8Mark.size());
    }
    else if (bytes.starts_with("\xff\xfe") || bytes.starts_with("\xfe\xff")) {
        encoding = {"UTF-16", true, bytes[0] == '\xfe'};
        bytes.remove_prefix(2);
    }
    else if (bytes.starts_with(std::string_view("<\0", 2)) || bytes.starts_with(std::string_view("\0<", 2))) {
        encoding = {"UTF-16", false, bytes[0] == '\0'};
    }
    else if (auto declared = declaredEncoding(bytes); !declared.empty() && !isUtf16(declared)) {
        // A file that calls itself UTF-16 in single bytes is wrong about it.
        encoding.name = std::move(declared);
    }

    auto text = toUtf8(bytes, encoding);

    if (!text) {
        return base::Error{text.error()};
    }

    if (const auto nul = text->find('\0'); nul != text->npos) {
        return base::Error{std::format("Line {} has a NUL character, so this is not a text file", lineAt(*text, nul))};
    }

    return Decoded{std::move(*text), std::move(encoding)};
}

base::Result<std::string> encode(std::string_view text, const Encoding& encoding) {
    std::string bytes;

    if (isUtf8(encoding.name)) {
        bytes = encoding.mark ? utf8Mark : "";
        return bytes.append(text);
    }

    const bool utf16 = isUtf16(encoding.name);
    const auto table = utf16 ? nullptr : tableFor(encoding.name);
    auto missing = [&](std::size_t start, std::size_t end) {
        return base::Error{std::format("Line {} has the character \"{}\", which {} does not have. Declare UTF-8 instead, "
                                       "or write the character as a reference.",
                                       lineAt(text, start), text.substr(start, end - start), encoding.name)};
    };

    if (!utf16 && !table) {
        if (!system::supports(encoding.name)) {
            return base::Error{"The encoding " + encoding.name + " is not supported"};
        }

        if (auto converted = system::fromUtf8(text, encoding.name)) {
            return std::move(*converted);
        }

        // Find out which character it was, for the message.
        for (std::size_t at = 0; at < text.size();) {
            const auto start = at;

            if ((next(text, at) >= 0x80) && !system::fromUtf8(text.substr(start, at - start), encoding.name)) {
                return missing(start, at);
            }
        }

        return base::Error{"The text cannot be written as " + encoding.name};
    }

    auto unit = [&](char32_t value) {
        const auto high = char(value >> 8);
        const auto low = char(value & 0xff);
        bytes += encoding.bigEndian ? high : low;
        bytes += encoding.bigEndian ? low : high;
    };

    if (utf16 && encoding.mark) {
        unit(0xfeff);
    }

    for (std::size_t at = 0; at < text.size();) {
        const auto start = at;
        const auto value = next(text, at);

        if (value == invalid) {
            return base::Error{"The text is not valid UTF-8"};
        }

        if (table) {
            const auto found = table->bytes.find(value);

            if (found == table->bytes.end()) {
                return missing(start, at);
            }

            bytes += found->second;
        }
        else if (value >= 0x10000) {
            unit(0xd800 + ((value - 0x10000) >> 10));
            unit(0xdc00 + ((value - 0x10000) & 0x3ff));
        }
        else {
            unit(value);
        }
    }

    return bytes;
}

Encoding encodingFor(std::string_view text, const Encoding& before) {
    const auto declared = declaredEncoding(text);

    if (isUtf16(declared) || (declared.empty() && isUtf16(before.name))) {
        // Without a declaration, only the mark says that it is UTF-16.
        return isUtf16(before.name) ? Encoding{before.name, before.mark || declared.empty(), before.bigEndian}
                                    : Encoding{declared, true, upper(declared) == "UTF-16BE"};
    }

    if (isUtf8(declared)) {
        return {"UTF-8", isUtf8(before.name) && before.mark, false};
    }

    return {declared, false, false};
}

std::optional<std::string> decodeForeign(std::string_view bytes) {
    const auto name = declaredEncoding(bytes);

    if (name.empty()) {
        return {};
    }

    xmlCharEncodingHandler* found = nullptr;
    const auto status = xmlOpenCharEncodingHandler(name.c_str(), 0, &found);
    const std::unique_ptr<xmlCharEncodingHandler, decltype(&xmlCharEncCloseFunc)> handler(found, &xmlCharEncCloseFunc);

    return ((status == XML_ERR_OK) || !system::supports(name)) ? std::nullopt : system::toUtf8(bytes, name);
}
} // namespace qxe::xml
