import AVFoundation
import Combine
import Foundation
import os

/// Thread-safe, bounded PCM sample accumulator for opt-in 5-second acoustic calibration sweeps.
/// Strictly RAM-only: buffers are released immediately after analysis and never written to disk.
private final class MacCalibrationPcmCaptureBox: @unchecked Sendable {
    private let lock: UnsafeMutablePointer<os_unfair_lock>
    private var samples: [Float] = []
    private let maxSamples: Int

    init(maxSamples: Int) {
        self.maxSamples = max(1, maxSamples)
        self.lock = UnsafeMutablePointer<os_unfair_lock>.allocate(capacity: 1)
        self.lock.initialize(to: os_unfair_lock())
        self.samples.reserveCapacity(min(maxSamples, 262_144))
    }

    deinit {
        lock.deallocate()
    }

    func append(pointer: UnsafePointer<Float>, count: Int) {
        guard count > 0 else { return }
        os_unfair_lock_lock(lock)
        let remaining = maxSamples - samples.count
        if remaining > 0 {
            let take = min(remaining, count)
            for i in 0..<take {
                samples.append(pointer[i])
            }
        }
        os_unfair_lock_unlock(lock)
    }

    func drain() -> [Float] {
        os_unfair_lock_lock(lock)
        let copy = samples
        samples.removeAll(keepingCapacity: false)
        os_unfair_lock_unlock(lock)
        return copy
    }
}

/// Isolated macOS audio runner for:
/// 1. Interactive 60-second L/R pure-tone Audiogram playback (opposite channel strictly muted).
/// 2. Headphone & Speaker Diagnostic Suite real audio playback (20-20k Sweep, L/R/180 deg Phase, Bass Rattle, Noise).
/// 3. Strictly opt-in 5-second Mic-Assisted Speaker / Room / Ear-Seal Calibration (isolated from CoreAudioSystemEngine).
@MainActor
public final class MacCalibrationAudioRunner: ObservableObject {

    @Published public var isPlayingDiagnostic: Bool = false
    @Published public var activeDiagnosticLabel: String = "Idle"

    // 60-Second L/R Audiogram Wizard State (12 steps: Left 250..8k, then Right 250..8k)
    @Published public var isAudiogramActive: Bool = false
    @Published public var audiogramStepIndex: Int = 0
    @Published public var audiogramCurrentLevelDbHl: Double = 15.0
    @Published public var audiogramStatus: String = "Ready (12 steps • ~60s)"
    public private(set) var leftAudiogram6: [Double] = Array(repeating: 10.0, count: 6)
    public private(set) var rightAudiogram6: [Double] = Array(repeating: 10.0, count: 6)

    // Opt-In 5-Second Mic-Assisted Acoustic Calibration State
    @Published public var calibrationMode: MacAcousticCalibrationMode = .speakerResonance
    @Published public var isCalibrating: Bool = false
    @Published public var calibrationProgress: Double = 0.0
    @Published public var calibrationStatus: String = "Opt-in 5s Sweep Ready (Mic off until started)"
    @Published public var lastCalibrationResult: MacAcousticCalibrationResult? = nil

    private let playbackEngine = AVAudioEngine()
    private let playerNode = AVAudioPlayerNode()
    private var isPlaybackGraphReady = false

    private var calibrationEngine: AVAudioEngine?
    private var calibrationTask: Task<Void, Never>?

    public init() {
        setupPlaybackGraph()
    }

    private func setupPlaybackGraph() {
        guard !isPlaybackGraphReady else { return }
        playbackEngine.attach(playerNode)
        playbackEngine.connect(playerNode, to: playbackEngine.mainMixerNode, format: nil)
        isPlaybackGraphReady = true
    }

    public var audiogramTotalSteps: Int { 12 }

    public var audiogramCurrentEarLabel: String {
        audiogramStepIndex < 6 ? "Left Ear" : "Right Ear"
    }

