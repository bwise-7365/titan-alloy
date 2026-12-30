#pragma once

#include <qdc/domain/Location.hpp>
#include <QString>

namespace qdc::ui {
QString displayPath(const domain::Path&);
QString displayLocation(const domain::Location&);

// The path that the user typed. It reverses displayPath().
domain::Path inputPath(const QString&);
} // namespace qdc::ui
