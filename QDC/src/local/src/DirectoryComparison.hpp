// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#pragma once

#include <qdc/app/FileTools.hpp>

namespace qdc::local {
// Compares two folders and everything below them. A folder that cannot be read
// becomes a result of its own and does not stop the rest.
app::ComparisonResults compareDirectories(const app::CompareDirectories&, std::stop_token);
}

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
