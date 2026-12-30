// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#include "../LinkDirectory.hpp"
#include <qdc/local/LocalCopy.hpp>
#include <qdc/local/LocalDirectoryReader.hpp>
#include <QTemporaryDir>
#include <QtTest>
#include <algorithm>
#include <fstream>
#include <semaphore>
#include <utility>
#ifdef Q_OS_WIN
#include <windows.h>
#include <winioctl.h>
#endif

using std::function;
using std::get;
using std::runtime_error;
using std::uintmax_t;

using namespace qdc;
using namespace qdc::app;
using domain::Path;
using qdc::test::linkDirectory;
namespace fs = std::filesystem;

namespace {
bool put(const Path& path, const QByteArray& bytes) {
    std::ofstream out(path, std::ios::binary);
    out.write(bytes.constData(), bytes.size());
    out.close();
    return out.good();
}

QByteArray readFile(const Path& path) {
    std::ifstream input(path, std::ios::binary);
    return QByteArray::fromStdString(std::string(std::istreambuf_iterator<char>(input), {}));
}

struct Tree {
    QTemporaryDir temporary;
    Path root;
    Path from;
    Path to;
    local::LocalCopy engine;

    Tree() {
        if (!temporary.isValid()) {
            throw runtime_error("Could not create test directory");
        }

        root = QDir(temporary.path()).filesystemAbsolutePath();
        from = root / "source";
        to = root / "target";
        fs::create_directory(from);
        fs::create_directory(to);
    }

    CopyPlan plan(std::initializer_list<Path> names) const {
        CopyPlan result{TabId{1}, {from}, {to}, {}};
        const auto listing = local::LocalDirectoryReader{}.list(result.source, {});
        const auto& entries = get<domain::Listing>(listing);

        for (const auto& name : names) {
            const auto it = std::ranges::find(entries, name, &domain::Entry::name);
            if (it == entries.end()) {
                throw runtime_error("Test entry not found");
            }
            result.items.push_back({name, name, it->stamp});
        }

        return result;
    }

    bool clean() const {
        for (const auto& item : fs::recursive_directory_iterator(root)) {
            if (item.path().filename().native().starts_with(Path(".qdc-").native())) {
                return false;
            }
        }

        return true;
    }
};

struct Control : CopyControl {
    Answer response;
    int questions = 0;
    bool stop = false;
    Progress last;
    function<void()> duringWrite;
    function<void()> duringDecision;
    function<void()> onCheckpoint;
    function<void(const Progress&)> duringVerification;
    bool checkpoint() override { if (onCheckpoint) { onCheckpoint(); } return !stop; }
    void progress(const Progress& progress) override {
        last = progress;

        if (progress.transferred && duringWrite) {
            std::exchange(duringWrite, {})();
        }

        if (progress.verification && duringVerification) {
            duringVerification(progress);
        }
    }
    Answer decide(const Conflict&) override {
        ++questions;
        if (duringDecision) {
            duringDecision();
        }
        return response;
    }
};

// Hold the transfer after a real staging write, without depending on disk speed.
struct GatedEngine : ICopyEngine {
    mutable std::binary_semaphore entered{0}, release{0};
    struct Gate : CopyControl {
        const GatedEngine& owner;
        CopyControl& control;
        bool reached = false;
        Gate(const GatedEngine& owner, CopyControl& control) : owner(owner), control(control) {}
        bool checkpoint() override { return control.checkpoint(); }
        Answer decide(const Conflict&) override { return {Choice::Overwrite, {}, false}; }
        void progress(const Progress& progress) override {
            control.progress(progress);
            if (progress.transferred && !std::exchange(reached, true)) {
                owner.entered.release();
                owner.release.acquire();
            }
        }
    };

    CopyReport run(const CopyPlan& plan, CopyControl& control) const override {
        Gate gate(*this, control);
        return local::LocalCopy{}.run(plan, gate);
    }
};
}

struct FakeTrash : ITrash {
    Path bin;
    bool available = false;
    mutable int calls = 0;
    void recycle(const Path& path) const override {
        ++calls;
        if (!available) {
            throw runtime_error("Trash unavailable");
        }
        fs::rename(path, bin / path.filename());
    }
};

