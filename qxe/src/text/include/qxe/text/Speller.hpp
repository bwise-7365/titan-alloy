#pragma once

#include <qxe/base/File.hpp>
#include <memory>
#include <string>
#include <vector>

namespace qxe::text {
// A Hunspell dictionary. Words are in its own encoding. One thread at a time.
class Speller {
public:
    // Takes the .dic file. The .aff file has to be beside it.
    static base::Result<Speller> load(const base::Path& dictionary);
    Speller(Speller&&) noexcept;
    Speller& operator=(Speller&&) noexcept;
    ~Speller();

    [[nodiscard]] const std::string& encoding() const;
    [[nodiscard]] bool knows(const std::string& word) const;
    // The likeliest first.
    [[nodiscard]] std::vector<std::string> suggest(const std::string& word) const;
    // Not kept in any file.
    void add(const std::string& word);

private:
    struct Data;
    explicit Speller(std::unique_ptr<Data> data);
    std::unique_ptr<Data> data_;
};
} // namespace qxe::text
