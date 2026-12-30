#include "Json.hpp"
#include <format>

namespace qxe::cli {
std::string jsonString(std::string_view text) {
    std::string result = "\"";

    for (const char ch : text) {
        if ((ch == '"') || (ch == '\\')) {
            result += '\\';
            result += ch;
        }
        else if (ch == '\n') {
            result += "\\n";
        }
        else if (static_cast<unsigned char>(ch) < 0x20) {
            result += std::format("\\u{:04x}", static_cast<unsigned int>(ch));
        }
        else {
            result += ch;
        }
    }

    return result + '"';
}

std::string toJson(const base::Diagnostic& diagnostic) {
    return std::format(R"({{"severity":{},"message":{},"file":{},"line":{},"column":{}}})",
                       jsonString(base::name(diagnostic.severity)), jsonString(diagnostic.message), jsonString(diagnostic.file),
                       diagnostic.position.line, diagnostic.position.column);
}
} // namespace qxe::cli
