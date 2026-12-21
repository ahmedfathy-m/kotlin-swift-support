#!/bin/sh
# Compiles the generated Swift overlay into a static Kotlin framework.
#
# Runs as an Xcode Run Script phase (Kotlin Toolchain) or from the Gradle plugin, which overrides the locations:
#   KOTLIN_SWIFT_SUPPORT_FRAMEWORK_NAME  Framework / Swift module name (default: KotlinModules)
#   KOTLIN_SWIFT_SUPPORT_FRAMEWORK_DIR   Framework to modify (default: in BUILT_PRODUCTS_DIR)
#   KOTLIN_SWIFT_SUPPORT_GEN_ROOT        Holds swift/ and <name>.apinotes (default: ${SRCROOT}/../build/kotlin-swift-support)
#   KOTLIN_SWIFT_SUPPORT_CACHE_DIR       Compiled overlay cache (default: cache/ in the directory above)
set -eu

FRAMEWORK_NAME="${KOTLIN_SWIFT_SUPPORT_FRAMEWORK_NAME:-KotlinModules}"
FRAMEWORK_DIR="${KOTLIN_SWIFT_SUPPORT_FRAMEWORK_DIR:-${BUILT_PRODUCTS_DIR:-}/${FRAMEWORK_NAME}.framework}"
HEADERS_DIR="${FRAMEWORK_DIR}/Headers"
MODULES_DIR="${FRAMEWORK_DIR}/Modules"
FRAMEWORK_BIN="${FRAMEWORK_DIR}/${FRAMEWORK_NAME}"

GEN_ROOT="${KOTLIN_SWIFT_SUPPORT_GEN_ROOT:-${SRCROOT:-}/../build/kotlin-swift-support}"
CACHE_ROOT="${KOTLIN_SWIFT_SUPPORT_CACHE_DIR:-${GEN_ROOT}/cache}"
SWIFT_DIR="${GEN_ROOT}/swift"
APINOTES_SRC="${GEN_ROOT}/${FRAMEWORK_NAME}.apinotes"
APINOTES_DST="${HEADERS_DIR}/${FRAMEWORK_NAME}.apinotes"

if [ ! -d "${FRAMEWORK_DIR}" ] || [ ! -d "${HEADERS_DIR}" ]; then
  echo "note: ${FRAMEWORK_DIR} not found; skipping kotlin-swift-support framework injection."
  exit 0
fi

# 1. Install Clang API Notes into the framework headers (only when changed so module caches stay warm).
if [ -f "${APINOTES_SRC}" ]; then
  if ! cmp -s "${APINOTES_SRC}" "${APINOTES_DST}" 2>/dev/null; then
    cp "${APINOTES_SRC}" "${APINOTES_DST}"
  fi
elif [ -f "${APINOTES_DST}" ]; then
  rm -f "${APINOTES_DST}"
fi

SWIFTMODULE_DIR="${MODULES_DIR}/${FRAMEWORK_NAME}.swiftmodule"

