{
  "targets": [
    {
      "target_name": "wasapi_dsp",
      "sources": [
        "native/wasapi_dsp.cc",
        "../core-dsp/src/equiliser_core.cpp",
        "../core-dsp/src/peq_parser.cpp"
      ],
      "include_dirs": [
        "<!@(node -p \"require('node-addon-api').include\")",
        "../core-dsp/include",
        "../core-dsp/src"
      ],
      "defines": [ "NAPI_DISABLE_CPP_EXCEPTIONS" ],
      "conditions": [
        ["OS=='win'", {
          "defines": [
            "WIN32_LEAN_AND_MEAN",
            "NOMINMAX",
            "_UNICODE",
            "UNICODE"
          ],
          "libraries": [
            "ole32.lib",
            "avrt.lib",
            "uuid.lib"
          ],
          "msvs_settings": {
            "VCCLCompilerTool": {
              "ExceptionHandling": 1,
              "Optimization": 2,
              "DebugInformationFormat": 0,
              "AdditionalOptions": [ "/std:c++20", "/Zc:__cplusplus", "/Gw", "/Gy", "/W3" ]
            },
            "VCLinkerTool": {
              "GenerateDebugInformation": "false",
              "OptimizeReferences": 2,
              "EnableCOMDATFolding": 2
            }
          }
        }],
        ["OS=='mac'", {
          "xcode_settings": {
            "CLANG_CXX_LANGUAGE_STANDARD": "c++20",
            "GCC_ENABLE_CPP_EXCEPTIONS": "NO",
            "GCC_ENABLE_CPP_RTTI": "NO",
            "GCC_GENERATE_DEBUGGING_SYMBOLS": "NO",
            "DEPLOYMENT_POSTPROCESSING": "YES",
            "STRIP_INSTALLED_PRODUCT": "YES",
            "STRIPFLAGS": "-x",
            "OTHER_CPLUSPLUSFLAGS": [ "-O3", "-Wall", "-Wextra" ],
            "OTHER_LDFLAGS": [ "-Wl,-dead_strip" ]
          }
        }],
        ["OS=='linux' or OS=='android'", {
          "cflags_cc": [ "-std=c++20", "-O3", "-fno-exceptions", "-fvisibility=hidden", "-Wall", "-Wextra" ],
          "ldflags": [ "-Wl,-s", "-Wl,--gc-sections" ]
        }]
      ]
    }
  ]
}
