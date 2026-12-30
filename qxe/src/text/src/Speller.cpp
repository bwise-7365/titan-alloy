#include <qxe/text/Speller.hpp>
#include <hunspell.hxx>

namespace qxe::text {
struct Speller::Data {
    Hunspell hunspell;
};

Speller::Speller(std::unique_ptr<Data> data) : data_(std::move(data)) {}
Speller::Speller(Speller&&) noexcept = default;
Speller& Speller::operator=(Speller&&) noexcept = default;
Speller::~Speller() = default;

base::Result<Speller> Speller::load(const base::Path& dictionary) {
    auto rules = dictionary;
    rules.replace_extension(".aff");

    // Hunspell itself would say nothing about a missing file.
    for (const auto& path : {rules, dictionary}) {
        if (const auto readable = base::readFile(path); !readable) {
            return base::Error{readable.error()};
        }
    }

    // It takes UTF-8 names. See cmake/PatchHunspell.cmake.
    return Speller(std::unique_ptr<Data>(
        new Data{Hunspell(base::toUtf8(rules).c_str(), base::toUtf8(dictionary).c_str())}));
}

const std::string& Speller::encoding() const {
    return data_->hunspell.get_dict_encoding();
}

bool Speller::knows(const std::string& word) const {
    return data_->hunspell.spell(word);
}

std::vector<std::string> Speller::suggest(const std::string& word) const {
    return data_->hunspell.suggest(word);
}

void Speller::add(const std::string& word) {
    data_->hunspell.add(word);
}
} // namespace qxe::text
