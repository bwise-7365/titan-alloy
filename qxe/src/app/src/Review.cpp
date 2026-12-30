#include <qxe/app/Review.hpp>
#include <qxe/text/Speller.hpp>
#include <qxe/xml/Encoding.hpp>
#include <qxe/xml/Prose.hpp>
#include <qxe/xml/Ruleset.hpp>
#include <algorithm>
#include <array>
#include <mutex>
#include <set>

namespace qxe::app {
namespace {
using namespace std::chrono_literals;

// Nobody has to wait for this, but it should not go on for ever.
constexpr auto mostTime = 10s;

bool isUpper(char ch) {
    return (ch >= 'A') && (ch <= 'Z');
}

bool isLower(char ch) {
    return (ch >= 'a') && (ch <= 'z');
}

// "\1" becomes "${1}", and a dollar sign has no special meaning.
std::string perlSyntax(std::string_view replace) {
    std::string result;

    for (std::size_t i = 0; i < replace.size(); ++i) {
        const char next = (i + 1 < replace.size()) ? replace[i + 1] : '\0';

        if (replace[i] == '$') {
            result += "$$";
        }
        else if (replace[i] != '\\') {
            result += replace[i];
        }
        else if ((next >= '0') && (next <= '9')) {
            const auto end = std::min(replace.find_first_not_of("0123456789", i + 1), replace.size());
            result += "${" + std::string(replace.substr(i + 1, end - i - 1)) + '}';
            i = end - 1;
        }
        else if ((next == 't') || (next == 'n') || (next == '\\')) {
            result += {'\\', next};
            ++i;
        }
        else {
            result += "\\\\";
        }
    }

    return result;
}

std::string withCaseOf(std::string_view model, std::string text) {
    const auto capitals = std::ranges::count_if(model, isUpper);

    if ((capitals > 1) && std::ranges::none_of(model, isLower)) {
        std::ranges::transform(text, text.begin(), [](char ch) { return isLower(ch) ? char(ch - 'a' + 'A') : ch; });
    }
    else if (!model.empty() && !text.empty() && isUpper(model.front()) && isLower(text.front())) {
        text.front() = char(text.front() - 'a' + 'A');
    }

    return text;
}

bool isWhole(std::string_view text) {
    return (text.find(xml::gapMark) == text.npos) && (text.find(xml::unknownMark) == text.npos);
}
}

struct StyleRules::Loading {
    StyleRules& target;
    std::set<std::string> done;