class CopyTests : public QObject {
    Q_OBJECT
private slots:
    void fileAndTree() {
        Tree t;
        const Path unicode = Path(u8"données-猫.txt");
        const QByteArray data(900001, char(0x9e));
        QVERIFY(put(t.from / unicode, data));
        QVERIFY(fs::create_directories(t.from / "dir/empty"));
        QVERIFY(put(t.from / "dir/.hidden", QByteArray("a\0b", 3)));
        QVERIFY(put(t.from / "dir/zero", {}));
        Control control;
        auto report = t.engine.run(t.plan({unicode, "dir"}), control);

        if (report.phase() != Phase::Completed) {
            qWarning() << QString::fromStdString(report.items.back().detail);
        }

        QCOMPARE(report.phase(), Phase::Completed);
        QCOMPARE(readFile(t.to / unicode), data);
        QCOMPARE(readFile(t.to / "dir/.hidden"), QByteArray("a\0b", 3));
        QVERIFY(fs::is_directory(t.to / "dir/empty"));
        QCOMPARE(fs::file_size(t.to / "dir/zero"), uintmax_t{0});
        QCOMPARE(control.last.transferred, uintmax_t{900004});
        QCOMPARE(control.last.total, control.last.transferred);
        auto within = t.plan({"dir"});
        within.destination = within.source;
        within.items[0].target = "sibling";
        QCOMPARE(t.engine.run(within, control).phase(), Phase::Completed);
        QCOMPARE(readFile(t.from / "sibling/.hidden"), QByteArray("a\0b", 3));
        QVERIFY(t.clean());
    }

    void rejectUnsafeTargets() {
        Tree t;
        QVERIFY(put(t.from / "a", "original"));
        QVERIFY(fs::create_directories(t.from / "dir/child"));
        Control c;
        c.response = {Choice::Overwrite, {}, true};
        auto plan = t.plan({"a"});
        plan.destination = plan.source;
        QCOMPARE(t.engine.run(plan, c).phase(), Phase::Failed);
        plan = t.plan({"dir"});
        plan.destination = {t.from / "dir/child"};
        QCOMPARE(t.engine.run(plan, c).phase(), Phase::Failed);
        QVERIFY(fs::is_empty(plan.destination.path));
        plan = t.plan({"a"});

        for (auto bad : {"../escape", ".", "..", "", "nested/target"}) {
            plan.items.front().target = bad;
            QCOMPARE(t.engine.run(plan, c).phase(), Phase::Failed);
        }
#ifdef Q_OS_WIN

        for (auto bad : {"NUL.txt", "c:ads", "tail.", "file:stream", "LPT1"}) {
            plan.items.front().target = bad;
            QCOMPARE(t.engine.run(plan, c).phase(), Phase::Failed);
        }
#endif

        QVERIFY(!fs::exists(t.root / "escape"));
        fs::create_hard_link(t.from / "a", t.to / "a");
        QCOMPARE(t.engine.run(t.plan({"a"}), c).phase(), Phase::Failed);
        QCOMPARE(c.questions, 0);
        QCOMPARE(readFile(t.from / "a"), QByteArray("original"));
        QVERIFY(t.clean());
    }

    void links() {
        Tree t;
        fs::create_directory(t.from / "dir");
        QVERIFY(linkDirectory(t.from / "dir", t.from / "dir/loop"));
        Control c;
        QCOMPARE(t.engine.run(t.plan({"dir"}), c).phase(), Phase::Failed);
        auto unsafe = t.plan({"dir"});
        unsafe.action = MoveAction{};
        QCOMPARE(t.engine.run(unsafe, c).phase(), Phase::Failed);
        unsafe.action = DeleteAction{};
        unsafe.destination = unsafe.source;
        QCOMPARE(t.engine.run(unsafe, c).phase(), Phase::Failed);
        QVERIFY(fs::is_directory(t.from / "dir"));
        QVERIFY(fs::is_empty(t.to));
        QVERIFY(put(t.from / "file", "payload"));
        QVERIFY(linkDirectory(t.to, t.root / "alias"));
        auto plan = t.plan({"file"});
        plan.destination = {t.root / "alias"};
        QCOMPARE(t.engine.run(plan, c).phase(), Phase::Failed);
        QVERIFY(fs::is_empty(t.to));
    }

