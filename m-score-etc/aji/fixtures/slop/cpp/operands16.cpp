/** Stands in for std::is_same_v, so that the example needs no header. */
template <class A, class B>
inline constexpr bool is_same_v = false;
template <class A>
inline constexpr bool is_same_v<A, A> = true;

/** Stands in for std::string. */
struct Text {
    int count;
    bool operator==(const Text& other) const { return count == other.count; }
    bool empty() const { return !(count > 0); }
    int size() const { return count; }
};

struct Left {};
struct Right {};

template <class A, class B>
struct Pair {
    static constexpr int value = 3;
};

template <class A>
struct Box {
    static constexpr int value = 3;
};

// The names in both operands are templates, so nothing here is compared.
template <class T>
int kind() {
    if constexpr (is_same_v<T, Left> || is_same_v<T, Right>) {
        return 1;
    }
    return 0;
}

// The arguments of the template hold a comma and two closing marks.
bool nested(int x, bool y) {
    return Box<Pair<int, char>>::value == x || y;
}

constexpr bool y = true;
constexpr bool z = true;
constexpr int w = 1;

namespace first {
template <bool>
bool x(int) {
    return false;
}

bool call() {
    return x<y && z>(w);
}
}  // namespace first

namespace second {
int x = 0;

bool comparisons() {
    return x<y && z>(w);
}
}  // namespace second

template <class T>
bool dependent(const T& a, const T& b, bool c) {
    return a == b && (a < b || c);
}

bool overloaded(const Text& a, const Text& b) {
    return a == b /* the same */ && !a.empty();
}

#define BOTH(a, b) ((a) < 1 && b > 2)

bool macros(int a, int b, bool c) {
    return BOTH(a, b) || c || b != a;
}

template <class... T>
bool allPositive(T... values) {
    return ((values > 0) && ...);
}

bool lambda(int a, bool c) {
    auto less = [&](int b) { return a < b && c; };
    return less(2) == true && c;
}

bool reference(Text&& s, int n) {
    auto&& t = s;
    return (t.size() > 1) && n<<1 > 4;
}

void report(bool ok, const char* text);

// A macro of this kind stores the text of its argument in the program.
#define EXPECT(x) report((x), #x)

void stored(int a, bool c) {
    EXPECT(a == 1 && c);
}

#ifdef NEVER_DEFINED
bool unseen(int a, int b) {
    return a < b && b < 3;
}
#endif
