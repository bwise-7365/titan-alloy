#pragma once
#include <cstdlib>
#include <iostream>

// Keep pure tests active in Release builds too.
#define CHECK(expr) do { if (!(expr)) { \
    std::cerr << __FILE__ << ':' << __LINE__ << ": " #expr " failed\n"; \
    std::exit(EXIT_FAILURE); \
} } while (false)
