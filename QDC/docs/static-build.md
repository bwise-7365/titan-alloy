# Building QDC as a single static executable

The normal builds need the Qt DLLs beside `qdc.exe`. With `-DQDC_STATIC=ON` the
result is one `qdc.exe` that uses only DLLs that are part of Windows.

## Build QDC

In CLion, open Settings > Build, Execution, Deployment > CMake and add a profile:

    Name             Static
    Build type       Release
    CMake options    -DQDC_STATIC=ON
    Build directory  cmake-build-static

Or use the command line:

    cmake -B cmake-build-static -G Ninja -DCMAKE_BUILD_TYPE=Release -DQDC_STATIC=ON
    cmake --build cmake-build-static --parallel 8
    ctest --test-dir cmake-build-static -j 4

The executable is `cmake-build-static/bin/qdc.exe`. To check it, list its DLLs.
There should be no `Qt6*`, `libstdc++`, `libgcc` or `libwinpthread` among them:

    C:\Qt\Tools\mingw1510_64\bin\objdump -p cmake-build-static\bin\qdc.exe | findstr "DLL Name"

The static build always uses the compiler in `C:/Qt/Tools/mingw1510_64`, whatever
the CLion toolchain is. Static libraries need the compiler that made them, and the
MinGW 15.2 bundled with CLion fails to link its own runtime statically.

## Build the static Qt (once)

The Qt in `C:/Qt/6.12.1/mingw_64` has DLLs only, so a static one is built from
source and installed beside it, in `C:/Qt/6.12.1-static`. QDC needs only `qtbase`.

1. Download `qtbase-everywhere-src-6.12.1.tar.xz` from
   <https://download.qt.io/official_releases/qt/6.12/6.12.1/submodules/>, compare
   its SHA-256 with the published one, and unpack it.
2. In PowerShell, make a `build` directory beside the unpacked one and run this in
   it. The short `Path` keeps libraries from other tools out of the build.

```powershell
$mingw = 'C:/Qt/Tools/mingw1510_64/bin'
$env:Path = "$mingw;C:\Qt\Tools\Ninja;C:\Program Files\CMake\bin;C:\Windows\System32;C:\Windows"
cmake ../qtbase-everywhere-src-6.12.1 -G Ninja -DCMAKE_BUILD_TYPE=Release `
    -DCMAKE_INSTALL_PREFIX=C:/Qt/6.12.1-static `
    "-DCMAKE_C_COMPILER=$mingw/gcc.exe" "-DCMAKE_CXX_COMPILER=$mingw/g++.exe" `
    -DBUILD_SHARED_LIBS=OFF -DFEATURE_static_runtime=ON -DFEATURE_optimize_size=ON `
    -DQT_BUILD_EXAMPLES=OFF -DQT_BUILD_TESTS=OFF -DINPUT_opengl=desktop `
    -DFEATURE_icu=OFF -DFEATURE_zstd=OFF -DFEATURE_brotli=OFF `
    -DFEATURE_sql=OFF -DFEATURE_dbus=OFF -DFEATURE_pkg_config=OFF `
    -DFEATURE_system_zlib=OFF -DFEATURE_system_png=OFF -DFEATURE_system_jpeg=OFF `
    -DFEATURE_system_pcre2=OFF -DFEATURE_system_freetype=OFF -DFEATURE_system_harfbuzz=OFF
cmake --build . --parallel 18
cmake --install .
```

For another Qt version or location, set `QDC_QT_STATIC_DIR` and, if the compiler
differs, `QDC_STATIC_COMPILER_DIR`.
