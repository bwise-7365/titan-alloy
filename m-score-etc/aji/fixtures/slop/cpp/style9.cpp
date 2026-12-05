// Copyright (c) 2026 Example.
#include <vector>
#include <string>

namespace demo {

// sums the sizes
int Sizes::total(const std::vector<std::string>& items) const
{
  int sum = 0;
  for (const std::string& s : items) {
    sum += static_cast<int>(s.size());
  }

  if (sum == 0) return 0;
  std::string* p = nullptr;
  if ((p != nullptr) || (sum < 0))
    throw std::runtime_error("bad");
  return (sum);
}

}  // namespace demo
