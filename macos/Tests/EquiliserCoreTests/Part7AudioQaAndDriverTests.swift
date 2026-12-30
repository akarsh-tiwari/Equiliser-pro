import Accelerate
import AudioToolbox
import AVFoundation
import EquiliserAUv3
import EquiliserCore
import Foundation
import XCTest

final class Part7AudioQaAndDriverTests: XCTestCase {

    func testAccelerateDspKernelThdnAndFrequencyResponseAccuracy() {
        let sampleRate = 48_000.0
        let kernel = AccelerateDspKernel(sampleRate: sampleRate)

        var cfg = PersistedDspConfig()
        cfg.dspEnabled = true
        cfg.autoPreamp = false
        cfg.preampDb = 0.0
        cfg.limiterEnabled = true
        cfg.mbcEnabled = false
        cfg.nightModeEnabled = false
        cfg.bassBoostPercent = 0.0
        cfg.subBassPunchPercent = 0.0
        cfg.fidelityEnhancerPercent = 0.0
        cfg.virtualizerPercent = 0.0
        cfg.orbit3dEnabled = false
        cfg.binaural3dEnabled = false
        cfg.stereoBalance = 0.0
        cfg.speakerHighPassHz = 0.0
        cfg.volumeBoostPercent = 100.0
        cfg.autoEqProfileId = nil
        cfg.karaokeEnabled = false
        for i in 0..<cfg.bands.count {
            cfg.bands[i].gainDb = 0.0
        }
        kernel.updateConfig(cfg, sampleRate: sampleRate)

        // Coherent bin-centered sine wave: bin 88 / 4096 @ 48 kHz = 1031.25 Hz at -6 dBFS
        // AccelerateDspKernel performs a click-free 0.650 s (31,200-frame @ 48 kHz) raised-cosine crossfade
        // when transitioning from default PersistedDspConfig() to flat unity; warm up 40,960 frames first.
        let nFft = 4096
        let warmup = 40_960
        let total = warmup + nFft
        let binIndex = 88
        let freqHz = Double(binIndex) * sampleRate / Double(nFft)
        let amplitude = Float(pow(10.0, -6.0 / 20.0))

        var left = [Float](repeating: 0.0, count: total)
        var right = [Float](repeating: 0.0, count: total)
        for i in 0..<total {
            let s = amplitude * Float(sin(2.0 * Double.pi * freqHz * Double(i) / sampleRate))
            left[i] = s
            right[i] = s
        }

        let block = 256
        var offset = 0
        while offset < total {
            let count = min(block, total - offset)
            left.withUnsafeMutableBufferPointer { lBuf in
                right.withUnsafeMutableBufferPointer { rBuf in
                    kernel.processStereoInPlace(
                        left: lBuf.baseAddress! + offset,
                        right: rBuf.baseAddress! + offset,
                        frameCount: count
                    )
                }
            }
            offset += count
        }

        var mean = 0.0
        for i in 0..<nFft {
            mean += Double(left[warmup + i])
        }
        mean /= Double(nFft)

        var re = 0.0
        var im = 0.0
        var totalPower = 0.0
        for i in 0..<nFft {
            let x = Double(left[warmup + i]) - mean
            totalPower += x * x
            let angle = 2.0 * Double.pi * Double(binIndex) * Double(i) / Double(nFft)
            re += x * cos(angle)
            im += x * sin(angle)
        }
        let fundamentalPower = 2.0 * (re * re + im * im) / Double(nFft)
        let residualPower = max(1e-20, totalPower - fundamentalPower)
        let thdnDb = 10.0 * log10(residualPower / max(1e-20, fundamentalPower))
        XCTAssertLessThan(thdnDb, -85.0, "Unity AccelerateDspKernel THD+N regression: \(thdnDb) dB")

        // Verify +6 dB peaking boost at 1 kHz measures accurately within +-0.5 dB
        cfg.bands[5].gainDb = 6.0
        cfg.limiterEnabled = false
        kernel.updateConfig(cfg, sampleRate: sampleRate)

        let evalFreq = 1000.0
        // AccelerateDspKernel performs a click-free 0.650 s (31,200-frame @ 48 kHz) raised-cosine crossfade
        // when EQ curves change live; warm up 40,960 frames (~853 ms) before measuring steady-state gain.
        let evalWarmup = 40_960
        let evalMeasure = 4096
        let evalTotal = evalWarmup + evalMeasure
        var eqLeft = [Float](repeating: 0.0, count: evalTotal)
        var eqRight = [Float](repeating: 0.0, count: evalTotal)
        let testAmp: Float = 0.25
        for i in 0..<evalTotal {
            let s = testAmp * Float(sin(2.0 * Double.pi * evalFreq * Double(i) / sampleRate))
            eqLeft[i] = s
            eqRight[i] = s
        }
        var eqOff = 0
        while eqOff < evalTotal {
            let count = min(block, evalTotal - eqOff)
            eqLeft.withUnsafeMutableBufferPointer { lBuf in
                eqRight.withUnsafeMutableBufferPointer { rBuf in
                    kernel.processStereoInPlace(
                        left: lBuf.baseAddress! + eqOff,
                        right: rBuf.baseAddress! + eqOff,
                        frameCount: count
                    )
                }
            }
            eqOff += count
        }
        var inSq = 0.0
        var outSq = 0.0
        for i in evalWarmup..<evalTotal {
            let sIn = Double(testAmp) * sin(2.0 * Double.pi * evalFreq * Double(i) / sampleRate)
            let sOut = Double(eqLeft[i])
            inSq += sIn * sIn
            outSq += sOut * sOut
        }
        let measuredGainDb = 10.0 * log10(outSq / max(1e-20, inSq))
        XCTAssertLessThan(abs(measuredGainDb - 6.0), 0.5, "1 kHz +6 dB band accuracy error: measured \(measuredGainDb) dB")
    }