    // An error only for the file itself. The rest goes into the problems.
    std::optional<base::Error> load(const base::Path& path) {
        auto bytes = base::readFile(path);

        if (!bytes) {
            return base::Error{bytes.error()};
        }

        const auto file = xml::readRuleset({std::move(*bytes), path});

        if (!file) {
            return base::Error{file.error()};
        }

        done.insert(base::toUtf8(path.filename()));
        done.insert(file->excludes.begin(), file->excludes.end());

        if (target.title_.empty()) {
            target.title_ = file->title;
        }

        for (const auto& each : file->rules) {
            auto search = text::Search::compile(each.find, {each.matchCase, false, true});

            if (!search) {
                target.problems_.push_back(base::toUtf8(path.filename()) + ", rule \"" + each.report +
                                           "\": " + search.error());
                continue;
            }

            search->setTimeLimit(mostTime);
            target.rules_.push_back(
                {each.report, std::move(*search), perlSyntax(each.replace), each.adjustCase, each.tentative});
        }

        for (const auto& name : file->includes) {
            if (done.contains(name)) {
                continue;
            }

            auto other = path.parent_path() / base::pathFromUtf8(name);
            std::error_code error;

            if (!std::filesystem::exists(other, error)) {
                // The files that come with XML Copy Editor say "Default style.xml"
                // for Default_style.xml.
                auto renamed = name;
                std::ranges::replace(renamed, ' ', '_');

                if (done.contains(renamed)) {
                    continue;
                }

                other = path.parent_path() / base::pathFromUtf8(renamed);
            }

            if (const auto failed = load(other)) {
                target.problems_.push_back(failed->message);
            }
        }

        return {};
    }
};

base::Result<StyleRules> StyleRules::load(const base::Path& path) {
    StyleRules result;
    Loading loading{result, {}};

    if (auto error = loading.load(path)) {
        return *error;
    }

    return result;
}

Review StyleRules::check(std::string_view text, const std::stop_token& stop) const {
    const auto prose = xml::prose(text);
    Review review{{}, problems_};

    for (const auto& rule : rules_) {
        if (stop.stop_requested()) {
            break;
        }

        const auto changes = rule.search.each(prose.text, rule.replace);

        if (!changes) {
            review.problems.push_back("Rule \"" + rule.report + "\": " + changes.error());
            continue;
        }

        for (const auto& [match, changed, count] : *changes) {
            auto found = prose.text.substr(match.from, match.to - match.from);

            if (found.empty() || !isWhole(found)) {
                continue;
            }

            Remark remark{prose.source({match.from, match.to}), std::move(found), {}, rule.report, rule.tentative};

            if (!rule.replace.empty()) {
                remark.replacement = rule.adjustCase ? withCaseOf(remark.found, changed) : changed;

                if (*remark.replacement == remark.found) {
                    // It is right already.
                    continue;
                }
            }

            review.remarks.push_back(std::move(remark));
        }
    }

    std::ranges::stable_sort(review.remarks, {}, [](const Remark& each) { return each.place.from; });
    return review;
}

// Hunspell files have their own names for encodings.
std::string encodingName(const std::string& name) {
    if (name.starts_with("ISO8859")) {
        return "ISO-8859" + name.substr(7);
    }

    if (name.starts_with("microsoft-cp")) {
        return "windows-" + name.substr(12);
    }

    return name;
}

struct Spelling::Data {
    text::Speller speller;
    std::string encoding;
    std::string language;
    text::Search words;
    std::mutex mutex;
    // Most words come up again and again.
    std::map<std::string, bool, std::less<>> known;

    // Empty for a word that the dictionary cannot contain.
    [[nodiscard]] std::optional<std::string> encode(std::string word) const {
        if (const auto own = xml::encode(word, {encoding})) {
            return *own;
        }

        // Older encodings have only the straight apostrophe.
        for (std::size_t at = 0; (at = word.find("\xE2\x80\x99", at)) != word.npos;) {
            word.replace(at, 3, "'");
        }

        const auto own = xml::encode(word, {encoding});
        return own ? std::optional(*own) : std::nullopt;
    }

