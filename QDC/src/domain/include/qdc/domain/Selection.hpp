#pragma once

#include <qdc/domain/Entry.hpp>
#include <set>
#include <span>

namespace qdc::domain {
enum class Click { Plain, Control, Shift, Context };

struct Selection {
    std::optional<EntryKey> cursor;
    std::optional<EntryKey> anchor;
    std::set<EntryKey> marks;

    void moveTo(const EntryKey& key);
    void toggle(const EntryKey& key);
    void click(const EntryKey& key, Click mode, std::span<const EntryKey> order);
    void retain(const Listing& listing);
    [[nodiscard]] std::vector<EntryKey> operands() const;
};
} // namespace qdc::domain
