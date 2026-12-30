#pragma once

#include <qxe/base/Result.hpp>
#include <optional>
#include <string>
#include <string_view>

namespace qxe::xml {
// How a document is stored. In memory it is always UTF-8 without a mark.
struct Encoding {
    std::string name = "UTF-8";
    // Starts with a byte order mark.
    bool mark = false;
    // Matters for UTF-16 only.
    bool bigEndian = false;
    bool operator==(const Encoding&) const = default;
};

struct Decoded {
    std::string text;
    Encoding encoding;
};

// What the XML declaration says, or an empty string.
std::string declaredEncoding(std::string_view text);

// The Unicode encodings, ASCII, ISO-8859, and what the system can convert.
bool isSupported(const std::string& name);

// Follows the byte order mark, then the declaration, unless told the encoding.
// Fails rather than lose anything, and refuses text with NUL characters.
base::Result<Decoded> decode(std::string_view bytes, const std::string& name = {});

// Fails if the encoding lacks one of the characters.
base::Result<std::string> encode(std::string_view text, const Encoding& encoding);

// The encoding to save edited text in: what it declares now, or else UTF-16 if
// it was that before, or else UTF-8.
Encoding encodingFor(std::string_view text, const Encoding& before);

// UTF-8 text for bytes whose encoding libxml2 cannot read by itself. Empty if
// it can, or if nobody can.
std::optional<std::string> decodeForeign(std::string_view bytes);
} // namespace qxe::xml
