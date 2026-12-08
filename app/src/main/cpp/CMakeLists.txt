# Native build for the bundled MP3 encoder.
#
# LAME 3.100 (https://lame.sourceforge.io, LGPL-2.1 — see lame/COPYING)
# is vendored in lame/ as an encoder-only subset: the 19 libmp3lame
# .c files from its Makefile.am, minus mpglib_interface.c (the decoder
# is not needed — the app only encodes) and minus the i386/vector
# assembler routines (pure C builds on every ABI). config.h is
# hand-written for Android in lame/config.h.
#
# Two shared libraries, so the LGPL component stays a separate,
# replaceable library instead of being linked into the app's code:
#   libmp3lame.so  — the LAME encoder itself (LGPL-2.1)
#   libsonet-lame.so — the thin JNI bridge in lame_jni.c
#
# Built with NDK r27 or newer: r27 changed the default max page size
# to 16 KB, so the .so files load on Android 15/16 devices that use
# 16 KB pages (a prebuilt .so from an older NDK would fail to load
# there). Pin the NDK with ndkVersion in app/build.gradle.kts.

cmake_minimum_required(VERSION 3.22.1)

project(sonet-lame)

add_library(
    mp3lame
    SHARED
    lame/VbrTag.c
    lame/bitstream.c
    lame/encoder.c
    lame/fft.c
    lame/gain_analysis.c
    lame/id3tag.c
    lame/lame.c
    lame/newmdct.c
    lame/presets.c
    lame/psymodel.c
    lame/quantize.c
    lame/quantize_pvt.c
    lame/reservoir.c
    lame/set_get.c
    lame/tables.c
    lame/takehiro.c
    lame/util.c
    lame/vbrquantize.c
    lame/version.c
)

target_include_directories(mp3lame PRIVATE lame lame/include)

target_compile_definitions(mp3lame PRIVATE HAVE_CONFIG_H)

# LAME's float code relies on IEEE semantics (takehiro hack), so
# -O3 but no -ffast-math.
target_compile_options(mp3lame PRIVATE -O3)

target_link_libraries(mp3lame m)

add_library(sonet-lame SHARED lame_jni.c)

target_include_directories(sonet-lame PRIVATE lame/include)

target_link_libraries(sonet-lame mp3lame log)