    void conflictsAndPartialSuccess() {
        Tree t;

        for (auto name : {"a", "b"}) {
            QVERIFY(put(t.from / name, "new"));
            QVERIFY(put(t.to / name, "existing"));
        }

        Control c;
        c.response = {Choice::Skip, {}, true};
        auto plan = t.plan({"a", "b"});
        auto result = t.engine.run(plan, c);
        QCOMPARE(c.questions, 1);
        QCOMPARE(result.phase(), Phase::Partial);
        QCOMPARE(result.items.size(), std::size_t{2});
        QCOMPARE(readFile(t.to / "a"), QByteArray("existing"));
        c.response = {Choice::Rename, "c"};
        QCOMPARE(t.engine.run(t.plan({"a"}), c).phase(), Phase::Completed);
        QCOMPARE(readFile(t.to / "c"), QByteArray("new"));
        QCOMPARE(readFile(t.to / "a"), QByteArray("existing"));
        c.response = {Choice::Overwrite, {}, true};
        QCOMPARE(t.engine.run(plan, c).phase(), Phase::Completed);
        QCOMPARE(c.questions, 3);
        QCOMPARE(readFile(t.to / "a"), QByteArray("new"));
        QCOMPARE(readFile(t.to / "b"), QByteArray("new"));
        QVERIFY(put(t.from / "a", "replaced source"));
        QVERIFY(put(t.to / "b", "changed target"));
        result = t.engine.run(plan, c);
        QCOMPARE(result.phase(), Phase::Partial);
        QCOMPARE(result.items.front().result, Result::Failed);
        QCOMPARE(readFile(t.to / "a"), QByteArray("new"));
        QCOMPARE(readFile(t.to / "b"), QByteArray("new"));
        QVERIFY(t.clean());
    }

    void existingDirectory() {
        Tree t;
        fs::create_directory(t.from / "dir");
        fs::create_directory(t.to / "dir");
        QVERIFY(put(t.from / "dir/a", "new"));
        QVERIFY(put(t.to / "dir/a", "existing"));
        QVERIFY(put(t.to / "dir/keep", "keep"));
        Control c;
        c.response = {Choice::Overwrite, {}, true};
        QCOMPARE(t.engine.run(t.plan({"dir"}), c).phase(), Phase::Completed);
        QCOMPARE(c.questions, 2); // Merging a directory is distinct from replacing files.
        QCOMPARE(readFile(t.to / "dir/keep"), QByteArray("keep"));
        QCOMPARE(readFile(t.to / "dir/a"), QByteArray("new"));
    }

    void interruptionAndRaces() {
        Tree t;
        QVERIFY(put(t.from / "a", QByteArray(1000000, 'x')));
        QVERIFY(put(t.to / "a", "keep"));
        Control c;
        c.response = {Choice::Overwrite, {}, false};
        const auto plan = t.plan({"a"});
        c.duringWrite = [&] { c.stop = true; };
        QCOMPARE(t.engine.run(plan, c).phase(), Phase::Cancelled);
        QCOMPARE(readFile(t.to / "a"), QByteArray("keep"));
        QVERIFY(t.clean());
        c.stop = false;
        c.duringWrite = [] { throw std::system_error(std::make_error_code(std::errc::io_error)); };
        QCOMPARE(t.engine.run(plan, c).phase(), Phase::Failed);
        QCOMPARE(readFile(t.to / "a"), QByteArray("keep"));
        QVERIFY(t.clean());
        c.duringWrite = [&] { QVERIFY(put(t.to / "a", "modified during overwrite")); };
        QCOMPARE(t.engine.run(plan, c).phase(), Phase::Failed);
        QCOMPARE(readFile(t.to / "a"), QByteArray("modified during overwrite"));
        auto other = plan;
        other.items.front().target = "new";
        c.duringWrite = [&] { QVERIFY(put(t.to / "new", "unexpected arrival")); };
        QCOMPARE(t.engine.run(other, c).phase(), Phase::Failed);
        QCOMPARE(readFile(t.to / "new"), QByteArray("unexpected arrival"));
        QVERIFY(t.clean());
    }

