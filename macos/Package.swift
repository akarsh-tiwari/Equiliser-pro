// swift-tools-version: 5.9
import PackageDescription

let package = Package(
    name: "EquiliserMac",
    platforms: [
        .macOS(.v14)
    ],
    products: [
        .library(
            name: "EquiliserCore",
            targets: ["EquiliserCore"]
        ),
        .library(
            name: "EquiliserAUv3",
            targets: ["EquiliserAUv3"]
        ),
        .executable(
            name: "EquiliserMac",
            targets: ["EquiliserMac"]
        )
    ],
    targets: [
        .target(
            name: "CEquiliserAtomics",
            path: "Sources/CEquiliserAtomics",
            publicHeadersPath: "include"
        ),
        .target(
            name: "CEquiliserCoreBridge",
            path: "Sources/CEquiliserCoreBridge",
            publicHeadersPath: "include"
        ),
        .target(
            name: "EquiliserCore",
            dependencies: ["CEquiliserAtomics", "CEquiliserCoreBridge"],
            path: "Sources/EquiliserCore",
            swiftSettings: [
                .unsafeFlags(["-gnone"], .when(configuration: .release))
            ],
            linkerSettings: [
                .linkedFramework("AppKit"),
                .linkedFramework("AVFoundation"),
                .linkedFramework("AudioToolbox"),
                .linkedFramework("CoreAudio"),
                .linkedFramework("CoreBluetooth"),
                .linkedFramework("CoreMotion"),
                .linkedFramework("Accelerate"),
                .linkedFramework("Security"),
                .linkedFramework("UniformTypeIdentifiers")
            ]
        ),
        .target(
            name: "EquiliserAUv3",
            dependencies: ["EquiliserCore"],
            path: "Sources/EquiliserAUv3",
            swiftSettings: [
                .unsafeFlags(["-gnone"], .when(configuration: .release))
            ],
            linkerSettings: [
                .linkedFramework("AVFoundation"),
                .linkedFramework("AudioToolbox"),
                .linkedFramework("CoreAudio"),
                .linkedFramework("Accelerate")
            ]
        ),
        .executableTarget(
            name: "EquiliserMac",
            dependencies: ["EquiliserCore", "EquiliserAUv3"],
            path: "Sources/EquiliserMac",
            swiftSettings: [
                .unsafeFlags(["-gnone"], .when(configuration: .release))
            ],
            linkerSettings: [
                .linkedFramework("AppKit"),
                .linkedFramework("SwiftUI"),
                .linkedFramework("AVFoundation"),
                .linkedFramework("AudioToolbox"),
                .linkedFramework("CoreAudio"),
                .linkedFramework("CoreBluetooth"),
                .linkedFramework("CoreMotion"),
                .linkedFramework("Accelerate"),
                .linkedFramework("Carbon"),
                .linkedFramework("Security"),
                .linkedFramework("ServiceManagement"),
                .linkedFramework("UniformTypeIdentifiers"),
                .linkedFramework("UserNotifications"),
                .unsafeFlags(["-Xlinker", "-dead_strip"], .when(configuration: .release))
            ]
        ),
        .testTarget(
            name: "EquiliserCoreTests",
            dependencies: ["EquiliserCore", "EquiliserAUv3"],
            path: "Tests/EquiliserCoreTests"
        )
    ]
)
