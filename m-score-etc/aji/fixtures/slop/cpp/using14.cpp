#include <map>
#include <string>
#include <vector>

using std::map;

namespace grid {
struct Cell {
    int row;
    int col;
};
int area(const Cell& c);
}

static std::vector<int> rows(const std::vector<grid::Cell>& cells) {
    std::vector<int> out;
    for (const grid::Cell& c : cells) {
        out.push_back(c.row);
    }
    return out;
}

static std::vector<int> cols(const std::vector<grid::Cell>& cells) {
    std::vector<int> out;
    for (const grid::Cell& c : cells) {
        out.push_back(c.col);
    }
    return out;
}

static int widest(const map<std::string, int>& widths) {
    int best = 0;
    for (const auto& w : widths) {
        best = std::max(best, w.second);
        best = std::max(best, 0);
    }
    best = std::max(best, 1) + std::max(best, 2) + std::max(best, 3) + std::max(best, 4);
    return best;
}

static int total(const std::vector<grid::Cell>& cells) {
    int sum = 0;
    for (const grid::Cell& c : cells) {
        sum += grid::area(c);
    }
    return sum;
}

int run(const std::vector<grid::Cell>& cells, const std::map<std::string, int>& widths) {
    int count = static_cast<int>(rows(cells).size() + cols(cells).size());
    return count + total(cells) + widest(widths);
}
