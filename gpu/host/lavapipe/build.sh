#!/usr/bin/env bash
# Cross-build Mesa Lavapipe (a Vulkan ICD backed by llvmpipe) for Android arm64.
# Requires macOS arm64 or Linux x86-64, Android NDK r27, host LLVM 18 tools, Meson, Ninja,
# Python mako/yaml and Mesa's normal build dependencies. WORK is disposable.
set -euo pipefail
: "${ANDROID_NDK_HOME:?Set ANDROID_NDK_HOME to Android NDK r27}"
: "${MESA_SOURCE:?Set MESA_SOURCE to a Mesa checkout}"
: "${LLVM_SOURCE:?Set LLVM_SOURCE to the LLVM 18.1.8 source directory}"
: "${WORK:?Set WORK to a dedicated build directory}"
JOBS=${JOBS:-8}
case "$(uname -s)" in
  Darwin) HOST_LLVM=${HOST_LLVM:-/opt/homebrew/opt/llvm@18}; NDK_HOST=darwin-x86_64 ;;
  Linux) HOST_LLVM=${HOST_LLVM:-/usr/lib/llvm-18}; NDK_HOST=linux-x86_64 ;;
  *) echo "Unsupported build host" >&2; exit 1 ;;
esac
mkdir -p "$WORK"
cmake -S "$LLVM_SOURCE" -B "$WORK/llvm-build" -G Ninja \
  -DCMAKE_TOOLCHAIN_FILE="$ANDROID_NDK_HOME/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-31 -DANDROID_STL=c++_static \
  -DCMAKE_BUILD_TYPE=Release -DCMAKE_INSTALL_PREFIX="$WORK/llvm" \
  -DLLVM_TARGETS_TO_BUILD=AArch64 -DLLVM_TARGET_ARCH=AArch64 \
  -DLLVM_HOST_TRIPLE=aarch64-unknown-linux-android -DLLVM_DEFAULT_TARGET_TRIPLE=aarch64-unknown-linux-android \
  -DLLVM_TABLEGEN="$HOST_LLVM/bin/llvm-tblgen" \
  -DLLVM_INCLUDE_TESTS=OFF -DLLVM_INCLUDE_EXAMPLES=OFF -DLLVM_INCLUDE_BENCHMARKS=OFF \
  -DLLVM_BUILD_TOOLS=OFF -DLLVM_ENABLE_ZLIB=OFF -DLLVM_ENABLE_ZSTD=OFF \
  -DLLVM_ENABLE_TERMINFO=OFF -DLLVM_ENABLE_LIBXML2=OFF -DLLVM_ENABLE_BINDINGS=OFF -DLLVM_ENABLE_PLUGINS=OFF
cmake --build "$WORK/llvm-build" -j "$JOBS"
cmake --install "$WORK/llvm-build"
# llvm-config is a host executable; rewrite its paths to the Android LLVM install.
# The host config reports the correct component list and flags; paths must point at
# the cross-compiled libraries, never the host libraries.
HOST_LLVM_PREFIX=$("$HOST_LLVM/bin/llvm-config" --prefix)
cat > "$WORK/llvm-config" <<SCRIPT
#!/usr/bin/env bash
args=()
need_system=0
for arg in "\$@"; do
  case "\$arg" in
    --host-target) echo aarch64-linux-android; exit 0 ;;
    --targets-built) echo AArch64; exit 0 ;;
    --has-rtti) echo NO; exit 0 ;;
    --system-libs) need_system=1 ;;
    native) args+=(aarch64) ;;
    nativecodegen) args+=(aarch64codegen) ;;
    *) args+=("\$arg") ;;
  esac
done
"$HOST_LLVM/bin/llvm-config" "\${args[@]}" | sed -e 's|$HOST_LLVM_PREFIX|$WORK/llvm|g' -e 's/-Wl,-search_paths_first//g' -e 's/-Wl,-headerpad_max_install_names//g' -e 's/-lPollyISL//g' -e 's/-lPolly//g'
if [ "\$need_system" = 1 ]; then echo '-ldl -lm'; fi
SCRIPT
chmod +x "$WORK/llvm-config"
TC="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/$NDK_HOST"
mkdir -p "$WORK/pkgconfig"
cat > "$WORK/pkg-config" <<SCRIPT
#!/usr/bin/env bash
export PKG_CONFIG_LIBDIR="$WORK/pkgconfig"
unset PKG_CONFIG_PATH
exec pkg-config "\$@"
SCRIPT
chmod +x "$WORK/pkg-config"
cat > "$WORK/android.ini" <<INI
[binaries]
c = '$TC/bin/aarch64-linux-android31-clang'
cpp = '$TC/bin/aarch64-linux-android31-clang++'
ar = '$TC/bin/llvm-ar'
strip = '$TC/bin/llvm-strip'
pkg-config = '$WORK/pkg-config'
llvm-config = '$WORK/llvm-config'
[built-in options]
c_args = ['-ftls-model=global-dynamic']
cpp_args = ['-ftls-model=global-dynamic']
c_link_args = ['-Wl,-z,max-page-size=16384']
cpp_link_args = ['-Wl,-z,max-page-size=16384', '-static-libstdc++']
[host_machine]
system = 'android'
cpu_family = 'aarch64'
cpu = 'armv8'
endian = 'little'
INI
meson setup "$WORK/mesa-build" "$MESA_SOURCE" --cross-file "$WORK/android.ini" \
  -Dgallium-drivers=llvmpipe -Dvulkan-drivers=swrast -Dplatforms= \
  -Dglx=disabled -Degl=disabled -Dgbm=disabled -Dopengl=false -Dgles1=disabled -Dgles2=disabled \
  -Dllvm=enabled -Dshared-llvm=disabled -Dcpp_rtti=false -Dvalgrind=disabled -Dlibunwind=disabled \
  -Dzstd=disabled -Dbuild-tests=false -Dtools= -Dbuildtype=release \
  -Dallow-fallback-for=libdrm -Dlibdrm:default_library=static -Dexpat:default_library=static
ninja -C "$WORK/mesa-build" -j "$JOBS"
find "$WORK/mesa-build" -name '*vulkan*lvp*.so' -o -name '*vulkan*swrast*.so'