    func testM4SilenceGateIdleCpuEfficiencyAndSingleBlockWake() {
        let sampleRate = 48_000.0
        let frameCount = 512
        let kernel = AccelerateDspKernel(sampleRate: sampleRate)

        var cfg = PersistedDspConfig()
        cfg.dspEnabled = true
        cfg.mbcEnabled = true
        cfg.karaokeEnabled = true
        cfg.bands[1].gainDb = 4.0
        cfg.bands[6].gainDb = 2.5
        kernel.updateConfig(cfg, sampleRate: sampleRate)

        var activeL = [Float](repeating: 0.0, count: frameCount)
        var activeR = [Float](repeating: 0.0, count: frameCount)
        for i in 0..<frameCount {
            let s = Float(0.25 * sin(2.0 * Double.pi * 1000.0 * Double(i) / sampleRate))
            activeL[i] = s
            activeR[i] = s
        }

        // Benchmark active DSP processing
        var workL = activeL
        var workR = activeR
        let activeStart = DispatchTime.now().uptimeNanoseconds
        for _ in 0..<300 {
            workL = activeL
            workR = activeR
            workL.withUnsafeMutableBufferPointer { lBuf in
                workR.withUnsafeMutableBufferPointer { rBuf in
                    kernel.processStereoInPlace(left: lBuf.baseAddress!, right: rBuf.baseAddress!, frameCount: frameCount)
                }
            }
        }
        let activeElapsedNs = DispatchTime.now().uptimeNanoseconds - activeStart
        XCTAssertFalse(kernel.isSilenceGateSleeping)

        // Drive past 500 ms silence hold (60 * 512 = 30,720 frames > 24,000 frames)
        var silentL = [Float](repeating: 0.0, count: frameCount)
        var silentR = [Float](repeating: 0.0, count: frameCount)
        for _ in 0..<60 {
            for i in 0..<frameCount {
                silentL[i] = 0.0
                silentR[i] = 0.0
            }
            silentL.withUnsafeMutableBufferPointer { lBuf in
                silentR.withUnsafeMutableBufferPointer { rBuf in
                    kernel.processStereoInPlace(left: lBuf.baseAddress!, right: rBuf.baseAddress!, frameCount: frameCount)
                }
            }
        }
        XCTAssertTrue(kernel.isSilenceGateSleeping)

        // Benchmark idle silence-gated processing
        let idleStart = DispatchTime.now().uptimeNanoseconds
        for _ in 0..<300 {
            silentL.withUnsafeMutableBufferPointer { lBuf in
                silentR.withUnsafeMutableBufferPointer { rBuf in
                    kernel.processStereoInPlace(left: lBuf.baseAddress!, right: rBuf.baseAddress!, frameCount: frameCount)
                }
            }
        }
        let idleElapsedNs = DispatchTime.now().uptimeNanoseconds - idleStart
        XCTAssertLessThan(idleElapsedNs, activeElapsedNs, "Silence-gated idle path should be faster than active DSP")

        // Single active block wakes kernel immediately
        workL = activeL
        workR = activeR
        workL.withUnsafeMutableBufferPointer { lBuf in
            workR.withUnsafeMutableBufferPointer { rBuf in
                kernel.processStereoInPlace(left: lBuf.baseAddress!, right: rBuf.baseAddress!, frameCount: frameCount)
            }
        }
        XCTAssertFalse(kernel.isSilenceGateSleeping)
    }

