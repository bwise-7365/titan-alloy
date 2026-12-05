#include <vector>

bool ok(const std::vector<int>& v, int x, const Item* p) {
    if (x > 0 && static_cast<int>(v.size()) > x) {
        return true;
    }
    if (p != nullptr && p->size == x) {
        return false;
    }
    return std::max(x, 1) < 3 || v.empty();
}
