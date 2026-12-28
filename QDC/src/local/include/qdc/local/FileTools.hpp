#pragma once

#include <qdc/app/FileTools.hpp>

namespace qdc::local {
class FileTools final : public app::IFileTools {
public:
    app::FileReply run(const app::FileTask&, std::stop_token) const override;
};
} // namespace qdc::local