    public var audiogramCurrentFreqHz: Double {
        let idx = audiogramStepIndex % 6
        return MacHearingProfile.audiogramTestFrequenciesHz[idx]
    }

    // MARK: - 1. 60-Second L/R Pure-Tone Audiogram Wizard

    public func startAudiogramWizard() {
        stopPlayback()
        isAudiogramActive = true
        audiogramStepIndex = 0
        leftAudiogram6 = Array(repeating: 10.0, count: 6)
        rightAudiogram6 = Array(repeating: 10.0, count: 6)
        audiogramCurrentLevelDbHl = 15.0
        audiogramStatus = "Step 1/12 • Left Ear • 250 Hz"
        playCurrentAudiogramTone()
    }

    public func playCurrentAudiogramTone() {
        guard isAudiogramActive else { return }
        let isLeft = audiogramStepIndex < 6
        let freq = audiogramCurrentFreqHz
        let sr = 48000.0
        let duration = 1.6
        let frames = Int(sr * duration)
        // Map 0..65 dB HL to safe headphone playback linear amplitude (0.002 .. 0.35)
        let dbFs = -54.0 + (min(max(audiogramCurrentLevelDbHl, 0.0), 65.0) / 65.0) * 44.0
        let amp = pow(10.0, dbFs / 20.0)
        var left = [Float](repeating: 0.0, count: frames)
        var right = [Float](repeating: 0.0, count: frames)
        let fade = Int(sr * 0.04)
        for i in 0..<frames {
            var env = 1.0
            if i < fade {
                env = Double(i) / Double(max(1, fade))
            } else if i > frames - fade {
                env = Double(frames - i) / Double(max(1, fade))
            }
            let sample = Float(sin(2.0 * Double.pi * freq * Double(i) / sr) * amp * env)
            if isLeft {
                left[i] = sample
            } else {
                right[i] = sample
            }
        }
        playStereoSamples(
            left: left,
            right: right,
            sampleRate: sr,
            label: "Audiogram \(audiogramCurrentEarLabel) \(Int(freq)) Hz (\(Int(audiogramCurrentLevelDbHl)) dB HL)"
        )
    }

    public func confirmAudiogramStep(compensationStrength: Double = 0.45) -> MacHearingProfile? {
        guard isAudiogramActive else { return nil }
        let bandIdx = audiogramStepIndex % 6
        let clamped = min(max(audiogramCurrentLevelDbHl, 0.0), 65.0)
        if audiogramStepIndex < 6 {
            leftAudiogram6[bandIdx] = clamped
        } else {
            rightAudiogram6[bandIdx] = clamped
        }

        if audiogramStepIndex + 1 >= audiogramTotalSteps {
            stopPlayback()
            isAudiogramActive = false
            let profile = MacHearingProfile.from6BandThresholds(
                left6DbHl: leftAudiogram6,
                right6DbHl: rightAudiogram6,
                compensationStrength: compensationStrength
            )
            audiogramStatus = "Completed 12/12 • Personalized L/R Hearing Profile Applied"
            return profile
        }

        audiogramStepIndex += 1
        audiogramStatus = "Step \(audiogramStepIndex + 1)/12 • \(audiogramCurrentEarLabel) • \(Int(audiogramCurrentFreqHz)) Hz"
        playCurrentAudiogramTone()
        return nil
    }

    public func cancelAudiogram() {
        isAudiogramActive = false
        stopPlayback()
        audiogramStatus = "Audiogram cancelled"
    }

    // MARK: - 2. Headphone & Speaker Diagnostic Suite Real Audio Playback

    public func playLogSineSweep() {
        let sr = 48000.0
        let sweep = MacAcousticSweepAnalyzer.generateLogSineSweep(
            durationSec: 4.0,
            startHz: 20.0,
            endHz: 20000.0,
            sampleRate: sr,
            amplitude: 0.24
        )
        playStereoSamples(left: sweep, right: sweep, sampleRate: sr, label: "20 Hz – 20 kHz Log Sweep")
    }

