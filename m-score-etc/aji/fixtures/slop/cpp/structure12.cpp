// Fixture for rules 13, 17 and 20 on C++. area and bounded only pass their parameters on;
// the call operator and the maker of a Box do the same and are left alone, as is the call
// on a part in Box::add. seed repeats one statement with other numbers. grade has a
// cyclomatic complexity of 11 and no run of statements that can be cut out.
#include <vector>

namespace util {
int clamp(int x, int lo, int hi);
}

int multiply(int w, int h);

int area(int w, int h)
{
  return multiply(w, h);
}

int bounded(int x, int lo, int hi)
{
  return util::clamp(x, lo, hi);
}

struct Box {
  explicit Box(int w) : width(w) {}
  int operator()(int w, int h) const
  {
    return multiply(w, h);
  }
  void add(int item)
  {
    items.push_back(item);
  }
  int width;
  std::vector<int> items;
};

Box makeBox(int w)
{
  return Box(w);
}

void seed(std::vector<int>& v)
{
  v.push_back(2);
  v.push_back(3);
  v.push_back(5);
  v.push_back(7);
  v.push_back(11);
}

int grade(int a, int b, int c)
{
  if (a < 0 || b < 0 || c < 0) {
    return -1;
  }
  if (a > 9 && b > 9 && c > 9) {
    return 9;
  }
  if (a > b && b > c || a == c) {
    return 1;
  }
  return a == b ? 2 : 3;
}
