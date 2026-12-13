{
  "targets": [
    {
      "target_name": "wasapi_dsp",
      "sources": [ "native/wasapi_dsp.cc" ],
      "include_dirs": [
        "<!@(node -p \"require('node-addon-api').include\")"
      ],
      "defines": [ "NAPI_DISABLE_CPP_EXCEPTIONS" ],
      "conditions": [
        ["OS=='win'", {
          "libraries": [
            "-lole32",
            "-lavrt",
            "-luuid"
          ],
          "msvs_settings": {
            "VCCLCompilerTool": {
              "ExceptionHandling": 0,
              "Optimization": 2,
              "DebugInformationFormat": 0,
              "AdditionalOptions": [ "/std:c++17", "/Gw", "/Gy" ]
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
            "CLANG_CXX_LANGUAGE_STANDARD": "c++17",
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
          "cflags_cc": [ "-std=c++17", "-O3", "-fno-exceptions", "-fvisibility=hidden", "-Wall", "-Wextra" ],
          "ldflags": [ "-Wl,-s", "-Wl,--gc-sections" ]
        }]
      ]
    }
  ]
}