# 2. Collect generated Swift sources.
set -- "${SWIFT_DIR}"/*.swift
if [ ! -f "$1" ]; then
  rm -rf "${SWIFTMODULE_DIR}"
  exit 0
fi

mkdir -p "${SWIFTMODULE_DIR}"

OPT_FLAG="-Onone"
if [ "${CONFIGURATION:-Debug}" = "Release" ]; then
  OPT_FLAG="-O"
fi

TARGET_DEPLOYMENT="${IPHONEOS_DEPLOYMENT_TARGET:-18.6}"
IS_SIMULATOR=0
if [ "${PLATFORM_NAME:-iphonesimulator}" = "iphonesimulator" ]; then
  IS_SIMULATOR=1
fi

inject_object_into_archive() {
  archive_path="$1"
  obj_path="$2"
  arch_name="$3"

  if file "${archive_path}" | grep -q "universal binary"; then
    tmp_thin="${CACHE_ROOT}/thin-${arch_name}.a"
    lipo "${archive_path}" -thin "${arch_name}" -output "${tmp_thin}"
    ar rcs "${tmp_thin}" "${obj_path}"
    lipo "${archive_path}" -replace "${arch_name}" "${tmp_thin}" -output "${archive_path}"
    rm -f "${tmp_thin}"
  else
    ar rcs "${archive_path}" "${obj_path}"
  fi
}

SWIFTC_VERSION="$(xcrun swiftc --version 2>/dev/null)"

for ARCH in ${ARCHS:-arm64}; do
  if [ "${IS_SIMULATOR}" -eq 1 ]; then
    TRIPLE="${ARCH}-apple-ios${TARGET_DEPLOYMENT}-simulator"
    MODULE_BASENAME="${ARCH}-apple-ios-simulator"
  else
    TRIPLE="${ARCH}-apple-ios${TARGET_DEPLOYMENT}"
    MODULE_BASENAME="${ARCH}-apple-ios"
  fi

  CACHE_DIR="${CACHE_ROOT}/${CONFIGURATION:-Debug}-${TRIPLE}"
  mkdir -p "${CACHE_DIR}"

  STAMP_FILE="${CACHE_DIR}/input.sha256"
  CACHE_OBJ="${CACHE_DIR}/KotlinSwiftSupport.o"
  CACHE_MOD="${CACHE_DIR}/${MODULE_BASENAME}.swiftmodule"

  CURRENT_STAMP=$(
    {
      printf '%s\n' "${TRIPLE}" "${OPT_FLAG}" "${SDKROOT:-}" "${SWIFTC_VERSION}"
      cat "${HEADERS_DIR}/${FRAMEWORK_NAME}.h"
      [ -f "${APINOTES_DST}" ] && cat "${APINOTES_DST}"
      for f in "$@"; do
        printf '=== %s ===\n' "$(basename "$f")"
        cat "$f"
      done
    } | shasum -a 256 | awk '{print $1}'
  )

  RECOMPILED=0
  if [ ! -f "${STAMP_FILE}" ] || [ "$(cat "${STAMP_FILE}")" != "${CURRENT_STAMP}" ] || [ ! -f "${CACHE_OBJ}" ] || [ ! -f "${CACHE_MOD}" ]; then
    echo "kotlin-swift-support: compiling Swift overlay into ${FRAMEWORK_NAME}.framework (${TRIPLE})..."
    xcrun swiftc \
      -module-name "${FRAMEWORK_NAME}" \
      -import-underlying-module \
      -parse-as-library \
      -whole-module-optimization \
      ${OPT_FLAG} \
      -sdk "${SDKROOT}" \
      -target "${TRIPLE}" \
      -F "$(dirname "${FRAMEWORK_DIR}")" \
      -I "${HEADERS_DIR}" \
      -emit-object -o "${CACHE_OBJ}" \
      -emit-module -emit-module-path "${CACHE_MOD}" \
      "$@"
    printf '%s\n' "${CURRENT_STAMP}" > "${STAMP_FILE}"
    RECOMPILED=1
  fi

  # Copy compiled .swiftmodule / .swiftdoc / .swiftsourceinfo into the framework (only if changed).
  for ext in swiftmodule swiftdoc swiftsourceinfo; do
    src_art="${CACHE_DIR}/${MODULE_BASENAME}.${ext}"
    dst_art="${SWIFTMODULE_DIR}/${MODULE_BASENAME}.${ext}"
    if [ -f "${src_art}" ]; then
      if ! cmp -s "${src_art}" "${dst_art}" 2>/dev/null; then
        cp "${src_art}" "${dst_art}"
      fi
    fi
  done

  # Inject KotlinSwiftSupport.o into the static framework archive if freshly compiled or missing.
  INJECTED_STAMP="${FRAMEWORK_DIR}/.kotlin-swift-support-${ARCH}.sha256"
  NEEDS_INJECT=0
  if [ "${RECOMPILED}" -eq 1 ] || [ ! -f "${INJECTED_STAMP}" ] || [ "$(cat "${INJECTED_STAMP}")" != "${CURRENT_STAMP}" ]; then
    NEEDS_INJECT=1
  elif ! ar t "${FRAMEWORK_BIN}" 2>/dev/null | grep -qx "KotlinSwiftSupport.o"; then
    NEEDS_INJECT=1
  fi

  if [ "${NEEDS_INJECT}" -eq 1 ]; then
    inject_object_into_archive "${FRAMEWORK_BIN}" "${CACHE_OBJ}" "${ARCH}"
    printf '%s\n' "${CURRENT_STAMP}" > "${INJECTED_STAMP}"
  fi
done
