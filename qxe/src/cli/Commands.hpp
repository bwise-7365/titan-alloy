#pragma once

#include "ExitCode.hpp"

namespace CLI {
class App;
}

namespace qxe::cli {
// Each adds one subcommand that stores its outcome in "exit" when it runs.
void addValidate(CLI::App& cli, ExitCode& exit);
void addFormat(CLI::App& cli, ExitCode& exit);
void addXPath(CLI::App& cli, ExitCode& exit);
void addXslt(CLI::App& cli, ExitCode& exit);
void addDtdToSchema(CLI::App& cli, ExitCode& exit);
void addStyle(CLI::App& cli, ExitCode& exit);
void addSpell(CLI::App& cli, ExitCode& exit);
} // namespace qxe::cli
