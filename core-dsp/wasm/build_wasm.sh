#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")/../.." && pwd)"
OUT_DIR="$ROOT_DIR/safari/shared"

if ! command -v em++ >/dev/null 2>&1; then
  echo "Emscripten (em++) not found in PATH. Install emsdk to build libequiliser_core WASM." >&2
  exit 1
fi

em++ -std=c++20 -O3 -fno-exceptions -fno-rtti \
  -I"$ROOT_DIR/core-dsp/include" \
  -I"$ROOT_DIR/core-dsp/src" \
  "$ROOT_DIR/core-dsp/src/equiliser_core.cpp" \
  "$ROOT_DIR/core-dsp/src/peq_parser.cpp" \
  "$ROOT_DIR/core-dsp/wasm/equiliser_core_wasm.cpp" \
  -s WASM=1 \
  -s MODULARIZE=1 \
  -s EXPORT_ES6=1 \
  -s ALLOW_MEMORY_GROWTH=1 \
  -s EXPORTED_FUNCTIONS='["_malloc","_free","_eq_wasm_version","_eq_wasm_create","_eq_wasm_destroy","_eq_wasm_reset","_eq_wasm_set_basic_params","_eq_wasm_set_pro_peq","_eq_wasm_set_dynamic_eq","_eq_wasm_set_mid_side","_eq_wasm_set_convolver","_eq_wasm_process_planar_f32","_eq_wasm_load_ir_wav","_eq_wasm_load_ir_pcm","_eq_wasm_clear_ir","_eq_wasm_load_hrtf_ir","_eq_wasm_ltas_begin_reference","_eq_wasm_ltas_feed_reference","_eq_wasm_ltas_begin_target","_eq_wasm_ltas_feed_target","_eq_wasm_ltas_compute_match_eq","_eq_wasm_get_telemetry_array"]' \
  -s EXPORTED_RUNTIME_METHODS='["UTF8ToString","HEAP32","HEAPF32","HEAPF64","HEAPU8"]' \
  -o "$OUT_DIR/equiliser_core_wasm.mjs"

echo "Built Safari WASM core at $OUT_DIR/equiliser_core_wasm.mjs"
