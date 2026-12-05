// Rewritten from the old allocator.
#include <vector>

// Compute the total of the values
int total(const std::vector<int>& values) {
    // Initialize the sum
    int sum = 0;
    // Iterate over the values
    for (int x : values) {
        sum += x;  // was renamed from acc
    }
    // Print the sum
    std::cout << sum << std::endl;
    return sum;
}

int main() {
    return total({});
}
