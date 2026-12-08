#ifndef USING15_H
#define USING15_H

#include <string>
#include <vector>

inline int joined(const std::vector<std::string>& parts) {
    std::string a = parts.at(0);
    std::string b = parts.at(1);
    std::string c = a + b;
    std::string d = c + a;
    std::string e = d + b;
    std::string f = e + c;
    return static_cast<int>(f.size());
}

inline int twice(const std::string& s) {
    std::string t = s + s;
    return static_cast<int>(t.size());
}

#endif
