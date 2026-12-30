#pragma once

#include <qxe/xml/Source.hpp>
#include <string>
#include <vector>

namespace qxe::xml {
// One entry in a rule file, as written.
struct StyleRule {
    std::string report;
    // A Perl-style regular expression.
    std::string find;
    // May use \1. Empty if there is nothing to suggest.
    std::string replace;
    bool matchCase = false;
    // Give the new text the capitals of the old.
    bool adjustCase = false;
    // Only a person can tell whether the change is right.
    bool tentative = false;
};

// A rule file in the format of XML Copy Editor. Its word lists are ignored,
// as spelling is checked with a dictionary instead.
struct Ruleset {
    std::string title;
    std::vector<StyleRule> rules;
    // Names of other files.
    std::vector<std::string> includes;
    std::vector<std::string> excludes;
};

base::Result<Ruleset> readRuleset(const Source& source);
} // namespace qxe::xml
