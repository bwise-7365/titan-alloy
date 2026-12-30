// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#pragma once

#include <qdc/domain/Entry.hpp>
#include <functional>
#include <stop_token>
#include <system_error>
#include <variant>

namespace qdc::app {
struct FileError {
    std::string operation;
    domain::Path path;
    std::error_code code;
    std::string detail{};
};

struct Cancelled {};

using ListResult = std::variant<domain::Listing, FileError, Cancelled>;

// Lists a folder or an archive. Workers call it from several threads at once.
struct IDirectoryReader {
    virtual ~IDirectoryReader() = default;
    virtual ListResult list(const domain::Location&, std::stop_token) const = 0;
};

// Runs a read away from the owner's thread. The caller may stop it through the
// returned source.
struct IExecutor {
    using Work = std::function<ListResult(std::stop_token)>;
    using Reply = std::function<void(ListResult)>;
    virtual ~IExecutor() = default;
    // Replies are deferred to the owner's thread, including cancellation.
    virtual std::stop_source submit(Work work, Reply reply) = 0;
};
} // namespace qdc::app

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
