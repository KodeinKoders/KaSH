#!/bin/sh
# Builds the KaSH application bundle and installs it in a folder that Spotlight and Raycast index, so that it can be launched from them.
# Usage: scripts/install.sh [--dest <folder>]
# The folder is ~/Applications by default (no administrator rights needed), or $KASH_INSTALL_DIR, or --dest (for instance /Applications).
set -e

usage() {
    echo "Usage: scripts/install.sh [--dest <folder>]"
    echo "Builds KaSH.app and installs it in <folder> (default: \$KASH_INSTALL_DIR, else ~/Applications)."
}

fail() {
    echo "install.sh: $1" >&2
    exit 1
}

dest="${KASH_INSTALL_DIR:-$HOME/Applications}"
while [ $# -gt 0 ]; do
    case "$1" in
        --dest)
            [ $# -ge 2 ] || fail "--dest needs a folder"
            dest="$2"
            shift 2
            ;;
        -h | --help)
            usage
            exit 0
            ;;
        *)
            usage >&2
            exit 1
            ;;
    esac
done

# A relative folder is the one where the script is started from, before it goes to the project: `--dest Apps` installed into the project.
case "$dest" in
    /*) ;;
    *) dest="$PWD/$dest" ;;
esac

# Gradle's tasks are those of the project, whatever the folder that the script is started from.
cd "$(dirname "$0")/.."

# This script is macOS's (scripts/install.ps1 is Windows'): its JCEF is built for the machine's system and CPU.
[ "$(uname -s)" = "Darwin" ] || fail "this script installs KaSH on macOS: on Windows, run scripts\\install.ps1"
# The build makes JCEF from this submodule, and its dependencies with vcpkg, a submodule of it. They are not initialized here: the script does
# not change the checkout. The tools that it needs (brew install cmake ninja pkgconf bison) are checked by the build.
[ -f jcef/CMakeLists.txt ] && [ -f jcef/third_party/vcpkg/bootstrap-vcpkg.sh ] \
    || fail "the jcef submodule is missing: run 'git submodule update --init --recursive'"

mkdir -p "$dest"
dest="$(cd "$dest" && pwd -P)"
installed="$dest/KaSH.app"
staging="$dest/.KaSH.app.new"
previous="$dest/.KaSH.app.old"

# Replacing the bundle under a program that runs from it would break it (KaSH, and Chromium's helpers, which are in it too). Nothing is stopped
# for the user: other instances may be theirs, and KaSH has to quit by itself to keep what its services write. Checked before the build, and
# again before the bundle is replaced: KaSH may have been opened while it built.
# The command line of a process of the bundle starts with its path (and awk's own does not, which `pgrep -f` would match).
refuse_if_running() {
    if ps -axo command= | awk -v path="$installed/Contents/" 'index($0, path) == 1 { found = 1 } END { exit !found }'; then
        fail "KaSH is running from $installed: quit it and run this again"
    fi
}
refuse_if_running

# The bundle, with the executable bits of Chromium's helpers given back (restoreExecutableBits, which follows it).
./gradlew :app:createDistributable

bundle="app/build/compose/binaries/main/app/KaSH.app"
[ -d "$bundle" ] || fail "the build did not make $bundle"

# The new bundle is complete before the old one goes, so a copy that fails leaves the installed application as it was. The old one is moved
# aside, the new one takes its place, and the old one is deleted only then: it comes back when the new one cannot take its place.
# The folders aside do not end with .app, so that Launch Services never takes them for applications.
trap 'rm -rf "$staging"' EXIT
rm -rf "$staging" "$previous"
ditto "$bundle" "$staging"
refuse_if_running
if [ -e "$installed" ]; then
    mv "$installed" "$previous"
fi
if ! mv "$staging" "$installed"; then
    if [ -e "$previous" ]; then
        mv "$previous" "$installed"
    fi
    fail "the new bundle could not take the place of $installed, which is as it was"
fi
rm -rf "$previous"

# jpackage signs the bundle ad hoc: a copy that lost that would not open.
codesign --verify --deep --strict "$installed" || fail "the signature of the installed $installed is not valid"

# Spotlight and Launch Services find a new application on their own, but after a delay: say it now.
mdimport "$installed" || true
lsregister="/System/Library/Frameworks/CoreServices.framework/Frameworks/LaunchServices.framework/Support/lsregister"
if [ -x "$lsregister" ]; then
    "$lsregister" -f "$installed" || true
fi

version="$(/usr/libexec/PlistBuddy -c "Print :CFBundleShortVersionString" "$installed/Contents/Info.plist")"
echo "Installed KaSH $version in $installed"
echo "Open it from Spotlight or Raycast, or with: open -a \"$installed\""
