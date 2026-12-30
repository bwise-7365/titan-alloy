#pragma once

#include <qxe/app/Check.hpp>
#include <string>
#include <vector>

namespace qxe::cli {
// UTF-8 console output and unaltered line ends, for as long as it exists.
class ConsoleSetup {
public:
    ConsoleSetup();
    ~ConsoleSetup();
    ConsoleSetup(const ConsoleSetup&) = delete;
    ConsoleSetup& operator=(const ConsoleSetup&) = delete;

private:
    unsigned int previous_ = 0;
};

// The arguments in UTF-8, without the program name. On Windows they come from the
// original command line, because argv has lost characters by the time main()
// gets it and MinGW has already expanded the wildcards in it.
std::vector<std::string> arguments(int argc, char** argv);

// Where the program is. Its data is beside it.
base::Path programFolder();

// Reads a file, or standard input for "-".
base::Result<xml::Source> openInput(const std::string& name);

// Windows shells leave wildcards to the program. Elsewhere this changes nothing.
std::vector<std::string> expandWildcards(const std::vector<std::string>& names);
} // namespace qxe::cli