    func testEquiliserAUv3InstantiationAndParameters() throws {
        let au = try EquiliserAudioUnit(componentDescription: EquiliserAudioUnit.componentDescription)
        XCTAssertNotNil(au.parameterTree)
        XCTAssertEqual(au.parameterTree?.allParameters.count, EquiliserAUParameterAddress.allCases.count)

        let band1k = au.parameterTree?.parameter(withAddress: EquiliserAUParameterAddress.band1kHz.rawValue)
        XCTAssertNotNil(band1k)
        band1k?.value = 4.5
        XCTAssertEqual(band1k?.value ?? 0.0, 4.5, accuracy: 0.01)

        try au.allocateRenderResources()
        XCTAssertEqual(au.latency, 0.0, accuracy: 0.005)
        au.deallocateRenderResources()
    }

    func testSparkleReleaseVerifierSemverSha256AndAppcast() {
        XCTAssertTrue(MacSparkleReleaseVerifier.isNewerVersion(candidate: "1.0.6", than: "1.0.5"))
        XCTAssertTrue(MacSparkleReleaseVerifier.isNewerVersion(candidate: "v1.1.0", than: "1.0.5"))
        XCTAssertFalse(MacSparkleReleaseVerifier.isNewerVersion(candidate: "1.0.5", than: "1.0.5"))
        XCTAssertFalse(MacSparkleReleaseVerifier.isNewerVersion(candidate: "1.0.4", than: "1.0.5"))

        let payload = Data("Equiliser Pro macOS v1.0.5 verified DMG".utf8)
        let digest = MacSparkleReleaseVerifier.sha256Hex(data: payload)
        XCTAssertEqual(digest.count, 64)
        XCTAssertTrue(MacSparkleReleaseVerifier.verifySha256(data: payload, expectedHex: digest))
        XCTAssertFalse(MacSparkleReleaseVerifier.verifySha256(data: Data("tampered".utf8), expectedHex: digest))

        let sums = "\(digest)  Equiliser-Pro-v1.0.5-macOS.dmg\n"
        XCTAssertEqual(
            MacSparkleReleaseVerifier.extractChecksum(from: sums, artifactName: "Equiliser-Pro-v1.0.5-macOS.dmg"),
            digest
        )

        let xml = MacSparkleReleaseVerifier.generateSparkleAppcastXml(
            version: "1.0.5",
            buildNumber: "7",
            dmgDownloadUrl: "https://github.com/akarsh-tiwari/Equiliser-pro/releases/download/v1.0.5/Equiliser-Pro-v1.0.5-macOS.dmg",
            dmgByteLength: 4_200_000,
            sha256Hex: digest
        )
        XCTAssertTrue(xml.contains("<sparkle:shortVersionString>1.0.5</sparkle:shortVersionString>"))
        XCTAssertTrue(xml.contains("Equiliser-Pro-v1.0.5-macOS.dmg"))
        XCTAssertTrue(xml.contains(digest))
    }

