#!/usr/bin/env bash
# Fetch a static Windows ffmpeg into resources/bin so posters + yt-dlp
# merging + 2K/4K downloads work for a normal user (no PATH ffmpeg needed).
set -euo pipefail
mkdir -p resources/bin
URL="https://www.gyan.dev/ffmpeg/builds/ffmpeg-release-essentials.zip"
curl -fsSL --retry 3 -o /tmp/ffmpeg-win.zip "$URL"
unzip -o -j /tmp/ffmpeg-win.zip '*/bin/ffmpeg.exe' -d resources/bin >/dev/null
test -f resources/bin/ffmpeg.exe
echo "ffmpeg.exe bundled: $(ls -l resources/bin/ffmpeg.exe | awk '{print $5}') bytes"
