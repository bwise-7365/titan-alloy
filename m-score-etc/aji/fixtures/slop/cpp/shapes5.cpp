#include <functional>

int run(const std::function<int(int)>& f, int n) try {
    int total = 0;
    auto step = [&](int v) {
        if (v > 3) {
            total += v;
        }
    };
    for (int i = 0; i < n; ++i) {
        switch (i % 3) {
        case 0:
            step(i);
            break;
        default:
            total += f(i) > 0 ? 1 : 0;
        }
    }
    do { --n; } while (n > 0 || total < 0);
    return total;
} catch (...) {
    return -1;
}