    public func playPhaseCheck(_ mode: MacPhaseCheckMode) {
        let sr = 48000.0
        let pair = MacAudioDiagnosticSynthesizer.synthesizePhaseCheck(
            mode: mode,
            freqHz: 440.0,
            durationSec: 2.0,
            sampleRate: sr
        )
        playStereoSamples(left: pair.left, right: pair.right, sampleRate: sr, label: "Phase Check: \(mode.rawValue)")
    }

    public func playBassRattle(freqHz: Double) {
        let sr = 48000.0
        let mono = MacAudioDiagnosticSynthesizer.synthesizeBassRattleTone(
            freqHz: freqHz,
            durationSec: 2.5,
            sampleRate: sr
        )
        playStereoSamples(left: mono, right: mono, sampleRate: sr, label: "Bass Rattle \(Int(freqHz)) Hz")
    }

    public func playDiagnosticNoise(_ color: MacDiagnosticNoiseColor) {
        let sr = 48000.0
        let mono = MacAudioDiagnosticSynthesizer.synthesizeNoise(
            color: color,
            frameCount: Int(sr * 3.0)
        )
        playStereoSamples(left: mono, right: mono, sampleRate: sr, label: "\(color.rawValue) Noise")
    }

    public func stopPlayback() {
        if playerNode.isPlaying {
            playerNode.stop()
        }
        if playbackEngine.isRunning {
            playbackEngine.pause()
        }
        isPlayingDiagnostic = false
        activeDiagnosticLabel = "Idle"
    }

    private func playStereoSamples(left: [Float], right: [Float], sampleRate: Double, label: String) {
        stopPlayback()
        let count = min(left.count, right.count)
        guard count > 0,
              let format = AVAudioFormat(standardFormatWithSampleRate: sampleRate, channels: 2),
              let buffer = AVAudioPCMBuffer(pcmFormat: format, frameCapacity: AVAudioFrameCount(count)),
              let ch = buffer.floatChannelData else {
            return
        }
        buffer.frameLength = AVAudioFrameCount(count)
        let lDst = ch[0]
        let rDst = ch[1]
        for i in 0..<count {
            lDst[i] = left[i]
            rDst[i] = right[i]
        }

        do {
            if !playbackEngine.isRunning {
                try playbackEngine.start()
            }
            isPlayingDiagnostic = true
            activeDiagnosticLabel = label
            playerNode.scheduleBuffer(buffer, at: nil, options: .interrupts) { [weak self] in
                Task { @MainActor [weak self] in
                    guard let self else { return }
                    if self.activeDiagnosticLabel == label {
                        self.isPlayingDiagnostic = false
                        self.activeDiagnosticLabel = "Idle"
                    }
                }
            }
            playerNode.play()
        } catch {
            isPlayingDiagnostic = false
            activeDiagnosticLabel = "Audio error: \(error.localizedDescription)"
        }
    }

    // MARK: - 3. Strictly Opt-In 5-Second Mic-Assisted Calibration

