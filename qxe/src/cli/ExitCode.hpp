#pragma once

#include <algorithm>

namespace qxe::cli {
enum class ExitCode {
    Ok = 0,
    // The document is invalid, the XPath matched nothing, or a transform failed.
    Problems = 1,
    // Bad options, or a file that cannot be read or written.
    Failure = 2,
};

inline ExitCode worse(ExitCode a, ExitCode b) {
    return std::max(a, b);
}
} // namespace qxe::cli
