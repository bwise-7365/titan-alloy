#pragma once

#include <string>
#include <string_view>
#include <vector>

namespace qxe::base {
enum class Severity { Info, Warning, Error };
std::string_view name(Severity severity);

// Both count from 1. Zero means unknown.
struct Position {
    long line = 0;
    long column = 0;
    bool operator==(const Position&) const = default;
};

struct Diagnostic {
    Severity severity = Severity::Error;
    std::string message;
    std::string file;
    Position position;
};

using Diagnostics = std::vector<Diagnostic>;

bool hasErrors(const Diagnostics& diagnostics);

// "file:line:column: error: message", leaving out what is unknown.
std::string toText(const Diagnostic& diagnostic);
} // namespace qxe::base