    public func startOptInMicCalibration(mode: MacAcousticCalibrationMode) {
        cancelMicCalibration()
        stopPlayback()
        calibrationMode = mode
        isCalibrating = true
        calibrationProgress = 0.0
        calibrationStatus = "Requesting opt-in microphone permission..."

        calibrationTask = Task { @MainActor [weak self] in
            guard let self else { return }
            let granted = await self.requestOptInMicrophonePermission()
            guard !Task.isCancelled else { return }
            guard granted else {
                self.isCalibrating = false
                self.calibrationProgress = 0.0
                self.calibrationStatus = "Microphone access denied — calibration cancelled (core playback unaffected)"
                return
            }

            let tempEngine = AVAudioEngine()
            let sweepPlayer = AVAudioPlayerNode()
            tempEngine.attach(sweepPlayer)
            tempEngine.connect(sweepPlayer, to: tempEngine.mainMixerNode, format: nil)

            let inputNode = tempEngine.inputNode
            let inputFormat = inputNode.outputFormat(forBus: 0)
            guard inputFormat.channelCount > 0 && inputFormat.sampleRate > 8000.0 else {
                self.isCalibrating = false
                self.calibrationProgress = 0.0
                self.calibrationStatus = "No active microphone input available for calibration"
                return
            }
            let captureSr = inputFormat.sampleRate
            let captureBox = MacCalibrationPcmCaptureBox(maxSamples: Int(captureSr * 5.5))

            inputNode.installTap(onBus: 0, bufferSize: 1024, format: inputFormat) { buffer, _ in
                guard let ptr = buffer.floatChannelData?[0] else { return }
                captureBox.append(pointer: ptr, count: Int(buffer.frameLength))
            }

            let sweepSr = 48000.0
            let sweepMono = MacAcousticSweepAnalyzer.generateLogSineSweep(
                durationSec: 5.0,
                startHz: 20.0,
                endHz: 18000.0,
                sampleRate: sweepSr,
                amplitude: 0.25
            )
            guard let playFormat = AVAudioFormat(standardFormatWithSampleRate: sweepSr, channels: 2),
                  let playBuf = AVAudioPCMBuffer(pcmFormat: playFormat, frameCapacity: AVAudioFrameCount(sweepMono.count)),
                  let playCh = playBuf.floatChannelData else {
                inputNode.removeTap(onBus: 0)
                self.isCalibrating = false
                self.calibrationStatus = "Failed to allocate sweep buffer"
                return
            }
            playBuf.frameLength = AVAudioFrameCount(sweepMono.count)
            for i in 0..<sweepMono.count {
                playCh[0][i] = sweepMono[i]
                playCh[1][i] = sweepMono[i]
            }

            self.calibrationEngine = tempEngine
            do {
                try tempEngine.start()
                sweepPlayer.scheduleBuffer(playBuf, at: nil, options: .interrupts, completionHandler: nil)
                sweepPlayer.play()
                self.calibrationStatus = "Running 5s \(mode.rawValue) acoustic sweep..."

                for tick in 1...50 {
                    try await Task.sleep(nanoseconds: 100_000_000)
                    guard !Task.isCancelled else { break }
                    self.calibrationProgress = Double(tick) / 50.0
                }
            } catch {
                self.calibrationStatus = "Calibration failed: \(error.localizedDescription)"
            }

            sweepPlayer.stop()
            inputNode.removeTap(onBus: 0)
            tempEngine.stop()
            self.calibrationEngine = nil

            if Task.isCancelled {
                self.isCalibrating = false
                self.calibrationProgress = 0.0
                self.calibrationStatus = "Calibration cancelled (mic released)"
                return
            }

            let captured = captureBox.drain()
            guard captured.count >= 1024 else {
                self.isCalibrating = false
                self.calibrationProgress = 0.0
                self.calibrationStatus = "Insufficient microphone signal captured — please check mic input and retry"
                return
            }
            let result = MacAcousticSweepAnalyzer.analyzeCapturedSweep(
                pcm: captured,
                sampleRate: captureSr,
                mode: mode
            )
            self.lastCalibrationResult = result
            self.isCalibrating = false
            self.calibrationProgress = 1.0
            self.calibrationStatus = result.summary
        }
    }

    public func cancelMicCalibration() {
        calibrationTask?.cancel()
        calibrationTask = nil
        if let engine = calibrationEngine {
            engine.inputNode.removeTap(onBus: 0)
            engine.stop()
            calibrationEngine = nil
        }
        isCalibrating = false
        calibrationProgress = 0.0
    }

    private func requestOptInMicrophonePermission() async -> Bool {
        switch AVCaptureDevice.authorizationStatus(for: .audio) {
        case .authorized:
            return true
        case .notDetermined:
            return await AVCaptureDevice.requestAccess(for: .audio)
        case .denied, .restricted:
            return false
        @unknown default:
            return false
        }
    }
}
