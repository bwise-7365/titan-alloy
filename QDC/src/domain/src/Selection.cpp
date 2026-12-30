// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#include <qdc/domain/Selection.hpp>
#include <algorithm>

namespace qdc::domain {
namespace {
// The way up is a row as well, but nothing may be done to it.
bool valid(const EntryKey& key) {
    return !key.empty() && (key != "..") && (key != ".") && !key.has_parent_path();
}
}

void Selection::moveTo(const EntryKey& key) {
    cursor = anchor = key;
}

void Selection::toggle(const EntryKey& key) {
    if (valid(key) && !marks.erase(key)) {
        marks.insert(key);
    }
}

void Selection::click(const EntryKey& key, Click mode, std::span<const EntryKey> order) {
    if ((mode == Click::Shift) && anchor) {
        auto first = std::ranges::find(order, *anchor);
        auto last = std::ranges::find(order, key);

        // A filter may have hidden the anchor. Then this is an ordinary click.
        if ((first != order.end()) && (last != order.end())) {
            if (last < first) {
                std::swap(first, last);
            }
            marks.clear();
            for (; first <= last; ++first) {
                toggle(*first);
            }
            cursor = key;
            return;
        }
    }

    if (mode == Click::Control) {
        // With no marks yet, the current item counts as the first one.
        if (marks.empty() && cursor && (*cursor != key)) {
            toggle(*cursor);
        }
        toggle(key);
    }
    else if ((mode == Click::Plain) && !marks.contains(key)) {
        // Clicking a marked item keeps the marks, so that all of them can be dragged.
        marks.clear();
    }

    moveTo(key);
}

void Selection::retain(const Listing& listing) {
    std::set<EntryKey> present;

    for (const auto& entry : listing) {
        present.insert(entry.name);
    }

    std::erase_if(marks, [&](const auto& key) { return !present.contains(key) || !valid(key); });

    if (cursor && !present.contains(*cursor)) {
        cursor.reset();
    }

    if (anchor && !present.contains(*anchor)) {
        anchor = cursor;
    }
}

std::vector<EntryKey> Selection::operands() const {
    if (!marks.empty()) {
        return {marks.begin(), marks.end()};
    }

    if (cursor && valid(*cursor)) {
        return {*cursor};
    }

    return {};
}
} // namespace qdc::domain

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
