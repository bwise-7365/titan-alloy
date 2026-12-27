// A compiler may name a lambda or a static object after the number of the block that holds it.
int call(int (*f)(int));

int count(int n) {
  int sum = 0;
  for (int i = 0; i < n; ++i)
    sum += i;
  if (n > 3) {
    static int calls = 1;
    sum += calls++ + call([](int x) { return x + 1; });
  }
  while (sum > 100) {
    static int calls = 5;
    sum -= calls++ + call([](int x) { return x + 2; });
  }
  return sum;
}
