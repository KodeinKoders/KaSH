#!/usr/bin/env bash
# Checks the archive of Linux that `:app:packageTarGz` makes, before it is distributed (KaTTY's check, with KaSH's files):
# - its launcher, the JVM and JCEF (libjcef, CEF's libcef, the helper of Chromium's processes) are for the processor it is named after (the Machine
#   field of their ELF header): a Gradle that runs on a JDK of another processor would build the runtime for that one;
# - the launcher, the helpers of the runtime and Chromium's helper are executable (an archive of Gradle writes every file as 0644 unless told
#   otherwise, and jpackage drops the executable bit of the resources);
# - no library of the processor, in the folders or in the jars (where Skiko is), asks for a glibc newer than the one KaSH says it runs on: the one
#   of the oldest system that builds it (Ubuntu 24.04's, 2.39), since JCEF is built with that system's compiler.
# Usage: scripts/check-linux-archive.sh <KaSH-…-linux-<x64|arm64>.tar.gz> <x64|arm64> [newest glibc, 2.39 by default]
set -euo pipefail

archive="$1"
arch="$2"
glibc="${3:-2.39}"

case "$arch" in
  x64) machine="X86-64" ;;
  arm64) machine="AArch64" ;;
  *) echo "Unknown processor: $arch" >&2; exit 2 ;;
esac

work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
tar -xzf "$archive" -C "$work"
root="$(find "$work" -mindepth 1 -maxdepth 1 -type d)"
if [[ "$(echo "$root" | wc -l)" -ne 1 ]]; then
  echo "::error::The archive should hold one folder, it holds: $(ls "$work")"
  exit 1
fi

failed=0
fail() {
  echo "::error::$1"
  failed=1
}

# The libraries of the jars, unpacked: the ones of every processor, which are told apart by their header.
mkdir "$work/jars"
for jar in "$root"/lib/app/*.jar; do
  unzip -qq -o "$jar" '*.so' '*.so.*' -d "$work/jars/$(basename "$jar" .jar)" 2>/dev/null || true
done

jcef="$root/lib/app/resources/jcef"
for file in "$root/bin/KaSH" "$root/lib/runtime/lib/server/libjvm.so" "$jcef/libjcef.so" "$jcef/libcef.so" "$jcef/jcef_helper"; do
  if [[ ! -f "$file" ]]; then
    fail "${file#"$work"/} is missing: the build does not put it where it did"
    continue
  fi
  found="$(readelf -h "$file" | sed -n 's/^ *Machine: *//p')"
  echo "${file#"$work"/}: $found"
  [[ "$found" == *"$machine"* ]] || fail "${file#"$work"/} is for $found, not $machine"
done

for file in "$root/bin/KaSH" "$root/lib/runtime/lib/jspawnhelper" "$jcef/jcef_helper"; do
  [[ -x "$file" ]] || fail "${file#"$work"/} is not executable"
done

# Chromium's setuid sandbox, which JCEF does not use and an archive cannot install (jcefBundle leaves it out).
[[ ! -e "$jcef/chrome-sandbox" ]] || fail "${jcef#"$work"/}/chrome-sandbox should not be in the archive"

# The newest version of glibc that each ELF file of the processor asks for.
newest="0"
while IFS= read -r -d '' file; do
  head -c 4 "$file" | grep -q $'\x7fELF' || continue
  [[ "$(readelf -h "$file" 2>/dev/null | sed -n 's/^ *Machine: *//p')" == *"$machine"* ]] || continue
  # A file that asks for no glibc (a static one, or no symbol of it) gives nothing, which is not a failure.
  version="$( (objdump -T "$file" 2>/dev/null || true) | (grep -o 'GLIBC_[0-9.]*' || true) | sed 's/GLIBC_//' | sort -V | tail -1)"
  [[ -n "$version" ]] || continue
  if [[ "$(printf '%s\n%s\n' "$glibc" "$version" | sort -V | tail -1)" != "$glibc" ]]; then
    fail "${file#"$work"/} asks for glibc $version, newer than $glibc"
  fi
  newest="$(printf '%s\n%s\n' "$newest" "$version" | sort -V | tail -1)"
done < <(find "$root" "$work/jars" -type f -print0)
echo "The newest glibc that a library asks for: $newest (at most $glibc)"

exit "$failed"
