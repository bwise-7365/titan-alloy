// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#pragma once

#include <qdc/domain/Location.hpp>
#include <QString>

namespace qdc::ui {
// For showing only. A name that is not valid Unicode loses information here.
QString displayPath(const domain::Path&);
QString displayLocation(const domain::Location&);

// The path that the user typed. It reverses displayPath().
domain::Path inputPath(const QString&);
} // namespace qdc::ui

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
