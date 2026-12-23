#!/usr/bin/env bash
# Exercise the host library with loopback sockets and an in-memory TUN substitute.
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p build
temp=$(mktemp -d "$PWD/build/smoke.XXXXXX")
cp -R native "$temp/jni"
cd "$temp"
make -C jni -j2 shared
export LD_LIBRARY_PATH=jni/third-part/yaml/bin:jni/third-part/lwip/bin:jni/third-part/hev-task-system/bin
python3 ../../tests/tun_smoke.py
