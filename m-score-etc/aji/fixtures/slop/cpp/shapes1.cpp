// Geometry helpers.
#include "shapes1.h"   // the declarations
#include <vector>

namespace geo {
namespace {

int helper(int a, int b = 2) {
    return a + b;
}

}  // namespace

Point::Point(int x, int y) : x_(x), y_{y} {
}

Point::~Point() = default;

int Point::norm() const noexcept {
    if (x_ < 0 && y_ < 0) {
        return -1;
    }
    return x_ * x_ + y_ * y_;
}

bool operator==(const Point& a, const Point& b) {
    return a.x() == b.x() && a.y() == b.y();
}

template <typename T>
auto twice(T&& v) -> decltype(v + v) {
    auto&& w = v;
    return w + w;
}

static const int kTable[] = {1, 2, 3};

extern "C" {
void c_entry(void) {
    for (auto&& p : std::vector<int>{1, 2}) {
        (void)p;
    }
}
}

}  // namespace geo
