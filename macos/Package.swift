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
        .executableTarget(
            name: "EquiliserMac",
            dependencies: ["EquiliserCore"],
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
                .unsafeFlags(["-Xlinker", "-dead_strip"], .when(configuration: .release))
            ]
        ),
        .testTarget(
            name: "EquiliserCoreTests",
            dependencies: ["EquiliserCore"],
            path: "Tests/EquiliserCoreTests"
        )
    ]
)
