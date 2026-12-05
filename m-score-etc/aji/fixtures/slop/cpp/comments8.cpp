// Copyright (c) 2026 Example.
// ----------------------------------------------
#include <vector>

// ---------------------------------------------------------------------------
// Totals
// ---------------------------------------------------------------------------

/// Returns the size.
/// \param values the values
int size(const std::vector<int>& values) {
    // 1. count them
    return static_cast<int>(values.size());
}

/**
 * \brief The total of the values, in cents.
 * \return the total
 */
int total(const std::vector<int>& values) {
    int sum = 0;  // TODO: use std::accumulate
    for (int v : values) {
        sum += v;
    }
    return sum;
}
