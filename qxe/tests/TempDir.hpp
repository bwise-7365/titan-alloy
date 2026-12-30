#pragma once

#include <qxe/base/File.hpp>
#include <gtest/gtest.h>
#include <random>
#include <string>
#include <string_view>

// A directory for one test. Its name has a space and non-ASCII letters, since
// both have to survive the trip through file URIs. The number keeps apart two
// builds that are tested at the same time.
class TempDir {
public:
    TempDir() {
        const auto* test = testing::UnitTest::GetInstance()->current_test_info();
        path_ = std::filesystem::temp_directory_path() /
                qxe::base::pathFromUtf8(std::string("qxe t\xc3\xa9st \xe4\xb8\xad ") + test->test_suite_name() + '.' +
                                        test->name() + ' ' + std::to_string(std::random_device{}()));
        std::filesystem::remove_all(path_);
        std::filesystem::create_directories(path_);
    }
    ~TempDir() {
        std::error_code error;
        std::filesystem::remove_all(path_, error);
    }
    TempDir(const TempDir&) = delete;
    TempDir& operator=(const TempDir&) = delete;

    [[nodiscard]] const qxe::base::Path& path() const { return path_; }

    qxe::base::Path write(const char* name, std::string_view bytes) const {
        const auto file = path_ / name;
        EXPECT_FALSE(qxe::base::writeFile(file, bytes));
        return file;
    }

private:
    qxe::base::Path path_;
};
