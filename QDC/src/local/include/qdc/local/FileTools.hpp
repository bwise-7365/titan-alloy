// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#pragma once

#include <qdc/app/FileTools.hpp>

namespace qdc::local {
// Reads and saves documents, searches folders and compares them. Problems come
// back as text for the user, not as exceptions.
class FileTools final : public app::IFileTools {
public:
    app::FileReply run(const app::FileTask&, std::stop_token) const override;
};
} // namespace qdc::local

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
