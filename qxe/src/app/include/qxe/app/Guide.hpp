#pragma once

#include <qxe/app/Check.hpp>
#include <qxe/xml/Vocabulary.hpp>
#include <memory>
#include <set>
#include <stop_token>
#include <string>
#include <vector>

namespace qxe::app {
// What an editor can suggest for one document.
struct Guide {
    std::vector<xml::Vocabulary> grammars;
    // There is no usable grammar, so these are the names in the text itself.
    bool fromText = false;
    // Includes the five that need no declaration.
    std::set<std::string> entities;
    // What it was made from.
    std::string key;
};

// Reads the same grammars that check() would use. Gives back the previous
// guide if those have not changed. The files that a grammar includes are not
// looked at for that. The text need not be well-formed.
std::shared_ptr<const Guide> guide(const xml::Source& source, const CheckOptions& options,
                                   std::shared_ptr<const Guide> previous = {}, const std::stop_token& stop = {});
} // namespace qxe::app
