// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#include "PathText.hpp"
#include <QDir>

namespace qdc::ui {
using domain::Path;

QString displayPath(const Path& path) {
#ifdef _WIN32
    return QString::fromStdWString(path.native());
#else
    return QString::fromUtf8(path.native().data(), path.native().size());
#endif
}

QString displayLocation(const domain::Location& location) {
    auto display = displayPath(location.path);

    if (location.archive) {
        for (const auto& container : location.archive->containers) {
            display += "!/" + QDir::fromNativeSeparators(displayPath(container));
        }
        display += "!/" + QDir::fromNativeSeparators(displayPath(location.archive->directory));
    }

    return display;
}

Path inputPath(const QString& text) {
#ifdef _WIN32
    return Path(text.toStdWString()).make_preferred();
#else
    return Path(text.toUtf8().toStdString());
#endif
}
} // namespace qdc::ui

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