    void verificationRetries_data() {
        QTest::addColumn<unsigned>("mismatches");
        QTest::addColumn<bool>("verified");
        QTest::newRow("read-back succeeds") << 0u << true;
        QTest::newRow("last retry succeeds") << 3u << true;
        QTest::newRow("all attempts fail") << 4u << true;
        QTest::newRow("verification disabled") << 0u << false;
    }

    void verificationRetries() {
        QFETCH(unsigned, mismatches);
        QFETCH(bool, verified);
        Tree t;
        const QByteArray payload(515321, 'a');
        const QByteArray corrupt(payload.size(), 'b');
        QVERIFY(put(t.from / "a", payload));
        QVERIFY(put(t.to / "a", "existing"));
        auto plan = t.plan({"a"});
        QVERIFY(get<CopyAction>(plan.action).verify);
        plan.action = CopyAction{.verify = verified};
        Control control;
        control.response = {Choice::Overwrite, {}, false};
        unsigned readbacks = 0;
        control.duringVerification = [&](const Progress& progress) {
            if (progress.verification->checked) {
                return;
            }
            QCOMPARE(progress.retry, readbacks);
            ++readbacks;
            QCOMPARE(readFile(t.to / "a"), QByteArray("existing"));
            if (readbacks <= mismatches) {
                unsigned changed = 0;
                for (const auto& item : fs::directory_iterator(t.to)) {
                    if (item.path().filename().native().starts_with(Path(".qdc-").native())) {
                        QVERIFY(put(item.path(), corrupt));
                        ++changed;
                    }
                }
                QCOMPARE(changed, 1u);
            }
        };
        const auto report = t.engine.run(plan, control);
        const bool exhausted = mismatches > copyRetryLimit;
        QCOMPARE(report.phase(), exhausted ? Phase::Failed : Phase::Completed);
        QCOMPARE(readbacks, verified ? std::min(mismatches + 1, copyRetryLimit + 1) : 0u);
        QCOMPARE(control.questions, 1);

        if (exhausted) {
            QVERIFY(report.items.front().detail.starts_with("SHA-256 verification failed"));
            QCOMPARE(control.last.transferred, uintmax_t{0});
        }
        else {
            QCOMPARE(control.last.transferred, uintmax_t(payload.size()));
        }

        QCOMPARE(readFile(t.to / "a"), exhausted ? QByteArray("existing") : payload);
        QVERIFY(t.clean());
    }

    void cancelDuringVerification() {
        Tree t;
        QVERIFY(put(t.from / "a", QByteArray(515321, 'a')));
        QVERIFY(put(t.to / "a", "existing"));
        Control control;
        control.response = {Choice::Overwrite, {}, false};
        control.duringVerification = [&](const Progress& progress) {
            if (progress.verification->checked) {
                control.stop = true;
            }
        };

        QCOMPARE(t.engine.run(t.plan({"a"}), control).phase(), Phase::Cancelled);
        QCOMPARE(readFile(t.to / "a"), QByteArray("existing"));
        QVERIFY(t.clean());
    }

    void permissionDenied() {
        Tree t;
        QVERIFY(put(t.from / "a", "new"));
        QVERIFY(put(t.to / "a", "retained"));
        Control c;
        c.response = {Choice::Overwrite, {}, false};
#ifdef Q_OS_WIN
        const auto restricted = t.to / "a";
#else
        const auto restricted = t.to;
#endif
        const auto original = fs::status(restricted).permissions();
        fs::permissions(restricted, fs::perms::owner_read | fs::perms::owner_exec);
        const auto result = t.engine.run(t.plan({"a"}), c);
        fs::permissions(restricted, original);
#ifndef Q_OS_WIN

        if (result.phase() == Phase::Completed) {
            QSKIP("Privileged user bypassed directory permissions");
        }
#endif

        QCOMPARE(result.phase(), Phase::Failed);
        QCOMPARE(readFile(t.to / "a"), QByteArray("retained"));
        QVERIFY(t.clean());
    }

