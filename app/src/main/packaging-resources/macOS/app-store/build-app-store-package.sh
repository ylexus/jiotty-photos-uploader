#!/usr/bin/env bash
# Builds the Mac App Store package: a universal (Apple silicon and Intel) app that runs in the App Sandbox, signed for the App Store, in an
# installer package signed for upload. Run it from the repository root on an Apple silicon Mac; see RELEASING.md.
#
#   build-app-store-package.sh X.Y.Z
#
# Environment:
#   CLIENT_SECRET_PATH               the Google OAuth client secret JSON, baked into the app
#   X64_JDK                          an x64 Liberica JDK 25 Full, for the Intel half (as for the Intel DMG)
#   MAS_APP_SIGNING_IDENTITY         "Apple Distribution: <name> (<team ID>)"
#   MAS_INSTALLER_SIGNING_IDENTITY   "3rd Party Mac Developer Installer: <name> (<team ID>)" (the Mac Installer Distribution certificate)
#   MAS_PROVISIONING_PROFILE         the app's Mac App Store provisioning profile (.provisionprofile)
#   MAS_BUILD_VERSION                optional CFBundleVersion, the build number; by default the build time, YYYYMMDD.HHMM in UTC, which App Store
#                                    Connect needs to be higher than any build uploaded before
#   MAS_API_KEY, MAS_API_ISSUER_ID   optional App Store Connect API key file (AuthKey_<key ID>.p8, as Apple names it) and its issuer ID: with
#                                    both set, the package is also uploaded to App Store Connect
#
# With MAS_LOCAL_TEST=1 it signs the app with MAC_SIGNING_IDENTITY (Developer ID) and the bundle ID <usual>.sandboxtest instead, and builds no
# installer package: an App Store signature only runs once installed from the App Store or TestFlight, this one runs locally, in the sandbox.
set -euo pipefail

