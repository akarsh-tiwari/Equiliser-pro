#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")/../.." && pwd)"
BUILD_DIR="$ROOT_DIR/core-dsp/build"

cmake -S "$ROOT_DIR/core-dsp" -B "$BUILD_DIR" \
  -DCMAKE_BUILD_TYPE=Release \
  -DCMAKE_OSX_ARCHITECTURES=arm64 \
  -DEQ_CORE_BUILD_SHARED=ON \
  -DEQ_CORE_BUILD_TESTS=ON \
  -DEQ_CORE_ENABLE_ACCELERATE=ON

cmake --build "$BUILD_DIR" --config Release --parallel
ctest --test-dir "$BUILD_DIR" --output-on-failure

echo "Built macOS libequiliser_core successfully at $BUILD_DIR/libequiliser_core.dylib"