    func testReleaseParsingEtagCachingAndDeduplication() async {
        XCTAssertEqual(
            MacSparkleReleaseVerifier.defaultGithubReleasesApiUrlString,
            "https://api.github.com/repos/akarsh-tiwari/Equiliser-pro/releases/latest"
        )

        let draftJson = Data("""
        {"tag_name":"v1.1.0","draft":true,"prerelease":false,"body":"Draft"}
        """.utf8)
        let draftParsed = MacSparkleReleaseVerifier.parseReleaseJson(data: draftJson, currentVersion: "1.0.5")
        XCTAssertTrue(draftParsed.skipped)
        XCTAssertNil(draftParsed.result)

        let preJson = Data("""
        {"tag_name":"v1.1.0","draft":false,"prerelease":true,"body":"Beta"}
        """.utf8)
        XCTAssertTrue(MacSparkleReleaseVerifier.parseReleaseJson(data: preJson, currentVersion: "1.0.5", includePrerelease: false).skipped)
        XCTAssertEqual(
            MacSparkleReleaseVerifier.parseReleaseJson(data: preJson, currentVersion: "1.0.5", includePrerelease: true).result?.latestVersion,
            "1.1.0"
        )

        let stableJson = Data("""
        {"tag_name":"v1.0.6","draft":false,"prerelease":false,"html_url":"https://github.com/akarsh-tiwari/Equiliser-pro/releases/tag/v1.0.6","body":"- Faster startup\\n- Bug fixes","assets":[{"name":"Equiliser-Pro-v1.0.6-macOS.dmg","browser_download_url":"https://github.com/akarsh-tiwari/Equiliser-pro/releases/download/v1.0.6/Equiliser-Pro-v1.0.6-macOS.dmg"}]}
        """.utf8)

        let outcome1 = await MacSparkleReleaseVerifier.checkLatestReleaseWithCache(
            currentVersion: "1.0.5",
            cache: MacUpdateCacheState(),
            nowTimestamp: 1000,
            throttleInterval: 0
        ) { _, _ in
            MacUpdateHttpResponse(statusCode: 200, body: stableJson, etag: "\"mac-etag-1\"")
        }
        XCTAssertTrue(outcome1.result.isUpdateAvailable)
        XCTAssertEqual(outcome1.updatedCache.etag, "\"mac-etag-1\"")

        var sentIfNoneMatch: String? = nil
        let outcome2 = await MacSparkleReleaseVerifier.checkLatestReleaseWithCache(
            currentVersion: "1.0.5",
            cache: outcome1.updatedCache,
            nowTimestamp: 1000 + MacSparkleReleaseVerifier.periodicIntervalSeconds + 60,
            throttleInterval: MacSparkleReleaseVerifier.periodicIntervalSeconds
        ) { _, headers in
            sentIfNoneMatch = headers["If-None-Match"]
            return MacUpdateHttpResponse(statusCode: 304, body: Data(), etag: "\"mac-etag-1\"")
        }
        XCTAssertEqual(sentIfNoneMatch, "\"mac-etag-1\"")
        XCTAssertTrue(outcome2.usedCache)
        XCTAssertEqual(outcome2.result.latestVersion, "1.0.6")

        var cache = outcome2.updatedCache
        XCTAssertTrue(MacSparkleReleaseVerifier.shouldNotifyForRelease(result: outcome2.result, cache: cache))
        MacSparkleReleaseVerifier.markReleaseNotified(version: "v1.0.6", cache: &cache)
        XCTAssertFalse(MacSparkleReleaseVerifier.shouldNotifyForRelease(result: outcome2.result, cache: cache))
        cache.lastNotifiedVersion = nil
        cache.notifyOnNewUpdates = false
        XCTAssertFalse(MacSparkleReleaseVerifier.shouldNotifyForRelease(result: outcome2.result, cache: cache))
    }
}
