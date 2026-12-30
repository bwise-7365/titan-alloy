#include "Commands.hpp"
#include "Console.hpp"
#include "Json.hpp"
#include <qxe/app/Review.hpp>
#include <qxe/app/TextFile.hpp>
#include <qxe/xml/Catalog.hpp>
#include <qxe/xml/DtdToSchema.hpp>
#include <qxe/xml/Format.hpp>
#include <qxe/xml/Transform.hpp>
#include <qxe/xml/XPath.hpp>
#include <CLI/CLI.hpp>
#include <format>
#include <iostream>
#include <map>
#include <memory>

namespace qxe::cli {
namespace {
struct AccessOptions {
    bool external = false;
    std::string catalogFile;
    std::optional<xml::Catalog> catalog;

    void addTo(CLI::App& command) {
        command.add_flag("--allow-external", external, "Let the document load local files that it refers to");
        command.add_option("--catalog", catalogFile, "XML catalog that maps identifiers to local files");
    }

    // False, after reporting it, if the catalog cannot be used.
    bool prepare() {
        if (catalogFile.empty()) {
            return true;
        }

        auto loaded = xml::Catalog::load(base::pathFromUtf8(catalogFile));

        if (!loaded) {
            std::cerr << loaded.error() << '\n';
            return false;
        }

        catalog = std::move(*loaded);
        return true;
    }

