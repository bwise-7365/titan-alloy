// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#include "PaneColors.hpp"
#include <algorithm>
#include <cmath>

using std::optional;
using std::uint32_t;

namespace qdc::ui {
using app::FilePanelPreferences;
using app::InactiveBackground;

namespace {
constexpr double minimumContrast = 4.5; // WCAG level AA for ordinary text
constexpr int stripeStrength = 8;

// The colors of the ordinary rows, the alternate rows and the text on both.
struct RowColors {
    QColor background;
    QColor stripe;
    QColor text;
};

bool isDark(const QColor& color) {
    return color.lightness() < 128;
}

double linear(double channel) {
    if (channel <= 0.04045) {
        return channel / 12.92;
    }

    return std::pow((channel + 0.055) / 1.055, 2.4);
}

double luminance(const QColor& color) {
    return 0.2126 * linear(color.redF()) + 0.7152 * linear(color.greenF()) + 0.0722 * linear(color.blueF());
}

// The text must be readable on both kinds of row, so the worse one counts.
double leastContrast(const RowColors& rows, const QColor& text) {
    return std::min(contrast(rows.background, text), contrast(rows.stripe, text));
}

void setHighlight(QPalette& colors, bool active) {
    const bool dark = isDark(colors.color(QPalette::Base));
    QColor highlight("#e1e7ef");
    QColor text("#10223b");

    if (dark) {
        highlight = QColor("#38414c");
        text = Qt::white;
    }

    if (active) {
        highlight = dark ? QColor("#164d80") : QColor("#cde4ff");
    }

    colors.setColor(QPalette::Highlight, highlight);
    colors.setColor(QPalette::HighlightedText, text);
}

// The background that the user chose for this pane, if any.
optional<uint32_t> chosenBackground(const FilePanelPreferences& panels, bool active) {
    const bool matchActive = (panels.inactiveBackground == InactiveBackground::MatchActive) && !panels.inactiveColor;

    if (active || matchActive) {
        return panels.activeColor;
    }

    return panels.inactiveColor;
}

QColor automaticBackground(const QColor& base, const QColor& text, InactiveBackground style, bool active) {
    if (!active && (style == InactiveBackground::Muted)) {
        return blend(base, text, 10);
    }

    const bool warm = !active && (style == InactiveBackground::PaleOrange);

    if (isDark(base)) {
        const QColor tint(warm ? "#a36436" : "#28796f");
        return blend(base, tint, 18);
    }

    const QColor tint(warm ? "#ffcd9c" : "#a5dfd8");
    return blend(base, tint, 20);
}

QColor stripeFor(const QColor& background) {
    const QColor tint(isDark(background) ? "#a0a0a0" : "#606060");
    return blend(background, tint, stripeStrength);
}

// Keeps the text color if it is readable. Otherwise uses black or white.
RowColors readable(RowColors rows) {
    if (leastContrast(rows, rows.text) >= minimumContrast) {
        return rows;
    }

    const auto black = leastContrast(rows, Qt::black);
    const auto white = leastContrast(rows, Qt::white);
    bool useBlack = black >= white;

    if (std::max(black, white) < minimumContrast) {
        // Neither suits both rows. Choose for the background, and then move the
        // stripe away from the text.
        useBlack = contrast(rows.background, Qt::black) >= contrast(rows.background, Qt::white);
        rows.stripe = blend(rows.background, useBlack ? Qt::white : Qt::black, stripeStrength);
    }

    rows.text = useBlack ? Qt::black : Qt::white;
    return rows;
}
}

QColor blend(const QColor& from, const QColor& towards, int percent) {
    const auto mix = [percent](int base, int tint) { return (base * (100 - percent) + tint * percent) / 100; };
    return {mix(from.red(), towards.red()), mix(from.green(), towards.green()), mix(from.blue(), towards.blue())};
}

double contrast(const QColor& first, const QColor& second) {
    const auto [darker, lighter] = std::minmax({luminance(first), luminance(second)});
    return (lighter + 0.05) / (darker + 0.05);
}

QPalette paneColors(QPalette system, const FilePanelPreferences& panels, optional<uint32_t> textColor, bool active) {
    auto colors = std::move(system);
    setHighlight(colors, active);
    const auto chosen = chosenBackground(panels, active);

    for (auto group : {QPalette::Active, QPalette::Inactive, QPalette::Disabled}) {
        RowColors rows{{}, {}, colors.color(group, QPalette::Text)};

        if (chosen) {
            rows.background = QColor::fromRgb(*chosen);
        }
        else {
            rows.background = automaticBackground(colors.color(group, QPalette::Base), rows.text,
                                                  panels.inactiveBackground, active);
        }

        rows.stripe = stripeFor(rows.background);

        if (textColor) {
            rows.text = QColor::fromRgb(*textColor);
        }

        // Without a chosen color, the system's own text color is left alone.
        if (chosen || textColor) {
            rows = readable(rows);
            colors.setColor(group, QPalette::Text, rows.text);
        }

        colors.setColor(group, QPalette::Base, rows.background);
        colors.setColor(group, QPalette::AlternateBase, rows.stripe);
    }

    return colors;
}
} // namespace qdc::ui

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