    void renameAndMove() {
        Tree t;
        QVERIFY(put(t.from / "one.txt", "original"));
        auto plan = t.plan({"one.txt"});
        plan.action = RenameAction{};
        plan.items[0].target = "ONE.TXT";
        plan.destination = plan.source;
        Control c;
        QCOMPARE(t.engine.run(plan, c).phase(), Phase::Completed);
        bool found = false;
        for (const auto& item : fs::directory_iterator(t.from)) {
            found |= item.path().filename() == "ONE.TXT";
        }
        QVERIFY(found);
        plan = t.plan({"ONE.TXT"});
        plan.action = MoveAction{};
        const auto expected = *plan.items[0].expected;
        QCOMPARE(t.engine.run(plan, c).phase(), Phase::Completed);
        QVERIFY(!fs::exists(t.from / "ONE.TXT"));
        QCOMPARE(readFile(t.to / "ONE.TXT"), QByteArray("original"));
        const auto listing = local::LocalDirectoryReader{}.list({t.to}, {});
        QVERIFY(get<domain::Listing>(listing).front().stamp->sameObject(expected));

        QVERIFY(fs::create_directories(t.from / "tree/child"));
        QVERIFY(put(t.from / "tree/child/data", "nested"));
        plan = t.plan({"tree"});
        plan.action = MoveAction{};
        QCOMPARE(t.engine.run(plan, c).phase(), Phase::Completed);
        QVERIFY(!fs::exists(t.from / "tree"));
        QCOMPARE(readFile(t.to / "tree/child/data"), QByteArray("nested"));
    }

    void moveConflictRace() {
        Tree t;
        QVERIFY(put(t.from / "a", "original"));
        QVERIFY(put(t.to / "a", "existing"));
        auto plan = t.plan({"a"});
        plan.action = MoveAction{};
        Control c;
        c.response = {Choice::Cancel, {}, false};
        QCOMPARE(t.engine.run(plan, c).phase(), Phase::Cancelled);
        QCOMPARE(readFile(t.from / "a"), QByteArray("original"));
        QCOMPARE(readFile(t.to / "a"), QByteArray("existing"));
        c.response = {Choice::Overwrite, {}, false};
        c.duringDecision = [&] { QVERIFY(put(t.to / "a", "new arrival")); };
        QCOMPARE(t.engine.run(plan, c).phase(), Phase::Failed);
        QCOMPARE(readFile(t.from / "a"), QByteArray("original"));
        QCOMPARE(readFile(t.to / "a"), QByteArray("new arrival"));
    }

