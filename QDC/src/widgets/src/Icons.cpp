// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#include "Icons.hpp"
#include <QApplication>
#include <QPainter>
#include <QPalette>

namespace qdc::ui {
QIcon icon(Glyph glyph) {
    QIcon result;

    for (int scale : {1, 2, 3}) {
        QPixmap canvas(20 * scale, 20 * scale);
        canvas.fill(Qt::transparent);
        QPainter p(&canvas);
        p.scale(scale, scale);
        p.setRenderHint(QPainter::Antialiasing);
        const auto ink = QApplication::palette().color(QPalette::WindowText);
        p.setPen(QPen(ink, 1.65, Qt::SolidLine, Qt::RoundCap, Qt::RoundJoin));
        auto line = [&](std::initializer_list<QPointF> points) {
            p.drawPolyline(points.begin(), static_cast<int>(points.size()));
        };
        switch (glyph) {
        case Glyph::Folder:
            p.setPen(Qt::NoPen);
            p.setBrush(QColor("#d2891d"));
            p.drawRoundedRect(QRectF(1, 3, 8, 6), 1.6, 1.6);
            p.drawRoundedRect(QRectF(1, 5, 18, 12), 1.6, 1.6);
            p.setBrush(QColor("#f6bf54"));
            p.drawRoundedRect(QRectF(1, 7, 18, 10), 1.6, 1.6);
            break;
        case Glyph::File:
            p.setPen(QPen(QColor("#7492af"), 1.3));
            p.setBrush(QColor("#eff6ff"));
            p.drawPolygon(QPolygonF{{4, 1.8}, {12, 1.8}, {16, 6}, {16, 18}, {4, 18}});
            line({{11.5, 2}, {11.5, 6.5}, {16, 6.5}});
            line({{7, 10}, {13, 10}});
            line({{7, 13}, {12, 13}});
            break;
        case Glyph::Parent:
            line({{16, 15}, {7, 15}, {7, 4}});
            line({{2, 9}, {7, 4}, {12, 9}});
            break;
        case Glyph::Back:
        case Glyph::Forward:
            if (glyph == Glyph::Forward) {
                p.translate(20, 0);
                p.scale(-1, 1);
            }
            line({{9, 4}, {3, 10}, {9, 16}});
            line({{3, 10}, {17, 10}});
            break;
        case Glyph::Up:
            line({{4, 9}, {10, 3}, {16, 9}});
            line({{10, 3}, {10, 17}});
            break;
        case Glyph::Home:
            line({{2, 9}, {10, 2}, {18, 9}});
            line({{4, 8}, {4, 17}, {8, 17}, {8, 12}, {12, 12}, {12, 17}, {16, 17}, {16, 8}});
            break;
        case Glyph::Refresh:
            p.drawArc(QRectF(3, 3, 14, 14), 30 * 16, 310 * 16);
            line({{16, 2}, {16, 7}, {11, 7}});
            break;
        case Glyph::Eye:
            line({{1, 10}, {5, 6}, {10, 4}, {15, 6}, {19, 10}, {15, 14}, {10, 16}, {5, 14}, {1, 10}});
            p.drawEllipse(QPointF(10, 10), 2.6, 2.6);
            break;
        case Glyph::Check:
            p.setPen(Qt::NoPen);
            p.setBrush(QColor("#15835e"));
            p.drawEllipse(QRectF(1, 1, 18, 18));
            p.setPen(QPen(Qt::white, 2));
            line({{5, 10}, {9, 14}, {15, 6}});
            break;
        case Glyph::SwapFocus:
            line({{2, 6}, {17, 6}, {13, 2}});
            line({{18, 14}, {3, 14}, {7, 18}});
            break;
        case Glyph::Edit:
            line({{3, 17}, {4, 13}, {14, 3}, {17, 6}, {7, 16}, {3, 17}});
            line({{12, 5}, {15, 8}});
            break;
        case Glyph::Close:
            line({{5, 5}, {15, 15}});
            line({{15, 5}, {5, 15}});
            break;
        }
        p.end();
        canvas.setDevicePixelRatio(scale);
        result.addPixmap(canvas);
    }

    return result;
}
} // namespace qdc::ui

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
