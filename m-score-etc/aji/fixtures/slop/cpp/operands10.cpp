/** Stands in for std::vector, so that the example needs no header. */
struct List {
    int count;
    int size() const { return count; }
    bool empty() const { return count == 0; }
};

template <class T>
T larger(T a, T b) {
    return a > b ? a : b;
}

struct Item {
    int size;
};

bool ok(const List& v, int x, const Item* p) {
    if (x > 0 && static_cast<int>(v.size()) > x) {
        return true;
    }
    if (p != nullptr && p->size == x) {
        return false;
    }
    return larger<int>(x, 1) < 3 || v.empty();
}
