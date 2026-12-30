// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#pragma once

#include <qdc/domain/Entry.hpp>
#include <set>
#include <span>

namespace qdc::domain {
enum class Click { Plain, Control, Shift, Context };

// The marks and the cursor of one tab. It goes by name, so it survives sorting,
// filtering and a refresh.
struct Selection {
    std::optional<EntryKey> cursor;
    std::optional<EntryKey> anchor; // Where a Shift+click range begins.
    std::set<EntryKey> marks;

    void moveTo(const EntryKey& key);
    void toggle(const EntryKey& key);

    // The order lists the rows as shown. Only a Shift+click needs it.
    void click(const EntryKey& key, Click mode, std::span<const EntryKey> order);

    // Forgets items that are no longer in the listing.
    void retain(const Listing& listing);

    // The items to act on: the marked ones, or else the one under the cursor.
    [[nodiscard]] std::vector<EntryKey> operands() const;
};
} // namespace qdc::domain

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
