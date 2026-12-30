#pragma once

#include <qxe/base/Diagnostic.hpp>
#include <qxe/text/Search.hpp>
#include <qxe/xml/Insert.hpp>
#include <map>
#include <memory>
#include <optional>
#include <stop_token>
#include <string>
#include <string_view>
#include <vector>

namespace qxe::app {
// A place in the prose of a document that someone should look at.
struct Remark {
    // In the document, with any references in it.
    xml::Range place;
    // Plain text, as a reader sees it.
    std::string found;
    std::optional<std::string> replacement;
    std::string message;
    // The replacement is only a guess.
    bool tentative = false;
};

struct Review {
    // In the order of the text.
    std::vector<Remark> remarks;
    // What could not be checked, and why.
    std::vector<std::string> problems;
};

// Style rules in the format of XML Copy Editor, with everything they include.
class StyleRules {
public:
    static base::Result<StyleRules> load(const base::Path& path);

    [[nodiscard]] const std::string& title() const { return title_; }
    [[nodiscard]] std::size_t size() const { return rules_.size(); }
    // Works for text that is not well-formed. A stop request takes effect
    // between two rules.
    [[nodiscard]] Review check(std::string_view text, const std::stop_token& stop = {}) const;

private:
    struct Rule {
        std::string report;
        text::Search search;
        std::string replace;
        bool adjustCase;
        bool tentative;
    };
    struct Loading;

    std::string title_;
    std::vector<Rule> rules_;
    std::vector<std::string> problems_;
};

// Checks words against a Hunspell dictionary. Safe to use from any thread.
class Spelling {
public:
    // The language is taken from the file name, such as en_US.dic.
    static base::Result<std::shared_ptr<Spelling>> load(const base::Path& dictionary);
    ~Spelling();

    // Leaves out elements in other languages, addresses, and words with digits.
    [[nodiscard]] Review check(std::string_view text, const std::stop_token& stop = {});
    [[nodiscard]] std::vector<std::string> suggest(const std::string& word);
    // Accepts it from now on, but does not store it.
    void add(const std::string& word);

private:
    struct Data;
    explicit Spelling(std::unique_ptr<Data> data);
    std::unique_ptr<Data> data_;
};

// The dictionaries in these folders, by name. The first folder wins.
std::map<std::string, base::Path> dictionariesIn(const std::vector<base::Path>& folders);

base::Diagnostics toDiagnostics(const Review& review, std::string_view text, const std::string& file);
} // namespace qxe::app
