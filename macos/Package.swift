// swift-tools-version: 5.9
import PackageDescription

let package = Package(
    name: "EquiliserMac",
    platforms: [
        .macOS(.v14)
    ],
    products: [
        .executable(
            name: "EquiliserMac",
            targets: ["EquiliserMac"]
        )
    ],
    targets: [
        .executableTarget(
            name: "EquiliserMac",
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
                .linkedFramework("Accelerate"),
                .linkedFramework("Carbon"),
                .linkedFramework("Security"),
                .linkedFramework("ServiceManagement"),
                .linkedFramework("UniformTypeIdentifiers"),
                .unsafeFlags(["-Xlinker", "-dead_strip"], .when(configuration: .release))
            ]
        )
    ]
)