    void crossVolumeMove() {
        Tree t;
        QTemporaryDir other(QDir(QCoreApplication::applicationDirPath()).filePath("qdc-volume-XXXXXX"));
        QVERIFY(other.isValid());
        const auto target = QDir(other.path()).filesystemAbsolutePath();
        QVERIFY(fs::create_directory(t.from / "tree"));
        QVERIFY(put(t.from / "tree/a", QByteArray(515321, 'x')));
        QVERIFY(put(target / "identity", "probe"));
        const auto listing = local::LocalDirectoryReader{}.list({target}, {});
        auto plan = t.plan({"tree"});
        if (get<domain::Listing>(listing).front().stamp->volume == plan.items.front().expected->volume) {
            QSKIP("Build and system temporary directories use the same filesystem volume");
        }
        plan.destination = {target};
        plan.action = MoveAction{};
        Control c;
        unsigned verification = 0;
        c.duringVerification = [&](const Progress& p) {
            if (!p.verification->checked) {
                ++verification;
            }
        };
        QCOMPARE(t.engine.run(plan, c).phase(), Phase::Completed);
        QCOMPARE(verification, 1u);
        QCOMPARE(readFile(target / "tree/a"), QByteArray(515321, 'x'));
        QVERIFY(!fs::exists(t.from / "tree"));

        QVERIFY(put(t.from / "corrupt", "source"));
        plan = t.plan({"corrupt"});
        plan.destination = {target};
        plan.action = MoveAction{};
        verification = 0;
        c.duringVerification = [&](const Progress& p) {
            if (p.verification->checked) {
                return;
            }
            ++verification;
            for (const auto& item : fs::directory_iterator(target)) {
                if (item.path().filename().native().starts_with(Path(".qdc-").native())) {
                    QVERIFY(put(item.path(), "broken"));
                }
            }
        };
        QCOMPARE(t.engine.run(plan, c).phase(), Phase::Failed);
        QCOMPARE(verification, copyRetryLimit + 1);
        QCOMPARE(readFile(t.from / "corrupt"), QByteArray("source"));
        QVERIFY(!fs::exists(target / "corrupt"));
        c.duringVerification = {};

#ifdef Q_OS_WIN
        QVERIFY(put(t.from / "streams", "main stream"));
        QVERIFY(put(t.from / "streams:extra", "alternate stream"));
        plan = t.plan({"streams"});
        plan.destination = {target};
        plan.action = MoveAction{};
        QCOMPARE(t.engine.run(plan, c).phase(), Phase::Failed);
        QCOMPARE(readFile(t.from / "streams:extra"), QByteArray("alternate stream"));
        QVERIFY(!fs::exists(target / "streams"));
#endif

        QVERIFY(put(t.from / "a", "source to preserve"));
        plan = t.plan({"a"});
        plan.destination = {target};
        plan.action = MoveAction{};
#ifdef Q_OS_WIN
        struct Lock { HANDLE handle = INVALID_HANDLE_VALUE; ~Lock() {
            if (handle != INVALID_HANDLE_VALUE) {
                CloseHandle(handle);
            }
        } } file;
        c.onCheckpoint = [&] {
            if ((file.handle == INVALID_HANDLE_VALUE) && fs::exists(target / "a")) {
                file.handle = CreateFileW((t.from / "a").c_str(), GENERIC_READ, FILE_SHARE_READ,
                                          nullptr, OPEN_EXISTING, 0, nullptr);
                QVERIFY(file.handle != INVALID_HANDLE_VALUE);
            }
        };
#else
        bool changed = false;
        c.onCheckpoint = [&] {
            if (!changed && fs::exists(target / "a")) {
                changed = true;
                QVERIFY(put(t.from / "a", "changed before removal"));
            }
        };
#endif
        QCOMPARE(t.engine.run(plan, c).phase(), Phase::Partial);
        QVERIFY(fs::exists(t.from / "a"));
        QCOMPARE(readFile(target / "a"), QByteArray("source to preserve"));
    }

    void mkdirAndDelete() {
        Tree t;
        Control c;
        auto plan = t.plan({});
        plan.destination = plan.source;
        plan.action = MakeDirectoryAction{};
        plan.items.push_back({{}, "new", {}});
        QCOMPARE(t.engine.run(plan, c).phase(), Phase::Completed);
        QCOMPARE(t.engine.run(plan, c).phase(), Phase::Failed);
        plan.items[0].target = "../escape";
        QCOMPARE(t.engine.run(plan, c).phase(), Phase::Failed);
        QVERIFY(!fs::exists(t.root / "escape"));

        QVERIFY(put(t.from / "new/file", "keep until confirmed"));
        plan = t.plan({"new"});
        plan.destination = plan.source;
        plan.action = RecycleAction{};
        FakeTrash trash;
        trash.bin = t.to;
        local::LocalCopy engine(&trash);
        QCOMPARE(engine.run(plan, c).phase(), Phase::Failed);
        QCOMPARE(trash.calls, 1);
        QCOMPARE(readFile(t.from / "new/file"), QByteArray("keep until confirmed"));
        trash.available = true;
        QCOMPARE(engine.run(plan, c).phase(), Phase::Completed);
        QCOMPARE(readFile(t.to / "new/file"), QByteArray("keep until confirmed"));
        QVERIFY(!fs::exists(t.from / "new"));

        QVERIFY(fs::create_directory(t.from / "remove"));
        QVERIFY(put(t.from / "remove/nested", "delete"));
        plan = t.plan({"remove"});
        plan.destination = plan.source;
        plan.action = DeleteAction{};
        c.stop = true;
        QCOMPARE(engine.run(plan, c).phase(), Phase::Cancelled);
        QCOMPARE(readFile(t.from / "remove/nested"), QByteArray("delete"));
        c.stop = false;
        QCOMPARE(engine.run(plan, c).phase(), Phase::Completed);
        QVERIFY(!fs::exists(t.from / "remove"));
        QCOMPARE(trash.calls, 2);
    }