    bool knows(const std::string& word) {
        if (const auto found = known.find(word); found != known.end()) {
            return found->second;
        }

        const auto own = encode(word);
        const bool good = own && speller.knows(*own);
        known.emplace(word, good);
        return good;
    }
};

Spelling::Spelling(std::unique_ptr<Data> data) : data_(std::move(data)) {}
Spelling::~Spelling() = default;

base::Result<std::shared_ptr<Spelling>> Spelling::load(const base::Path& dictionary) {
    auto speller = text::Speller::load(dictionary);

    if (!speller) {
        return base::Error{speller.error()};
    }

    const auto encoding = encodingName(speller->encoding());

    if (!xml::isSupported(encoding)) {
        return base::Error{base::toUtf8(dictionary) + " uses an unknown encoding, " + encoding};
    }

    // Letters, with single apostrophes between them. The first two parts step
    // over addresses.
    auto words = text::Search::compile(R"((?:(?:https?|ftp)://|www\.)[^\s\x{FFFC}]+(*SKIP)(*FAIL))"
                                       R"(|[\w.+-]+@[\w.-]+(*SKIP)(*FAIL))"
                                       R"(|(?<![\w\x{FFFD}])\p{L}[\p{L}\p{M}]*+(?:['’]\p{L}[\p{L}\p{M}]*+)*+)"
                                       R"((?![\w\x{FFFD}]))",
                                       {true, false, true});

    if (!words) {
        return base::Error{words.error()};
    }

    words->setTimeLimit(mostTime);
    return std::shared_ptr<Spelling>(new Spelling(std::unique_ptr<Data>(new Data{
        std::move(*speller), encoding, base::toUtf8(dictionary.stem()), std::move(*words), {}, {}})));
}

Review Spelling::check(std::string_view text, const std::stop_token& stop) {
    const auto prose = xml::prose(text, data_->language);
    const auto words = data_->words.all(prose.text);
    Review review;

    if (!words) {
        review.problems.push_back(words.error());
        return review;
    }

    auto at = [&prose](const text::Match& match) { return prose.text.substr(match.from, match.to - match.from); };
    // Whether only markup is between the two, as in <b>W</b>ord.
    auto touches = [](const text::Match& a, const text::Match& b) { return a.to + xml::gapMark.size() == b.from; };
    const std::scoped_lock lock(data_->mutex);

    for (std::size_t i = 0; i < words->size(); ++i) {
        if (((i % 256) == 0) && stop.stop_requested()) {
            break;
        }

        const auto word = at((*words)[i]);

        if (data_->knows(word)) {
            continue;
        }

        // It may be only a part of a word.
        auto first = i;
        auto last = i;

        while ((first > 0) && (i - first < 8) && touches((*words)[first - 1], (*words)[first])) {
            --first;
        }

        while ((last + 1 < words->size()) && (last - i < 8) && touches((*words)[last], (*words)[last + 1])) {
            ++last;
        }

        bool part = false;

        for (auto from = first; (from <= i) && !part; ++from) {
            std::string joined;

            for (auto to = from; (to <= last) && !part; ++to) {
                joined += at((*words)[to]);
                part = (to >= i) && (to > from) && data_->knows(joined);
            }
        }

        if (!part) {
            review.remarks.push_back({prose.source({(*words)[i].from, (*words)[i].to}), word, {},
                                      "Not in the dictionary", true});
        }
    }

    return review;
}

std::vector<std::string> Spelling::suggest(const std::string& word) {
    const std::scoped_lock lock(data_->mutex);
    const auto own = data_->encode(word);
    std::vector<std::string> result;

    if (own) {
        for (const auto& each : data_->speller.suggest(*own)) {
            if (auto decoded = xml::decode(each, data_->encoding)) {
                result.push_back(std::move(decoded->text));
            }
        }
    }

    return result;
}

void Spelling::add(const std::string& word) {
    const std::scoped_lock lock(data_->mutex);

    if (const auto own = data_->encode(word)) {
        data_->speller.add(*own);
    }

    // This also covers a word that the dictionary cannot hold, but its other
    // forms, such as a capitalized one, have to be looked up again.
    data_->known.clear();
    data_->known.emplace(word, true);
}

std::map<std::string, base::Path> dictionariesIn(const std::vector<base::Path>& folders) {
    std::map<std::string, base::Path> result;

    for (const auto& folder : folders) {
        std::error_code error;

        for (std::filesystem::directory_iterator each(folder, error), end; !error && (each != end);
             each.increment(error)) {
            auto rules = each->path();
            std::error_code missing;

            if ((rules.extension() == ".dic") && std::filesystem::exists(rules.replace_extension(".aff"), missing)) {
                result.emplace(base::toUtf8(each->path().stem()), each->path());
            }
        }
    }

    return result;
}

base::Diagnostics toDiagnostics(const Review& review, std::string_view text, const std::string& file) {
    base::Diagnostics result;
    base::Position position{1, 1};
    std::size_t at = 0;

    for (const auto& each : review.problems) {
        result.push_back({base::Severity::Error, each, file, {}});
    }

    for (const auto& each : review.remarks) {
        for (; at < std::min(each.place.from, text.size()); ++at) {
            if (text[at] == '\n') {
                position = {position.line + 1, 1};
            }
            else if ((text[at] & 0xC0) != 0x80) {
                ++position.column;
            }
        }

        auto message = '"' + each.found + '"';

        if (each.replacement) {
            message += " -> \"" + *each.replacement + '"';
        }

        result.push_back({each.tentative ? base::Severity::Info : base::Severity::Warning,
                          message + ": " + each.message, file, position});
    }

    return result;
}
} // namespace qxe::app
