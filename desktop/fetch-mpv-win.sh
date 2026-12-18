#!/usr/bin/env bash
# Bundles the Windows mpv build into resources/mpv so the packaged app
# has its video engine. Pinned release + sha256: a changed download is
# a failed build, not a silent engine swap.
set -euo pipefail

MPV_TAG="20261210"
MPV_FILE="mpv-x86_64-${MPV_TAG}-git-afd386480c.7z"
MPV_SHA="f91b579ecbbf620c7dcd4de100e5a79589fb5ea224e9d2e95c78c792d5eea63a"
URL="https://github.com/shinchiro/mpv-winbuild-cmake/releases/download/${MPV_TAG}/${MPV_FILE}"

mkdir -p resources/mpv
echo "downloading ${MPV_FILE}"
curl -fsSL --retry 3 -o /tmp/mpv-win.7z "${URL}"

echo "${MPV_SHA}  /tmp/mpv-win.7z" | sha256sum -c -

if ! command -v 7z >/dev/null 2>&1; then
  sudo apt-get update -qq && sudo apt-get install -y -qq p7zip-full
fi

7z x -y -oresources/mpv /tmp/mpv-win.7z >/dev/null
test -f resources/mpv/mpv.exe
echo "mpv.exe bundled: $(ls -l resources/mpv/mpv.exe | awk '{print $5}') bytes"
