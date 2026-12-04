# Android Lavapipe (experimental)

Lavapipe is a Vulkan ICD backed by Mesa's llvmpipe CPU renderer. It is not a
Vulkan layer. HyperWin's Vulkan wrapper can load an ICD below its layers.

`build.sh` cross-builds LLVM and Mesa for arm64 Android. It requires LLVM
18.1.8 source and its sibling `cmake` source, a host LLVM 18 `llvm-tblgen`,
Android NDK r27, Meson, Ninja, Python Mako and PyYAML. Set `LLVM_SOURCE`,
`MESA_SOURCE`, `ANDROID_NDK_HOME` and a disposable `WORK` directory. The Mesa
revision currently used by this project is
`e0856f57b87dd9731a4b738ea739d0b163a31510`.

The Android arm64 ICD built from these sources is in `dist/libvulkan_lvp.so`.
It was linked with static LLVM, libdrm and expat and has 16 KiB ELF segment
alignment. Its SHA-256 is
`062cdcc88807fc6fc5f8d694085e5f0e05a6c12852ce8dcc94d3aef7fb64d6eb`.
It exports `vk_icdGetInstanceProcAddr` and depends on Android system libraries.

This is experimental: ICD loading, Android hardware-buffer sharing, JIT execution,
and presentation have not been tested on a device. Do not select it as the
desktop renderer until those paths have been verified.

The `upstream/` directory contains the exact upstream sources used for this
build so they can be added to the repository. Reassemble Mesa before extracting:

```sh
cat upstream/mesa-e0856f57.tar.xz.part-* | tar -xJ -C /path/to/mesa
```

The assembled Mesa archive SHA-256 is
`b175458dc56bc1f5bd7ba12a0af93973f1c8ac2e3f63d9dead449ce0b7dc1c3b`.
LLVM's archive SHA-256 is
`f68cf90f369bc7d0158ba70d860b0cb34dbc163d6ff0ebc6cfa5e515b9b2e28d`.
Extract LLVM and CMake sources as sibling directories named `llvm` and `cmake`.

The libdrm and expat source archives used by Mesa's subproject fallback are
also in `upstream/`. Copy them to Mesa's `subprojects/packagecache/` before
configuring if the build must work offline.
