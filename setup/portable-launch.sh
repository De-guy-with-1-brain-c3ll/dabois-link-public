#!/bin/sh
set -eu
role='__ROLE__'
platform='__PLATFORM__'
checksum='__CHECKSUM__'
case "$platform:$(uname -s):$(uname -m)" in
    mac:Darwin:arm64|linux:Linux:x86_64) ;;
    *) printf '%s\n' 'This DABOIS installer is for a different operating system or processor.' >&2; exit 1 ;;
esac
if [ "$platform" = mac ]; then
    cache="$HOME/Library/Application Support/DABOIS/Installers"
else
    cache="${XDG_DATA_HOME:-$HOME/.local/share}/dabois/installers"
fi
umask 077
root="$cache/$checksum"
mkdir -p "$cache"
if [ ! -f "$root/ready" ]; then
    stage=$(mktemp -d "$cache/.staging-XXXXXXXX")
    trap 'rm -rf -- "$stage"' EXIT
    line=$(awk '/^__DABOIS_PAYLOAD__$/ { print NR + 1; exit }' "$0")
    tail -n "+$line" "$0" > "$stage/payload.tar.gz"
    if [ "$platform" = mac ]; then actual=$(shasum -a 256 "$stage/payload.tar.gz"); else actual=$(sha256sum "$stage/payload.tar.gz"); fi
    [ "${actual%% *}" = "$checksum" ] || { printf '%s\n' 'Installer checksum mismatch.' >&2; exit 1; }
    mkdir "$stage/app"
    tar -xzf "$stage/payload.tar.gz" -C "$stage/app"
    mkdir "$stage/app/runtime"
    tar -xzf "$stage/app/runtime.tar.gz" --strip-components=1 -C "$stage/app/runtime"
    if [ "$platform" = mac ]; then java="$stage/app/runtime/Contents/Home/bin/java"; else java="$stage/app/runtime/bin/java"; fi
    [ -x "$java" ] || { printf '%s\n' 'The installer could not start its bundled Java runtime.' >&2; exit 1; }
    rm "$stage/app/runtime.tar.gz"
    : > "$stage/app/ready"
    if [ ! -d "$root" ]; then mv "$stage/app" "$root"; fi
    [ -f "$root/ready" ] || exit 1
    rm -rf -- "$stage"
    trap - EXIT
fi
if [ "$platform" = mac ]; then java="$root/runtime/Contents/Home/bin/java"; else java="$root/runtime/bin/java"; fi
if [ "${1:-}" = --verify ]; then role=--verify; fi
exec "$java" --enable-native-access=ALL-UNNAMED "-Ddabois.fx=$root/fx" -jar "$root/DABOIS-Setup.jar" "$role"
exit 1
__DABOIS_PAYLOAD__
