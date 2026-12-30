#pragma once

#include <qxe/base/File.hpp>
#include <QDir>
#include <QString>

// The lower layers use UTF-8 and std::filesystem, Qt uses QString.
namespace qxe::gui {
inline QString toQt(std::string_view text) {
    return QString::fromUtf8(text.data(), qsizetype(text.size()));
}

inline QString toQt(const base::Path& path) {
    return QDir::toNativeSeparators(toQt(std::string_view(base::toUtf8(path))));
}

inline base::Path toPath(const QString& name) {
    return base::pathFromUtf8(name.toStdString());
}
} // namespace qxe::gui
