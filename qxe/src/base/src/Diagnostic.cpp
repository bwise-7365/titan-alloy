#include <qxe/base/Diagnostic.hpp>
#include <algorithm>

namespace qxe::base {
std::string_view name(Severity severity) {
    switch (severity) {
    case Severity::Info:
        return "info";
    case Severity::Warning:
        return "warning";
    case Severity::Error:
        break;
    }

    return "error";
}

bool hasErrors(const Diagnostics& diagnostics) {
    return std::ranges::any_of(diagnostics, [](const auto& each) { return each.severity == Severity::Error; });
}

std::string toText(const Diagnostic& diagnostic) {
    std::string text;

    if (!diagnostic.file.empty()) {
        text += diagnostic.file + ':';

        if (diagnostic.position.line > 0) {
            text += std::to_string(diagnostic.position.line) + ':';

            if (diagnostic.position.column > 0) {
                text += std::to_string(diagnostic.position.column) + ':';
            }
        }

        text += ' ';
    }

    text += name(diagnostic.severity);
    return text + ": " + diagnostic.message;
}
} // namespace qxe::base