version="${1:-}"
[[ "${version}" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || { echo >&2 "Usage: $0 X.Y.Z"; exit 2; }
local_test="${MAS_LOCAL_TEST:-}"
build_version="${MAS_BUILD_VERSION:-$(date -u +%Y%m%d.%H%M)}"
[[ "${build_version}" =~ ^[0-9]+(\.[0-9]+){0,2}$ ]] || { echo >&2 "MAS_BUILD_VERSION must be one to three numbers separated by dots"; exit 2; }

require() {
  for name in "$@"; do
    [[ -n "${!name:-}" ]] || { echo >&2 "Set ${name}"; exit 2; }
  done
}
require CLIENT_SECRET_PATH X64_JDK
if [[ -n "${local_test}" ]]; then
  require MAC_SIGNING_IDENTITY
  app_identity="${MAC_SIGNING_IDENTITY}"
else
  require MAS_APP_SIGNING_IDENTITY MAS_INSTALLER_SIGNING_IDENTITY MAS_PROVISIONING_PROFILE
  if [[ -n "${MAS_API_KEY:-}" || -n "${MAS_API_ISSUER_ID:-}" ]]; then
    require MAS_API_KEY MAS_API_ISSUER_ID
    [[ -f "${MAS_API_KEY}" && "$(basename "${MAS_API_KEY}")" =~ ^AuthKey_([A-Z0-9]+)\.p8$ ]] ||
      { echo >&2 "MAS_API_KEY must be an existing AuthKey_<key ID>.p8 file"; exit 2; }
    api_key_id="${BASH_REMATCH[1]}"
  fi
  app_identity="${MAS_APP_SIGNING_IDENTITY}"
fi
[[ "$(uname -m)" == "arm64" ]] || { echo >&2 "Run this on an Apple silicon Mac"; exit 2; }

repo_dir="$(pwd)"
[[ -x "${repo_dir}/gradlew" ]] || { echo >&2 "Run this from the repository root"; exit 2; }
resources_dir="${repo_dir}/app/src/main/packaging-resources/macOS/app-store"
app_name="Jiotty Photos Uploader"
out_dir="${repo_dir}/build/mac-app-store"
work_dir="${out_dir}/work"
rm -rf "${out_dir}"
mkdir -p "${work_dir}"

# --- 1. an unsigned app image for each architecture ---

build_image() {
  local arch="$1"
  echo "Building the ${arch} app image..."
  if [[ "${arch}" == "arm64" ]]; then
    env -u MAC_SIGNING_IDENTITY ./gradlew -q clean test jpackageImage "-DVERSION=${version}"
  else
    # Gradle itself must run as x64: the JavaFX artifacts and the runtime image follow the architecture of the JVM running the build
    env -u MAC_SIGNING_IDENTITY arch -x86_64 env "JAVA_HOME=${X64_JDK}" ./gradlew -q clean jpackageImage "-DVERSION=${version}" \
      -Porg.gradle.java.installations.auto-detect=false "-Porg.gradle.java.installations.paths=${X64_JDK}"
  fi
  ditto "app/build/jpackage/${app_name}.app" "${work_dir}/${arch}.app"
}
build_image arm64
build_image x64

# --- 2. merge them into a universal app ---

app="${out_dir}/${app_name}.app"
ditto "${work_dir}/arm64.app" "${app}"
is_mach_o() { [[ "$(file -b "$1")" == *Mach-O* ]]; }

# The two images differ in their native code, merged with lipo, and in a few runtime files that only record the architecture: the class library
# (lib/modules) has two constants used only by the foreign memory API's byte order checks, which agree on both, and labels saying which platform
# each module was built for. The arm64 copies serve both. Any other difference stops the build, to be looked at.
merged=0
while IFS= read -r -d '' x64_file; do
  relative="${x64_file#"${work_dir}/x64.app/"}"
  arm64_file="${work_dir}/arm64.app/${relative}"
  if [[ ! -e "${arm64_file}" ]]; then
    echo >&2 "Only in the x64 image: ${relative}"
    exit 1
  fi
  cmp -s "${arm64_file}" "${x64_file}" && continue
  if is_mach_o "${arm64_file}" && is_mach_o "${x64_file}"; then
    lipo -create "${arm64_file}" "${x64_file}" -output "${app}/${relative}"
    merged=$((merged + 1))
    continue
  fi
  case "${relative}" in
    */_CodeSignature/CodeResources | Contents/runtime/Contents/Home/lib/modules | Contents/runtime/Contents/Home/lib/classlist | \
      Contents/runtime/Contents/Home/lib/*.jar) ;;
    *)
      echo >&2 "Unexpected difference between the arm64 and x64 images: ${relative}"
      exit 1
      ;;
  esac
done < <(find "${work_dir}/x64.app" -type f -print0)
echo "Merged ${merged} native files"

# --- 3. adapt it to the App Sandbox ---

app_dir="${app}/Contents/app"
native_dir="${app_dir}/native"
mkdir -p "${native_dir}"

# The sandbox refuses to load native code that the app writes at run time, and these libraries unpack theirs from their jars. Ship it in the app
# instead, universal, under each name the libraries look for, and take it out of the jars so they load it from java.library.path or
# jna.boot.library.path.
universal_native() {
  local jar="$1" arm64_entry="$2" x64_entry="$3"
  shift 3
  local extract_dir="${work_dir}/native"
  rm -rf "${extract_dir}"
  mkdir -p "${extract_dir}"
  # one universal entry, or one per architecture
  local entries=("${arm64_entry}")
  [[ "${x64_entry}" != "${arm64_entry}" ]] && entries+=("${x64_entry}")
  unzip -q -o "${app_dir}/${jar}" "${entries[@]}" -d "${extract_dir}"
  if [[ ${#entries[@]} -eq 1 ]]; then
    cp "${extract_dir}/${arm64_entry}" "${extract_dir}/universal"
  else
    lipo -create "${extract_dir}/${arm64_entry}" "${extract_dir}/${x64_entry}" -output "${extract_dir}/universal"
  fi
  [[ "$(lipo -archs "${extract_dir}/universal")" == *arm64* && "$(lipo -archs "${extract_dir}/universal")" == *x86_64* ]] ||
    { echo >&2 "Not universal: ${arm64_entry} in ${jar}"; exit 1; }
  for name in "$@"; do
    cp "${extract_dir}/universal" "${native_dir}/${name}"
  done
  zip -q -d "${app_dir}/${jar}" "${entries[@]}"
}
jar_named() {
  # shellcheck disable=SC2206 # $1 is a glob
  local matches=("${app_dir}"/$1)
  [[ ${#matches[@]} -eq 1 && -f "${matches[0]}" ]] || { echo >&2 "Expected one jar matching $1, found: ${matches[*]}"; exit 1; }
  basename "${matches[0]}"
}
universal_native "$(jar_named 'jna-*.jar')" com/sun/jna/darwin/libjnidispatch.jnilib com/sun/jna/darwin/libjnidispatch.jnilib libjnidispatch.jnilib
universal_native "$(jar_named 'grpc-netty-shaded-*.jar')" \
  META-INF/native/libio_grpc_netty_shaded_netty_tcnative_osx_aarch_64.jnilib META-INF/native/libio_grpc_netty_shaded_netty_tcnative_osx_x86_64.jnilib \
  libio_grpc_netty_shaded_netty_tcnative_osx_aarch_64.dylib libio_grpc_netty_shaded_netty_tcnative_osx_x86_64.dylib
universal_native "$(jar_named 'conscrypt-openjdk-uber-*.jar')" \
  META-INF/native/libconscrypt_openjdk_jni-osx-aarch_64.dylib META-INF/native/libconscrypt_openjdk_jni-osx-x86_64.dylib \
  libconscrypt_openjdk_jni-osx-aarch_64.dylib libconscrypt_openjdk_jni-osx-x86_64.dylib
for jar in "${app_dir}"/*.jar; do
  if [[ -n "$(unzip -Z1 "${jar}" | grep -E '\.(dylib|jnilib)$' | grep -i -E 'darwin|osx|mac' || true)" ]]; then
    echo >&2 "$(basename "${jar}") still has macOS native code, which would not load in the sandbox"
    exit 1
  fi
done

cfg="${app_dir}/${app_name}.cfg"
grep -q '^\[JavaOptions\]$' "${cfg}" || { echo >&2 "No [JavaOptions] in ${cfg}"; exit 1; }
# jiotty.distribution: the App Store updates the app, so the app must not offer GitHub releases
perl -0pi -e 's/^\[JavaOptions\]\n/[JavaOptions]\njava-options=-Djiotty.distribution=macappstore\njava-options=-Djava.library.path=\$APPDIR\/native\njava-options=-Djna.boot.library.path=\$APPDIR\/native\njava-options=-Djna.nounpack=true\n/m' "${cfg}"

# the runtime's command line tools: the app does not use them
rm -rf "${app}/Contents/runtime/Contents/Home/bin"
# JavaFX's WebKit calls a private macOS function, which App Review rejects (JDK-8289521). The app signs in through the user's browser and the
# release notes dialog that uses WebView is off in this build, so nothing loads it.
rm "${app}/Contents/runtime/Contents/Home/lib/libjfxwebkit.dylib"
while IFS= read -r -d '' f; do
  if is_mach_o "$f" && nm -u "$f" 2>/dev/null | grep '_cache_simulate_memory_warning_event' >/dev/null; then
    echo >&2 "$f uses a private macOS function that App Review rejects"
    exit 1
  fi
done < <(find "${app}" -type f -print0)

plist="${app}/Contents/Info.plist"
bundle_id="$(/usr/libexec/PlistBuddy -c 'Print :CFBundleIdentifier' "${plist}")"
[[ -n "${local_test}" ]] && bundle_id="${bundle_id}.sandboxtest"
/usr/libexec/PlistBuddy -c "Set :CFBundleIdentifier ${bundle_id}" "${plist}"
/usr/libexec/PlistBuddy -c "Set :CFBundleVersion ${build_version}" "${plist}"
/usr/libexec/PlistBuddy -c "Delete :NSMicrophoneUsageDescription" "${plist}" 2>/dev/null || true
# only HTTPS, which is exempt from export compliance documentation
/usr/libexec/PlistBuddy -c "Add :ITSAppUsesNonExemptEncryption bool false" "${plist}"
# the oldest macOS that the launcher and the Java runtime support; the TLS libraries in Contents/app/native need newer ones, but without them gRPC
# uses the JDK's TLS
minimum_macos="$(find "${app}/Contents/MacOS" "${app}/Contents/runtime" -type f -print0 | while IFS= read -r -d '' f; do
  if is_mach_o "$f"; then otool -l "$f" | awk '$1 == "minos" { print $2 }'; fi
done | sort -t. -k1,1n -k2,2n | tail -1)"
[[ -n "${minimum_macos}" ]] || { echo >&2 "Could not work out the minimum macOS version"; exit 1; }
/usr/libexec/PlistBuddy -c "Set :LSMinimumSystemVersion ${minimum_macos}" "${plist}"
echo "Bundle ID ${bundle_id}, version ${version} (${build_version}), macOS ${minimum_macos} or later"

# --- 4. sign ---

entitlements="${work_dir}/entitlements.plist"
if [[ -n "${local_test}" ]]; then
  # without a provisioning profile, no application or team identifier
  cp "${resources_dir}/entitlements.plist" "${entitlements}"
  /usr/libexec/PlistBuddy -c 'Delete :com.apple.application-identifier' -c 'Delete :com.apple.developer.team-identifier' "${entitlements}"
else
  profile_plist="${work_dir}/profile.plist"
  security cms -D -i "${MAS_PROVISIONING_PROFILE}" > "${profile_plist}"
  application_identifier="$(/usr/libexec/PlistBuddy -c 'Print :Entitlements:com.apple.application-identifier' "${profile_plist}")"
  team_identifier="$(/usr/libexec/PlistBuddy -c 'Print :Entitlements:com.apple.developer.team-identifier' "${profile_plist}")"
  [[ "${application_identifier}" == "${team_identifier}.${bundle_id}" ]] ||
    { echo >&2 "The provisioning profile is for ${application_identifier}, not ${team_identifier}.${bundle_id}"; exit 1; }
  sed -e "s/@APPLICATION_IDENTIFIER@/${application_identifier}/" -e "s/@TEAM_IDENTIFIER@/${team_identifier}/" \
    "${resources_dir}/entitlements.plist" > "${entitlements}"
  cp "${MAS_PROVISIONING_PROFILE}" "${app}/Contents/embedded.provisionprofile"
fi

# App Store Connect rejects extended attributes such as com.apple.quarantine, which a downloaded provisioning profile has
xattr -cr "${app}"
sign() { codesign --force --sign "${app_identity}" "$@"; }
# inside out: libraries, then other executables (in the app's sandbox), then the runtime bundle, then the app
while IFS= read -r -d '' f; do
  if is_mach_o "$f"; then
    if [[ -x "$f" && "$f" != *.dylib && "$f" != *.jnilib ]]; then
      sign --entitlements "${resources_dir}/inherit-entitlements.plist" "$f"
    else
      sign "$f"
    fi
  fi
done < <(find "${app}/Contents/runtime" "${app}/Contents/app" -type f -print0)
sign "${app}/Contents/runtime"
sign --entitlements "${entitlements}" "${app}"
codesign --verify --deep --strict "${app}"
echo "Signed ${app}"

# --- 5. the installer package for App Store Connect ---

if [[ -z "${local_test}" ]]; then
  pkg="${out_dir}/macOS-universal-jiotty-photos-uploader-${version}.pkg"
  productbuild --component "${app}" /Applications --sign "${MAS_INSTALLER_SIGNING_IDENTITY}" "${pkg}"
  pkgutil --check-signature "${pkg}"
  echo "Built ${pkg}"

  # --- 6. upload it ---

  if [[ -n "${MAS_API_KEY:-}" ]]; then
    echo "Uploading to App Store Connect..."
    # altool finds the key file by its name, in API_PRIVATE_KEYS_DIR among other places
    API_PRIVATE_KEYS_DIR="$(dirname "${MAS_API_KEY}")" \
      xcrun altool --upload-package "${pkg}" --api-key "${api_key_id}" --api-issuer "${MAS_API_ISSUER_ID}" --wait
    echo "Uploaded; App Store Connect > the app > TestFlight shows the build"
  fi
fi