    void queueAndDecisionIds() {
        Tree t;
        QVERIFY(put(t.from / "a", "new"));
        QVERIFY(put(t.to / "a", "keep"));
        auto plan = t.plan({"a"});
        CopyQueue queue(t.engine);
        const auto first = queue.submit(plan);
        plan.items.front().target = "second";
        const auto second = queue.submit(plan);
        QTRY_VERIFY(queue.snapshots()[0].conflict.has_value());
        auto jobs = queue.snapshots();
        QCOMPARE(jobs[1].phase, Phase::Queued);
        QVERIFY(!fs::exists(t.to / "second"));
        QVERIFY(!queue.answer(second, jobs[0].question, {}));
        QVERIFY(!queue.answer(first, jobs[0].question + 1, {}));
        QVERIFY(queue.answer(first, jobs[0].question, {Choice::Skip, {}, false}));
        QTRY_VERIFY(!queue.snapshots()[1].live());
        jobs = queue.snapshots();
        QCOMPARE(jobs[0].phase, Phase::Partial);
        QCOMPARE(jobs[1].phase, Phase::Completed);
        QCOMPARE(readFile(t.to / "second"), QByteArray("new"));
        const auto waiting = queue.submit(t.plan({"a"}));
        const auto queued = queue.submit(t.plan({"a"}));
        QTRY_VERIFY(queue.snapshots()[2].conflict.has_value());
        QVERIFY(queue.cancel(queued));
        QVERIFY(queue.cancel(waiting));
        QTRY_VERIFY(!queue.snapshots()[2].live());
        QCOMPARE(queue.snapshots()[2].phase, Phase::Cancelled);
        QCOMPARE(queue.snapshots()[3].phase, Phase::Cancelled);
        QCOMPARE(readFile(t.to / "a"), QByteArray("keep"));
        queue.clearFinished();
        QVERIFY(queue.snapshots().empty());
    }

    void pauseAndResume_data() {
        QTest::addColumn<bool>("cancel");
        QTest::newRow("cancel while paused") << true;
        QTest::newRow("resume and publish") << false;
    }

    void pauseAndResume() {
        QFETCH(bool, cancel);
        Tree t;
        const QByteArray payload(1500000, 'p');
        QVERIFY(put(t.from / "big", payload));
        QVERIFY(put(t.to / "big", "keep"));
        GatedEngine gated;
        CopyQueue queue(gated);
        const auto id = queue.submit(t.plan({"big"}));
        const bool started = gated.entered.try_acquire_for(std::chrono::seconds(3));
        const bool paused = queue.pause(id, true);
        gated.release.release();
        QVERIFY(started && paused);
        const auto pausedJob = queue.snapshots().front();
        QCOMPARE(pausedJob.phase, Phase::Paused);
        QVERIFY((pausedJob.progress.transferred > 0) &&
                (pausedJob.progress.transferred < pausedJob.progress.total));

        QVERIFY(!t.clean());
        QCOMPARE(readFile(t.to / "big"), QByteArray("keep"));
        QVERIFY(cancel ? queue.cancel(id) : queue.pause(id, false));
        QTRY_VERIFY(!queue.snapshots().front().live());
        QCOMPARE(queue.snapshots().front().phase, cancel ? Phase::Cancelled : Phase::Completed);
        QCOMPARE(readFile(t.to / "big"), cancel ? QByteArray("keep") : payload);
        QVERIFY(t.clean());
    }
};

QTEST_GUILESS_MAIN(CopyTests)
#include "Copy.moc"

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
