// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#include "CopyNames.hpp"
#include "PathText.hpp"
#include <set>
#include <stdexcept>

using std::optional;

namespace qdc::ui {
using domain::Path;

namespace {
bool isFileName(const Path& path) {
    return !path.empty() && (path != ".") && (path != "..") && !path.has_parent_path();
}

Path edited(const QString& text, const Path& original) {
    if (text == displayPath(original)) {
        return original;
    }

    return inputPath(text);
}
}

CheckedNames checkNames(const app::CopyPlan& plan, const QString& folder, const QStringList& names) {
    if (static_cast<std::size_t>(names.size()) != plan.items.size()) {
        throw std::invalid_argument("Expected one name for each item");
    }

    CopyNames result{plan.destination, {}};

    if (folder != displayPath(plan.destination.path)) {
        result.destination = domain::localPath(inputPath(folder));
    }

    if (!result.destination.path.is_absolute()) {
        return BadFolder{};
    }

    const bool sameFolder = result.destination == plan.source;
    std::set<Path> used;

    for (std::size_t i = 0; i < plan.items.size(); ++i) {
        const auto& original = plan.items[i].name;
        const auto target = edited(names[static_cast<qsizetype>(i)], original);
        const bool ontoItself = sameFolder && (target == original);

        if (!isFileName(target) || ontoItself || !used.insert(target).second) {
            return BadName{i};
        }

        result.targets.push_back(target);
    }

    return result;
}

optional<Path> archivePath(const QString& text) {
    const auto path = inputPath(text);

    if (!path.is_absolute() || !isFileName(path.filename()) || !domain::supportedArchive(path.filename())) {
        return {};
    }

    return path;
}

optional<Path> replacementName(const QString& text, const Path& current) {
    const auto name = inputPath(text);

    if (!isFileName(name) || (name == current)) {
        return {};
    }

    return name;
}
} // namespace qdc::ui

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
