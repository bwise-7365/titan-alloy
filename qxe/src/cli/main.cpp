#include "Commands.hpp"
#include "Console.hpp"
#include <qxe/app/About.hpp>
#include <CLI/CLI.hpp>
#include <algorithm>
#include <exception>
#include <iostream>
#include <utility>

int main(int argc, char** argv) {
    using qxe::cli::ExitCode;
    const qxe::cli::ConsoleSetup console;
    CLI::App cli("QXE command line: check, transform and format XML", "qxe-cli");
    // Otherwise CLI11 takes the XPath "//title" for an option on Windows.
    cli.allow_windows_style_options(false);
    cli.set_version_flag("--version", [] { return qxe::app::versionReport("qxe-cli"); });
    cli.require_subcommand(1);
    cli.footer("Exit codes: 0 success, 1 problems in the document, 2 bad options or unusable files.");

    auto exit = ExitCode::Ok;
    qxe::cli::addValidate(cli, exit);
    qxe::cli::addFormat(cli, exit);
    qxe::cli::addXPath(cli, exit);
    qxe::cli::addXslt(cli, exit);
    qxe::cli::addDtdToSchema(cli, exit);
    qxe::cli::addStyle(cli, exit);
    qxe::cli::addSpell(cli, exit);

    try {
        auto arguments = qxe::cli::arguments(argc, argv);
        // CLI11 takes them from the back.
        std::ranges::reverse(arguments);
        cli.parse(std::move(arguments));
    }
    catch (const CLI::ParseError& error) {
        // --help and --version also arrive here, with exit code 0.
        return int((cli.exit(error) == 0) ? ExitCode::Ok : ExitCode::Failure);
    }
    catch (const std::exception& error) {
        std::cerr << "qxe-cli: " << error.what() << '\n';
        return int(ExitCode::Failure);
    }

    return int(exit);
}
