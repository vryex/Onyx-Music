/*
 * Hand-written config.h for building LAME 3.100 on Android (all ABIs
 * are little-endian; the NDK's libc provides the standard C headers).
 *
 * LAME's sources include this as <config.h> when HAVE_CONFIG_H is
 * defined. The values below are what autoconf would produce on
 * Android: stdint/inttypes types come from the NDK headers, the
 * ieee754 float typedefs are the ones config.h.in emits when the
 * HAVE_IEEE754_* macros are left undefined, and TAKEHIRO_IEEE754_HACK
 * is on because ARM and x86 are IEEE-754 machines.
 *
 * Deliberately NOT defined, so the matching code stays out:
 * HAVE_NASM (no assembler routines), HAVE_MPGLIB (decoder not
 * vendored — the app only encodes), HAVE_XMMINTRIN_H (x86 SIMD is
 * not used), USE_FAST_LOG (slightly lossy log approximation).
 */
#ifndef LAME_CONFIG_H
#define LAME_CONFIG_H

#define STDC_HEADERS 1
#define HAVE_STDLIB_H 1
#define HAVE_STRING_H 1
#define HAVE_STRINGS_H 1
#define HAVE_MEMORY_H 1
#define HAVE_STDINT_H 1
#define HAVE_INTTYPES_H 1
#define HAVE_LIMITS_H 1
#define HAVE_ERRNO_H 1
#define HAVE_FCNTL_H 1
#define HAVE_SYS_TYPES_H 1
#define HAVE_SYS_STAT_H 1
#define HAVE_SYS_TIME_H 1
#define HAVE_UNISTD_H 1
#define HAVE_TIME_H 1

#define HAVE_INT16_T 1
#define HAVE_INT32_T 1
#define HAVE_INT64_T 1
#define HAVE_UINT8_T 1
#define HAVE_UINT16_T 1
#define HAVE_UINT32_T 1
#define HAVE_UINT64_T 1

#define HAVE_STRTOL 1
#define HAVE_STRTOUL 1

/* config.h.in emits these typedefs when the HAVE_IEEE754_* macros
 * are undefined; they are what util.h's fast_log2 needs. */
typedef float ieee754_float32_t;
typedef double ieee754_float64_t;
typedef long double ieee854_float80_t;

#define TAKEHIRO_IEEE754_HACK 1

#define PACKAGE "lame"
#define VERSION "3.100"

#endif /* LAME_CONFIG_H */
