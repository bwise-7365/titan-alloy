// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#include <qdc/local/LocalDirectoryReader.hpp>
#include <QTemporaryDir>
#include <QtTest>
#include <algorithm>

using std::holds_alternative;

using namespace qdc;

class ReaderTest : public QObject {
    Q_OBJECT
private slots:
    void localDirectory() {
        QTemporaryDir tree;
        QVERIFY(tree.isValid());
        const auto dir = domain::localPath(QDir(tree.path()).filesystemPath());
        local::LocalDirectoryReader reader;
        auto empty = reader.list(dir, {});
        QVERIFY(std::get<domain::Listing>(empty).empty());
        QVERIFY(QDir(tree.path()).mkdir("sub"));
        const QString name = QString::fromUtf8("résumé-日本語.txt");
        QFile file(tree.filePath(name));
        QVERIFY(file.open(QIODevice::WriteOnly));
        QCOMPARE(file.write("content"), 7);
        file.close();
        const auto result = reader.list(dir, {});
        const auto& entries = std::get<domain::Listing>(result);
        QCOMPARE(entries.size(), std::size_t{2});
        auto found = std::ranges::find(entries, file.filesystemFileName().filename(), &domain::Entry::name);
        QVERIFY(found != entries.end());
        QVERIFY(found->size && (*found->size == 7));
        QVERIFY(found->modified.has_value());
        const auto missing = reader.list({dir.path / "nonexistent"}, {});
        QVERIFY(holds_alternative<app::FileError>(missing));
        const auto regular = reader.list({file.filesystemFileName()}, {});
        QVERIFY(holds_alternative<app::FileError>(regular));
        std::stop_source stop;
        stop.request_stop();
        QVERIFY(holds_alternative<app::Cancelled>(reader.list(dir, stop.get_token())));
    }
};

QTEST_GUILESS_MAIN(ReaderTest)
#include "Reader.moc"

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
