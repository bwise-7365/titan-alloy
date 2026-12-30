// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#include <qdc/platform/Trash.hpp>
#include <stdexcept>

#ifdef _WIN32
#include <windows.h>
#include <shobjidl.h>
#include <shellapi.h>
#include <memory>
#else
#include <QFile>
#endif

using std::runtime_error;

namespace qdc::platform {
#ifdef _WIN32
namespace {
void require(HRESULT result) {
    if (FAILED(result)) {
        throw runtime_error("Windows Recycle Bin operation failed (HRESULT " +
                                 std::to_string(static_cast<unsigned long>(result)) + ")");
    }
}

// The shell's COM objects work only between these two calls.
struct Apartment {
    Apartment() { require(CoInitializeEx(nullptr, COINIT_APARTMENTTHREADED)); }
    ~Apartment() { CoUninitialize(); }
};

struct Release {
    void operator()(IUnknown* pointer) const { pointer->Release(); }
};
}

void Trash::recycle(const domain::Path& path) const {
    wchar_t volume[MAX_PATH]{};

    // On other drives, Windows may delete the item for good.
    if (!GetVolumePathNameW(path.c_str(), volume, MAX_PATH) || (GetDriveTypeW(volume) != DRIVE_FIXED)) {
        throw runtime_error("The Recycle Bin is unavailable on this volume");
    }

    const Apartment apartment;
    IFileOperation* operation{};
    require(CoCreateInstance(CLSID_FileOperation, nullptr, CLSCTX_INPROC_SERVER,
                             IID_IFileOperation, reinterpret_cast<void**>(&operation)));
    const std::unique_ptr<IFileOperation, Release> work(operation);
    require(work->SetOperationFlags(FOFX_RECYCLEONDELETE | FOFX_EARLYFAILURE |
                                    FOF_SILENT | FOF_NOERRORUI | FOF_NO_CONNECTED_ELEMENTS));
    IShellItem* item{};
    require(SHCreateItemFromParsingName(path.c_str(), nullptr, IID_IShellItem,
                                       reinterpret_cast<void**>(&item)));
    const std::unique_ptr<IShellItem, Release> source(item);
    require(work->DeleteItem(source.get(), nullptr));
    require(work->PerformOperations());
    BOOL aborted{};
    require(work->GetAnyOperationsAborted(&aborted));

    if (aborted) {
        throw runtime_error("The Recycle Bin did not accept the item");
    }
}
#else
void Trash::recycle(const domain::Path& path) const {
    QFile file(path);
    if (!file.moveToTrash()) {
        throw runtime_error("Move to Trash failed: " + file.errorString().toLocal8Bit().toStdString());
    }
}
#endif
} // namespace qdc::platform

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