    [[nodiscard]] xml::Access access() const { return {external, catalog ? &*catalog : nullptr}; }
};

void addFiles(CLI::App& command, std::vector<std::string>& files) {
    command.add_option("files", files, "XML files, or - for standard input (the default)");
}

void addReport(CLI::App& command, std::string& report) {
    command.add_option("--format", report, "How to print the results")
        ->check(CLI::IsMember({"text", "json"}))
        ->capture_default_str();
}

std::vector<std::string> inputs(const std::vector<std::string>& files) {
    return files.empty() ? std::vector<std::string>{"-"} : expandWildcards(files);
}

// Splits "name=value" pairs. CLI11 has already checked that "=" is there.
std::map<std::string, std::string> pairs(const std::vector<std::string>& values) {
    std::map<std::string, std::string> result;

    for (const auto& value : values) {
        const auto at = value.find('=');
        result.insert_or_assign(value.substr(0, at), value.substr(at + 1));
    }

    return result;
}

const CLI::Validator isPair(
    [](std::string& value) {
        const auto at = value.find('=');
        return ((at == value.npos) || (at == 0)) ? "expected name=value, got " + value : std::string();
    },
    "NAME=VALUE");

// Prints to standard output, or replaces the named file.
ExitCode deliver(const std::string& bytes, const std::string& file) {
    if (file.empty()) {
        std::cout << bytes << std::flush;
        return std::cout ? ExitCode::Ok : ExitCode::Failure;
    }

    if (const auto error = base::writeFile(base::pathFromUtf8(file), bytes)) {
        std::cerr << error->message << '\n';
        return ExitCode::Failure;
    }

    return ExitCode::Ok;
}

template <typename Range, typename Convert>
std::string jsonArray(const Range& range, Convert convert) {
    std::string result = "[";

    for (const auto& each : range) {
        result += (result.size() > 1 ? "," : "") + convert(each);
    }

    return result + ']';
}

struct ReviewOptions {
    std::vector<std::string> files;
    std::string report = "text";
};

// Prints what check(text) says about each file.
template <typename Check>
void review(const ReviewOptions& options, ExitCode& exit, Check check) {
    const bool json = options.report == "json";
    std::vector<std::string> entries;

    for (const auto& name : inputs(options.files)) {
        const auto source = openInput(name);
        const auto file = source ? app::textOf(source->bytes) : base::Result<app::TextFile>(base::Error{source.error()});

        if (!file) {
            std::cerr << name << ": " << file.error() << '\n';
            exit = ExitCode::Failure;
            continue;
        }

        const auto found = app::toDiagnostics(check(file->text), file->text, name);
        exit = worse(exit, found.empty() ? ExitCode::Ok : ExitCode::Problems);

        if (json) {
            entries.push_back(std::format(R"({{"file":{},"diagnostics":{}}})", jsonString(name), jsonArray(found, toJson)));
            continue;
        }

        for (const auto& each : found) {
            std::cout << base::toText(each) << '\n';
        }
    }

    if (json) {
        std::cout << jsonArray(entries, [](const auto& entry) { return entry; }) << '\n';
    }
}
}

void addValidate(CLI::App& cli, ExitCode& exit) {
    struct Options {
        std::vector<std::string> files;
        std::vector<std::string> grammars;
        bool declared = false;
        bool quiet = false;
        std::string report = "text";
        AccessOptions access;
    };
    auto options = std::make_shared<Options>();
    auto* command = cli.add_subcommand("validate", "Check that files are well-formed and, on request, valid");
    addFiles(*command, options->files);
    command->add_option("-s,--schema", options->grammars, "Validate against this .xsd, .rng or .dtd (repeatable)")
        ->allow_extra_args(false)
        ->check(CLI::Validator(
            [](std::string& name) {
                return app::grammarKind(base::pathFromUtf8(name)) ? std::string()
                                                                  : name + " is not a .xsd, .rng or .dtd file";
            },
            "FILE"));
    command->add_flag("-d,--declared", options->declared, "Validate against the DTD or schema that the file names");
    command->add_flag("-q,--quiet", options->quiet, "Do not list files without problems");
    addReport(*command, options->report);
    options->access.addTo(*command);

    command->callback([options, &exit] {
        if (!options->access.prepare()) {
            exit = ExitCode::Failure;
            return;
        }

        app::CheckOptions check{{}, options->declared, options->access.access()};

        for (const auto& name : options->grammars) {
            auto path = base::pathFromUtf8(name);

            if (const auto readable = base::readFile(path); !readable) {
                std::cerr << readable.error() << '\n';
                exit = ExitCode::Failure;
                return;
            }

            check.grammars.push_back(std::move(path));
        }

        const bool json = options->report == "json";
        std::vector<std::string> entries;

        for (const auto& name : inputs(options->files)) {
            const auto source = openInput(name);
            base::Diagnostics found;

            if (source) {
                found = app::check(*source, check);
                exit = worse(exit, base::hasErrors(found) ? ExitCode::Problems : ExitCode::Ok);
            }
            else {
                found.push_back({base::Severity::Error, source.error(), name, {}});
                exit = ExitCode::Failure;
            }

            const bool valid = !base::hasErrors(found);

            if (json) {
                entries.push_back(std::format(R"({{"file":{},"valid":{},"diagnostics":{}}})", jsonString(name), valid,
                                              jsonArray(found, toJson)));
                continue;
            }

            for (const auto& each : found) {
                (source ? std::cout : std::cerr) << base::toText(each) << '\n';
            }

            if (valid && !options->quiet) {
                std::cout << name << ": ok\n";
            }
        }

        if (json) {
            std::cout << jsonArray(entries, [](const auto& entry) { return entry; }) << '\n';
        }
    });
}

void addFormat(CLI::App& cli, ExitCode& exit) {
    struct Options {
        std::vector<std::string> files;
        unsigned int indent = 2;
        bool tabs = false;
        bool inPlace = false;
        std::string output;
    };
    auto options = std::make_shared<Options>();
    auto* command = cli.add_subcommand("format", "Re-indent files without touching their text");
    addFiles(*command, options->files);
    auto* indent = command->add_option("--indent", options->indent, "Spaces for each level")
                       ->check(CLI::Range(0, 16))
                       ->capture_default_str();
    command->add_flag("--tabs", options->tabs, "Indent with tabs")->excludes(indent);
    auto* inPlace = command->add_flag("-i,--in-place", options->inPlace, "Rewrite the files themselves");
    command->add_option("-o,--output", options->output, "Write to this file")->excludes(inPlace);

    command->callback([options, &exit] {
        const auto files = inputs(options->files);

        if ((files.size() > 1) && !options->inPlace) {
            throw CLI::ValidationError("files", "more than one file needs --in-place");
        }

        if (options->inPlace && (std::ranges::find(files, "-") != files.end())) {
            throw CLI::ValidationError("files", "--in-place needs file names");
        }

        const auto indentation = options->tabs ? std::string("\t") : std::string(options->indent, ' ');

        for (const auto& name : files) {
            const auto source = openInput(name);

            if (!source) {
                std::cerr << source.error() << '\n';
                exit = ExitCode::Failure;
                continue;
            }

            const auto formatted = xml::format(*source, indentation);

            if (!formatted) {
                std::cerr << formatted.error() << '\n';
                exit = worse(exit, ExitCode::Problems);
            }
            else if (!options->inPlace) {
                exit = worse(exit, deliver(*formatted, options->output));
            }
            else if (*formatted != source->bytes) {
                exit = worse(exit, deliver(*formatted, name));
            }
        }
    });
}

void addXPath(CLI::App& cli, ExitCode& exit) {
    struct Options {
        std::string expression;
        std::vector<std::string> files;
        std::vector<std::string> namespaces;
        std::string report = "text";
        AccessOptions access;
    };
    auto options = std::make_shared<Options>();
    auto* command = cli.add_subcommand("xpath", "Evaluate an XPath 1.0 expression. Exits with 1 if nothing matches");
    command->add_option("expression", options->expression, "For example //title or count(//item)")->required();
    addFiles(*command, options->files);
    command->add_option("-n,--ns", options->namespaces, "Bind a namespace prefix, as in --ns h=http://... (repeatable)")
        ->allow_extra_args(false)
        ->check(isPair);
    addReport(*command, options->report);
    options->access.addTo(*command);

    command->callback([options, &exit] {
        if (!options->access.prepare()) {
            exit = ExitCode::Failure;
            return;
        }

        const auto files = inputs(options->files);
        const bool json = options->report == "json";
        std::vector<std::string> entries;
        bool matched = false;

        for (const auto& name : files) {
            const auto source = openInput(name);

            if (!source) {
                std::cerr << source.error() << '\n';
                exit = ExitCode::Failure;
                continue;
            }

            const auto result =
                xml::evaluateXPath(*source, options->expression, pairs(options->namespaces), options->access.access());

            if (!result) {
                std::cerr << result.error() << '\n';
                exit = worse(exit, ExitCode::Problems);
                continue;
            }

            matched = matched || !result->matches.empty();

            if (json) {
                entries.push_back(std::format(
                    R"({{"file":{},"matches":{}}})", jsonString(name), jsonArray(result->matches, [](const auto& match) {
                        return std::format(R"({{"text":{},"path":{},"line":{}}})", jsonString(match.text),
                                           jsonString(match.path), match.position.line);
                    })));
                continue;
            }

            for (const auto& match : result->matches) {
                // Like grep, name the file only when there are several.
                std::cout << (files.size() > 1 ? name + ": " : "") << match.text << '\n';
            }
        }

        if (json) {
            std::cout << jsonArray(entries, [](const auto& entry) { return entry; }) << '\n';
        }

        if (!matched) {
            exit = worse(exit, ExitCode::Problems);
        }
    });
}

void addXslt(CLI::App& cli, ExitCode& exit) {
    struct Options {
        std::string stylesheet;
        std::string file = "-";
        std::vector<std::string> parameters;
        std::string output;
        AccessOptions access;
    };
    auto options = std::make_shared<Options>();
    auto* command = cli.add_subcommand("xslt", "Transform a file with an XSLT 1.0 stylesheet");
    command->add_option("stylesheet", options->stylesheet, "The .xsl file")->required();
    command->add_option("file", options->file, "The XML file, or - for standard input (the default)");
    command->add_option("-p,--param", options->parameters, "Set a stylesheet parameter to a string (repeatable)")
        ->allow_extra_args(false)
        ->check(isPair);
    command->add_option("-o,--output", options->output, "Write to this file");
    options->access.addTo(*command);

    command->callback([options, &exit] {
        const auto stylesheet = base::pathFromUtf8(options->stylesheet);

        if (!options->access.prepare()) {
            exit = ExitCode::Failure;
            return;
        }

        if (const auto readable = base::readFile(stylesheet); !readable) {
            std::cerr << readable.error() << '\n';
            exit = ExitCode::Failure;
            return;
        }

        const auto source = openInput(options->file);

        if (!source) {
            std::cerr << source.error() << '\n';
            exit = ExitCode::Failure;
            return;
        }

        const auto result =
            xml::transform(*source, stylesheet, pairs(options->parameters), options->access.access());

        for (const auto& each : result.diagnostics) {
            std::cerr << base::toText(each) << '\n';
        }

        exit = result.output ? deliver(*result.output, options->output) : ExitCode::Problems;
    });
}

void addDtdToSchema(CLI::App& cli, ExitCode& exit) {
    struct Options {
        std::string dtd;
        std::vector<std::string> namespaces;
        std::string output;
        AccessOptions access;
    };
    auto options = std::make_shared<Options>();
    auto* command = cli.add_subcommand("dtd2xsd", "Convert a DTD to an XML Schema");
    command->add_option("dtd", options->dtd, "The .dtd file")->required();
    command->add_option("-n,--ns", options->namespaces, "Say what a prefix in the DTD stands for (repeatable)")
        ->allow_extra_args(false)
        ->check(isPair);
    command->add_option("-o,--output", options->output,
                        "Write to this file, and beside it one for each further namespace");
    options->access.addTo(*command);

    command->callback([options, &exit] {
        const auto dtd = base::pathFromUtf8(options->dtd);

        if (!options->access.prepare()) {
            exit = ExitCode::Failure;
            return;
        }

        if (const auto readable = base::readFile(dtd); !readable) {
            std::cerr << readable.error() << '\n';
            exit = ExitCode::Failure;
            return;
        }

        const auto output = base::pathFromUtf8(options->output.empty() ? "schema.xsd" : options->output);
        const auto converted = xml::convertDtd(dtd, base::toUtf8(output.filename()), pairs(options->namespaces),
                                               options->access.access());

        for (const auto& each : converted.diagnostics) {
            std::cerr << base::toText(each) << '\n';
        }

        if (converted.files.empty()) {
            exit = ExitCode::Problems;
        }
        else if (!options->output.empty()) {
            if (const auto error = xml::writeSchemas(converted, output)) {
                std::cerr << error->message << '\n';
                exit = ExitCode::Failure;
            }
        }
        else if (converted.files.size() > 1) {
            std::cerr << "This DTD has several namespaces and needs several files. Name the first one with --output\n";
            exit = ExitCode::Failure;
        }
        else {
            exit = deliver(converted.files.front().text, {});
        }
    });
}

void addStyle(CLI::App& cli, ExitCode& exit) {
    struct Options : ReviewOptions {
        std::string rules;
    };
    auto options = std::make_shared<Options>();
    auto* command = cli.add_subcommand("style", "Check the text of files against style rules");
    addFiles(*command, options->files);
    command->add_option("-r,--rules", options->rules, "Rule file in the format of XML Copy Editor (default: Basics.xml)");
    addReport(*command, options->report);

    command->callback([options, &exit] {
        const auto rules = app::StyleRules::load(options->rules.empty() ? programFolder() / "rulesets" / "Basics.xml"
                                                                        : base::pathFromUtf8(options->rules));

        if (!rules) {
            std::cerr << rules.error() << '\n';
            exit = ExitCode::Failure;
            return;
        }

        review(*options, exit, [&rules](const std::string& text) { return rules->check(text); });
    });
}

void addSpell(CLI::App& cli, ExitCode& exit) {
    struct Options : ReviewOptions {
        std::string dictionary = "en_US";
    };
    auto options = std::make_shared<Options>();
    auto* command = cli.add_subcommand("spell", "Check the spelling in the text of files");
    addFiles(*command, options->files);
    command->add_option("-d,--dictionary", options->dictionary,
                        "Hunspell .dic file, or the name of one in the dictionaries folder")
        ->capture_default_str();
    addReport(*command, options->report);

    command->callback([options, &exit] {
        const auto known = app::dictionariesIn({programFolder() / "dictionaries"});
        const auto named = known.find(options->dictionary);
        const auto spelling =
            app::Spelling::load((named == known.end()) ? base::pathFromUtf8(options->dictionary) : named->second);

        if (!spelling) {
            std::cerr << spelling.error() << '\n';
            exit = ExitCode::Failure;
            return;
        }

        review(*options, exit, [&spelling](const std::string& text) { return (*spelling)->check(text); });
    });
}
} // namespace qxe::cli
