#include "modcurses/args.hpp"

#include <algorithm>
#include <cstdlib>
#include <sstream>

using modcurses::detail::ArgBase;
using std::optional;
using std::size_t;
using std::string;
using std::vector;

namespace modcurses {
namespace detail {

// ---------------------------------------------------------------- conversion

bool convert_value(std::string_view text, string& out, string*) {
    out.assign(text);
    return true;
}

bool convert_value(std::string_view text, int& out, string* error) {
    int parsed = 0;
    const char* begin = text.data();
    const char* end = text.data() + text.size();
    const auto res = std::from_chars(begin, end, parsed);

    if (res.ec != std::errc{} || (res.ptr != end)) {
        if (error) {
            *error = "expected an integer, got '" + string{text} + "'";
        }
        return false;
    }

    out = parsed;
    return true;
}

bool convert_value(std::string_view text, double& out, string* error) {
    const string owned{text};  // both paths below need a contiguous buffer
    bool ok = false;
    double parsed = 0.0;

#if defined(__cpp_lib_to_chars)
    const char* begin = owned.data();
    const char* end = owned.data() + owned.size();
    const auto res = std::from_chars(begin, end, parsed);
    ok = res.ec == std::errc{} && (res.ptr == end);
#else
    // libstdc++ only gained floating-point from_chars in GCC 11. strtod is
    // the fallback, and it is locale-independent HERE for a reason worth
    // knowing: App parses arguments before the terminal calls
    // setlocale(LC_ALL, ""), so LC_NUMERIC is still "C" and the decimal point
    // is still '.'.
    char* stop = nullptr;
    parsed = std::strtod(owned.c_str(), &stop);
    ok = (stop != nullptr) && (*stop == '\0') && !owned.empty();
#endif

    if (!ok) {
        if (error) {
            *error = "expected a number, got '" + owned + "'";
        }
        return false;
    }
    out = parsed;
    return true;
}

bool convert_value(std::string_view text, bool& out, string* error) {
    if ((text == "1") || (text == "true") || (text == "yes") || (text == "on")) {
        out = true;
        return true;
    }

    if ((text == "0") || (text == "false") || (text == "no") || (text == "off")) {
        out = false;
        return true;
    }

    if (error) {
        *error = "expected true or false, got '" + string{text} + "'";
    }

    return false;
}

const char* type_name_of(const string*) { return "string"; }
const char* type_name_of(const int*) { return "int"; }
const char* type_name_of(const double*) { return "number"; }
const char* type_name_of(const bool*) { return "bool"; }

string default_text_of(const string& v) { return v; }
string default_text_of(int v) { return std::to_string(v); }

string default_text_of(double v) {
    // std::to_string on a double gives "4.000000"; trim it back to something
    // a help screen can show.
    std::ostringstream out;
    out.imbue(std::locale::classic());
    out << v;
    return out.str();
}

string default_text_of(bool v) {
    string text = "false";
    if (v) {
        text = "true";
    }
    return text;
}

}  // namespace detail

// ----------------------------------------------------------------- ArgParser

ArgParser::ArgParser(string program, string version, string description)
    : program_(std::move(program)),
      version_(std::move(version)),
      description_(std::move(description)) {
    // Registered first so a user-declared -h or --version wins the lookup
    // (find_* returns the first match, and these sit at the front only for
    // help-text ordering - see options(), which moves them to the end).
    help_arg_ = &flag('h', "help", "show this help and exit");

    if (!version_.empty()) {
        version_arg_ = &flag('V', "version", "show the version and exit");
    }
}

Arg<bool>& ArgParser::flag(char short_name, string long_name, string help) {
    auto owned = std::make_unique<Arg<bool>>();
    Arg<bool>& ref = *owned;
    ref.short_name = short_name;
    ref.long_name = std::move(long_name);
    ref.help_text = std::move(help);
    ref.takes_value = false;
    args_.push_back(std::move(owned));
    return ref;
}

Arg<bool>& ArgParser::flag(string long_name, string help) {
    return flag('\0', std::move(long_name), std::move(help));
}

ArgBase* ArgParser::find_long(std::string_view name) const {
    for (const auto& a : args_) {
        if (!a->is_positional && (a->long_name == name)) {
            return a.get();
        }
    }

    return nullptr;
}

ArgBase* ArgParser::find_short(char c) const {
    for (const auto& a : args_) {
        if (!a->is_positional && (a->short_name == c) && (c != '\0')) {
            return a.get();
        }
    }

    return nullptr;
}

vector<ArgBase*> ArgParser::positionals() const {
    vector<ArgBase*> out;

    for (const auto& a : args_) {
        if (a->is_positional) {
            out.push_back(a.get());
        }
    }

    return out;
}

vector<ArgBase*> ArgParser::options() const {
    // Declaration order, except that the built-in --help and --version are
    // listed last however early they were registered.
    vector<ArgBase*> out;

    for (const auto& a : args_) {
        if (!a->is_positional && (a.get() != help_arg_) && (a.get() != version_arg_)) {
            out.push_back(a.get());
        }
    }

    if (help_arg_) {
        out.push_back(help_arg_);
    }

    if (version_arg_) {
        out.push_back(version_arg_);
    }

    return out;
}

ParseResult ArgParser::error(string message) {
    ParseResult r;
    r.ok = false;
    r.exit_code = 2;  // the conventional shell code for a usage error
    r.message = "error: " + std::move(message);
    return r;
}

namespace {

// --help and --version: print the text and stop, successfully.
ParseResult exit_with(string message) {
    ParseResult r;
    r.exit_requested = true;
    r.exit_code = 0;
    r.message = std::move(message);
    return r;
}

}  // namespace

optional<ParseResult> ArgParser::assign_value(ArgBase& target,
                                                   const string& value) {
    optional<ParseResult> failure;
    string convert_error;

    if (!target.assign(value, &convert_error)) {
        failure = error(target.display_name() + ": " + convert_error);
    }

    return failure;
}

// --long, --long=value, --long value
ArgParser::OptionStep ArgParser::parse_long(const string& token, const string* next) {
    OptionStep step;
    string name = token.substr(2);
    optional<string> inline_value;
    if (const auto eq = name.find('='); eq != string::npos) {
        inline_value = name.substr(eq + 1);
        name = name.substr(0, eq);
    }

    ArgBase* target = find_long(name);
    if (target == nullptr) {
        step.failure = error("unknown option '--" + name + "'");
    }
    else if (!target->takes_value) {
        if (inline_value) {
            step.failure = error("--" + name + " does not take a value");
        }
        else {
            target->assign_flag();
        }
    }
    else if (inline_value) {
        step.failure = assign_value(*target, *inline_value);
    }
    else if (next == nullptr) {
        step.failure = error(target->display_name() + ": expected a value");
    }
    else {
        step.taken = 1;
        step.failure = assign_value(*target, *next);
    }
    return step;
}

// -s, -svalue, -s value, -abc
ArgParser::OptionStep ArgParser::parse_short(const string& token, const string* next) {
    OptionStep step;
    bool bundle_open = true;

    for (size_t c = 1; bundle_open && !step.failure && (c < token.size()); ++c) {
        ArgBase* target = find_short(token[c]);
        if (target == nullptr) {
            step.failure = error("unknown option '-" + string(1, token[c]) + "'");
        }
        else if (!target->takes_value) {
            target->assign_flag();  // keep unbundling: -abc
        }
        else {
            // An option that takes a value ends the bundle: the rest of
            // the token is its value, or the next token is.
            bundle_open = false;
            if (c + 1 < token.size()) {
                step.failure = assign_value(*target, token.substr(c + 1));
            }
            else if (next == nullptr) {
                step.failure = error(target->display_name() + ": expected a value");
            }
            else {
                step.taken = 1;
                step.failure = assign_value(*target, *next);
            }
        }
    }

    return step;
}

optional<ParseResult> ArgParser::builtin_exit() const {
    optional<ParseResult> exit;

    if ((help_arg_ != nullptr) && help_arg_->value()) {
        exit = exit_with(help_text());
    }
    else if ((version_arg_ != nullptr) && version_arg_->value()) {
        exit = exit_with(version_text());
    }

    return exit;
}

// The first required argument that the command line left out, in
// declaration order.
optional<ParseResult> ArgParser::missing_required() const {
    optional<ParseResult> failure;

    for (const auto& a : args_) {
        const bool missing = a->is_required && !a->was_present;
        if (missing && !failure) {
            if (a->is_positional) {
                failure = error("missing required argument '" + a->long_name + "'");
            }
            else {
                failure = error("missing required option '" + a->display_name() + "'");
            }
        }
    }

    return failure;
}

ParseResult ArgParser::parse(int argc, char** argv) {
    vector<string> tokens;
    for (int i = 1; i < argc; ++i) {
        tokens.emplace_back(argv[i]);  // argv[0] ignored
    }
    return parse(tokens);
}

ParseResult ArgParser::parse(const vector<string>& tokens) {
    // Re-parsing is legal: start from a clean slate rather than accumulating.
    for (auto& a : args_) {
        a->was_present = false;
    }

    const auto pos_args = positionals();
    size_t next_positional = 0;
    bool only_positionals = false;

    const auto take_positional = [&](const string& text) {
        optional<ParseResult> failure;
        if (next_positional >= pos_args.size()) {
            failure = error("unexpected argument '" + text + "'");
        }
        else {
            failure = assign_value(*pos_args[next_positional++], text);
        }
        return failure;
    };

    // A failure ends the parse at once; so does --help or --version.
    optional<ParseResult> verdict;
    for (size_t i = 0; !verdict && (i < tokens.size()); ++i) {
        const string& token = tokens[i];
        const string* next = nullptr;
        if (i + 1 < tokens.size()) {
            next = &tokens[i + 1];
        }

        if (only_positionals) {
            verdict = take_positional(token);
        }
        else if (token == "--") {
            only_positionals = true;  // everything after this is positional, even "-x"
        }
        else if ((token.size() > 2) && (token[0] == '-') && (token[1] == '-')) {
            const OptionStep step = parse_long(token, next);
            verdict = step.failure;
            i += step.taken;
        }
        else if ((token.size() > 1) && (token[0] == '-')) {
            const OptionStep step = parse_short(token, next);
            verdict = step.failure;
            i += step.taken;
        }
        else {
            verdict = take_positional(token);  // a bare "-" or anything else
        }
    }

    // The built-ins are checked before anything is reported as missing.
    if (!verdict) {
        verdict = builtin_exit();
    }
    if (!verdict) {
        verdict = missing_required();
    }

    ParseResult result{};
    if (verdict) {
        result = *verdict;
    }
    return result;
}

// -------------------------------------------------------------- generated text

string ArgParser::usage_line() const {
    string out = "Usage: " + program_;

    if (!options().empty()) {
        out += " [options]";
    }

    for (const ArgBase* p : positionals()) {
        out += ' ';
        if (p->is_required) {
            out += "<" + p->long_name + ">";
        }
        else {
            out += "[<" + p->long_name + ">]";
        }
    }

    return out;
}

string ArgParser::version_text() const {
    if (version_.empty()) {
        return program_;
    }
    return program_ + " " + version_;
}

namespace {

// Left column of an option's row, so the two tables share one alignment.
string option_label(const ArgBase& a) {
    string label;

    if (a.short_name != '\0') {
        label += '-';
        label += a.short_name;
        if (!a.long_name.empty()) {
            label += ", ";
        }
    }
    else {
        label += "    ";
    }

    if (!a.long_name.empty()) {
        label += "--" + a.long_name;
    }

    if (a.takes_value) {
        label += " <" + a.metavar() + ">";
    }

    return label;
}

// One row of a help table. A label wider than the column gets a line of its
// own rather than pushing the description off the right-hand edge.
string help_row(const string& label, const ArgBase& a, size_t width) {
    string row = "  " + label;

    if (label.size() > width) {
        row += "\n  " + string(width, ' ');
    }
    else {
        row += string(width - label.size(), ' ');
    }

    row += "  " + a.help_text;

    if (a.has_default()) {
        row += " (default: " + a.default_text() + ")";
    }

    return row + "\n";
}

}  // namespace

string ArgParser::help_text() const {
    const auto pos_args = positionals();
    const auto opt_args = options();

    size_t width = 0;
    for (const ArgBase* a : pos_args) {
        width = std::max(width, a->long_name.size());
    }
    for (const ArgBase* a : opt_args) {
        width = std::max(width, option_label(*a).size());
    }
    // Wide labels get their own line rather than pushing every description off
    // the right-hand edge.
    width = std::min<size_t>(width, 28);

    string out;
    if (!description_.empty()) {
        out += version_text() + " - " + description_ + "\n\n";
    }
    out += usage_line() + "\n";

    if (!pos_args.empty()) {
        out += "\nArguments:\n";
        for (const ArgBase* a : pos_args) {
            out += help_row(a->long_name, *a, width);
        }
    }
    if (!opt_args.empty()) {
        out += "\nOptions:\n";
        for (const ArgBase* a : opt_args) {
            out += help_row(option_label(*a), *a, width);
        }
    }
    if (!epilog_.empty()) {
        out += "\n" + epilog_ + "\n";
    }
    return out;
}

}  // namespace modcurses
