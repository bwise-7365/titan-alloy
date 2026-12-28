#pragma once

#include <qdc/app/FileTools.hpp>

namespace qdc::local {
app::ComparisonResults compareDirectories(const app::CompareDirectories&, std::stop_token);
}
