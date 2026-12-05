#include <stdexcept>

int parse(const char* text, Item* p) {
    try {
        work(text);
    }
    catch (...) {
    }
    try {
        work(text);
    }
    catch (const std::runtime_error&) {
        throw;
    }
    if (p) delete p;
    try {
        return count(text);
    }
    catch (const std::invalid_argument& e) {
        return -1;
    }
}
