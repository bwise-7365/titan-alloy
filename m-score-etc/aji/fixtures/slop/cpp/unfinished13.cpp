// Fixture for rules 21, 22, 24 and 28 on C++.
#include <vector>
#include "shapes2.h"
#include <vector>
#include <cstdio>

namespace {
int spare(int a)
{
  return a + 1;
}

int needed(int a)
{
  return a * 2;
}
} // namespace

static int alone(int a)
{
  return a - 1;
}

void later()
{
}

int total(const std::vector<int>& values)
{
  int sum = 0;
  for (int v : values)
    if (v > 0)
      sum += needed(v);
  printf("total %d\n", sum);
  later();
  return sum;
}
