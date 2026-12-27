import Accelerate
import CEquiliserAtomics
import Foundation
import os

/// Lock-free Single-Producer Single-Consumer (SPSC) audio ring buffer backed by C11 atomics.
/// Designed for Apple Silicon real-time CoreAudio IOProc callbacks: zero heap allocations,
/// zero locks, and zero Objective-C/ARC traffic on the audio thread.
public final class LockFreeSpscAudioRingBuffer: @unchecked Sendable {
    public let capacity: Int
    private let mask: Int
    private let storage: UnsafeMutablePointer<Float>
    private let writeCursor: UnsafeMutablePointer<EqAtomicUInt64>
    private let readCursor: UnsafeMutablePointer<EqAtomicUInt64>

    public init(capacityPowerOfTwo: Int = 1024) {
        let clamped = max(64, capacityPowerOfTwo)
        var pow2 = 64
        while pow2 < clamped && pow2 < (1 << 20) {
            pow2 <<= 1
        }
        self.capacity = pow2
        self.mask = pow2 - 1
        self.storage = UnsafeMutablePointer<Float>.allocate(capacity: pow2)
        self.storage.initialize(repeating: 0.0, count: pow2)
        self.writeCursor = UnsafeMutablePointer<EqAtomicUInt64>.allocate(capacity: 1)
        self.readCursor = UnsafeMutablePointer<EqAtomicUInt64>.allocate(capacity: 1)
        eq_atomic_u64_init(self.writeCursor, 0)
        eq_atomic_u64_init(self.readCursor, 0)
    }

    deinit {
        storage.deallocate()
        writeCursor.deallocate()
        readCursor.deallocate()
    }

    public func reset() {
        eq_atomic_u64_store_release(readCursor, 0)
        eq_atomic_u64_store_release(writeCursor, 0)
        storage.initialize(repeating: 0.0, count: capacity)
    }

    /// Producer-only (audio thread): writes one sample without locking or allocating.
    @inline(__always)
    public func push(sample: Float) {
        let w = eq_atomic_u64_load_relaxed(writeCursor)
        storage[Int(w) & mask] = sample
        eq_atomic_u64_store_release(writeCursor, w &+ 1)
    }

    /// Producer-only (audio thread): mixes stereo pointers to mono and appends into the ring.
    @inline(__always)
    public func pushMono(
        left: UnsafePointer<Float>,
        right: UnsafePointer<Float>,
        count: Int
    ) {
        guard count > 0 else { return }
        var w = eq_atomic_u64_load_relaxed(writeCursor)
        let localMask = mask
        for i in 0..<count {
            storage[Int(w) & localMask] = 0.5 * (left[i] + right[i])
            w &+= 1
        }
        eq_atomic_u64_store_release(writeCursor, w)
    }

    /// Consumer-only (background/UI thread): pops up to `maxCount` unread samples in FIFO order.
    public func pop(into destination: UnsafeMutablePointer<Float>, maxCount: Int) -> Int {
        guard maxCount > 0 else { return 0 }
        let w = eq_atomic_u64_load_acquire(writeCursor)
        var r = eq_atomic_u64_load_relaxed(readCursor)
        let availableTotal = w &- r
        if availableTotal == 0 { return 0 }

        // If producer lapped consumer, advance read cursor to the oldest valid window.
        let capU64 = UInt64(capacity)
        if availableTotal > capU64 {
            r = w &- capU64
        }

        let toRead = min(Int(w &- r), maxCount)
        let localMask = mask
        for i in 0..<toRead {
            destination[i] = storage[Int(r &+ UInt64(i)) & localMask]
        }
        eq_atomic_u64_store_release(readCursor, r &+ UInt64(toRead))
        return toRead
    }

    /// Consumer-only (UI/AI thread): copies the latest `count` samples chronologically without advancing readCursor.
    public func copyLatest(into destination: UnsafeMutablePointer<Float>, count: Int) {
        guard count > 0 else { return }
        let n = min(count, capacity)
        let w = eq_atomic_u64_load_acquire(writeCursor)
        let start = w &- UInt64(n)
        let localMask = mask
        for i in 0..<n {
            destination[i] = storage[Int(start &+ UInt64(i)) & localMask]
        }
    }

    public var totalSamplesWritten: UInt64 {
        eq_atomic_u64_load_acquire(writeCursor)
    }
}

/// Lock-free vDSP_rmsqv silence detector for 0 mW idle power on Apple Silicon.
/// Enters zero-copy bypass/sleep after audio remains below `-90 dBFS` for `~500 ms`
/// and wakes instantaneously (< 0.1 ms) on the very first non-silent buffer.
public final class SilenceGateStateMachine: @unchecked Sendable {
    public let thresholdDbfs: Double
    public let thresholdLinear: Float
    public let holdDurationSec: Double

    private let sleepingAtomic: UnsafeMutablePointer<EqAtomicUInt32>
    private let lastRmsBitsAtomic: UnsafeMutablePointer<EqAtomicUInt32>
    private let wakeTransitionsAtomic: UnsafeMutablePointer<EqAtomicUInt64>
    private let sleepTransitionsAtomic: UnsafeMutablePointer<EqAtomicUInt64>

    public private(set) var silentFrameCount: Int = 0

    public init(
        thresholdDbfs: Double = DspConstants.silenceGateThresholdDbfs,
        holdDurationSec: Double = DspConstants.silenceGateHoldSec
    ) {
        self.thresholdDbfs = thresholdDbfs
        self.thresholdLinear = powf(10.0, Float(thresholdDbfs) / 20.0)
        self.holdDurationSec = max(0.010, holdDurationSec)
        self.sleepingAtomic = UnsafeMutablePointer<EqAtomicUInt32>.allocate(capacity: 1)
        self.lastRmsBitsAtomic = UnsafeMutablePointer<EqAtomicUInt32>.allocate(capacity: 1)
        self.wakeTransitionsAtomic = UnsafeMutablePointer<EqAtomicUInt64>.allocate(capacity: 1)
        self.sleepTransitionsAtomic = UnsafeMutablePointer<EqAtomicUInt64>.allocate(capacity: 1)
        eq_atomic_u32_init(self.sleepingAtomic, 0)
        eq_atomic_u32_init(self.lastRmsBitsAtomic, 0)
        eq_atomic_u64_init(self.wakeTransitionsAtomic, 0)
        eq_atomic_u64_init(self.sleepTransitionsAtomic, 0)
    }

    deinit {
        sleepingAtomic.deallocate()
        lastRmsBitsAtomic.deallocate()
        wakeTransitionsAtomic.deallocate()
        sleepTransitionsAtomic.deallocate()
    }

    /// Lock-free atomic state readable from any thread (UI, telemetry, CoreAudio).
    public var isSleeping: Bool {
        eq_atomic_u32_load_acquire(sleepingAtomic) != 0
    }

    public var lastRmsLinear: Float {
        Float(bitPattern: eq_atomic_u32_load_acquire(lastRmsBitsAtomic))
    }

    public var lastRmsDbfs: Float {
        let rms = lastRmsLinear
        guard rms > 1e-7 else { return -140.0 }
        return 20.0 * log10f(rms)
    }

    public var wakeTransitionCount: UInt64 {
        eq_atomic_u64_load_acquire(wakeTransitionsAtomic)
    }

    public var sleepTransitionCount: UInt64 {
        eq_atomic_u64_load_acquire(sleepTransitionsAtomic)
    }

    public func reset() {
        silentFrameCount = 0
        eq_atomic_u32_store_release(sleepingAtomic, 0)
        eq_atomic_u32_store_release(lastRmsBitsAtomic, 0)
    }

    /// Evaluates a stereo audio buffer using SIMD `vDSP_rmsqv`.
    /// - Returns: `true` if DSP should actively process this buffer, `false` if in zero-copy bypass/sleep.
    @inline(__always)
    public func evaluate(
        left: UnsafePointer<Float>,
        right: UnsafePointer<Float>,
        frameCount: Int,
        sampleRate: Double
    ) -> Bool {
        guard frameCount > 0 else { return !isSleeping }
        var rmsL: Float = 0.0
        var rmsR: Float = 0.0
        let length = vDSP_Length(frameCount)
        vDSP_rmsqv(left, 1, &rmsL, length)
        vDSP_rmsqv(right, 1, &rmsR, length)
        let stereoRms = max(rmsL, rmsR)
        eq_atomic_u32_store_release(lastRmsBitsAtomic, stereoRms.bitPattern)

        if stereoRms >= thresholdLinear {
            silentFrameCount = 0
            if eq_atomic_u32_load_acquire(sleepingAtomic) != 0 {
                eq_atomic_u32_store_release(sleepingAtomic, 0)
                let wakes = eq_atomic_u64_load_relaxed(wakeTransitionsAtomic) &+ 1
                eq_atomic_u64_store_release(wakeTransitionsAtomic, wakes)
            }
            return true
        }

        let effectiveRate = max(sampleRate, 8000.0)
        let holdFrames = max(1, Int((effectiveRate * holdDurationSec).rounded()))
        if silentFrameCount < holdFrames {
            silentFrameCount += frameCount
        }
        if silentFrameCount >= holdFrames {
            if eq_atomic_u32_load_acquire(sleepingAtomic) == 0 {
                eq_atomic_u32_store_release(sleepingAtomic, 1)
                let sleeps = eq_atomic_u64_load_relaxed(sleepTransitionsAtomic) &+ 1
                eq_atomic_u64_store_release(sleepTransitionsAtomic, sleeps)
            }
            return false
        }
        return true
    }
}

/// Zero-allocation single-section biquad filter accelerated by Apple `vDSP_deq22`.
/// Maintains 2-sample input/output delay history across buffer boundaries with zero heap allocations.
public final class VDSPDeq22BiquadSection: @unchecked Sendable {
    public let maxFrames: Int
    private let inputBuf: UnsafeMutablePointer<Float>
    private let outputBuf: UnsafeMutablePointer<Float>
    private let coeffs: UnsafeMutablePointer<Float>

    public init(maxFrames: Int = 4096) {
        self.maxFrames = max(64, maxFrames)
        self.inputBuf = UnsafeMutablePointer<Float>.allocate(capacity: self.maxFrames + 2)
        self.outputBuf = UnsafeMutablePointer<Float>.allocate(capacity: self.maxFrames + 2)
        self.coeffs = UnsafeMutablePointer<Float>.allocate(capacity: 5)
        self.inputBuf.initialize(repeating: 0.0, count: self.maxFrames + 2)
        self.outputBuf.initialize(repeating: 0.0, count: self.maxFrames + 2)
        self.coeffs[0] = 1.0
        self.coeffs[1] = 0.0
        self.coeffs[2] = 0.0
        self.coeffs[3] = 0.0
        self.coeffs[4] = 0.0
    }

    deinit {
        inputBuf.deallocate()
        outputBuf.deallocate()
        coeffs.deallocate()
    }

    public func update(section: BiquadTransferMath.NormalizedSection) {
        coeffs[0] = Float(section.b0)
        coeffs[1] = Float(section.b1)
        coeffs[2] = Float(section.b2)
        coeffs[3] = Float(section.a1)
        coeffs[4] = Float(section.a2)
    }

    public func reset() {
        inputBuf[0] = 0.0
        inputBuf[1] = 0.0
        outputBuf[0] = 0.0
        outputBuf[1] = 0.0
    }

    /// Processes `count` samples in place using Accelerate `vDSP_deq22`.
    @inline(__always)
    public func processInPlace(_ samples: UnsafeMutablePointer<Float>, count: Int) {
        guard count > 0 else { return }
        var offset = 0
        while offset < count {
            let chunk = min(maxFrames, count - offset)
            let byteCount = chunk * MemoryLayout<Float>.size
            memcpy(inputBuf.advanced(by: 2), samples.advanced(by: offset), byteCount)
            vDSP_deq22(inputBuf, 1, coeffs, outputBuf, 1, vDSP_Length(chunk))
            memcpy(samples.advanced(by: offset), outputBuf.advanced(by: 2), byteCount)

            // Carry the last 2 input & output samples into indices [0..1] for seamless continuity.
            inputBuf[0] = inputBuf[chunk]
            inputBuf[1] = inputBuf[chunk + 1]
            outputBuf[0] = outputBuf[chunk]
            outputBuf[1] = outputBuf[chunk + 1]

            offset += chunk
        }
    }
}

/// Deterministic 50 ms route-switch debouncer for `kAudioHardwarePropertyDefaultOutputDevice`.
/// Collapses rapid wired-earphone plug/unplug and Bluetooth HFP/A2DP handoff bursts into a single
/// settled device rebind, preventing CoreAudio `-600` routing errors.
public final class RouteSwitchDebouncer: @unchecked Sendable {
    public let debounceSec: TimeInterval
    private let lockPtr: UnsafeMutablePointer<os_unfair_lock>
    private var lastCommittedUID: String?
    private var pendingUID: String?
    private var pendingTimestamp: TimeInterval = 0.0
    private var generation: UInt64 = 0

    public init(debounceSec: TimeInterval = DspConstants.routeSwitchDebounceSec) {
        self.debounceSec = max(0.0, debounceSec)
        self.lockPtr = UnsafeMutablePointer<os_unfair_lock>.allocate(capacity: 1)
        self.lockPtr.initialize(to: os_unfair_lock())
    }

    deinit {
        lockPtr.deallocate()
    }

    public func reset(committedUID: String? = nil) {
        os_unfair_lock_lock(lockPtr)
        lastCommittedUID = committedUID
        pendingUID = nil
        pendingTimestamp = 0.0
        generation &+= 1
        os_unfair_lock_unlock(lockPtr)
    }

    public var currentCommittedUID: String? {
        os_unfair_lock_lock(lockPtr)
        let uid = lastCommittedUID
        os_unfair_lock_unlock(lockPtr)
        return uid
    }

    public var currentPendingUID: String? {
        os_unfair_lock_lock(lockPtr)
        let uid = pendingUID
        os_unfair_lock_unlock(lockPtr)
        return uid
    }

    /// Records a newly observed hardware output UID and returns a monotonic generation token.
    @discardableResult
    public func recordEvent(deviceUID: String, at timestamp: TimeInterval) -> UInt64 {
        os_unfair_lock_lock(lockPtr)
        generation &+= 1
        let token = generation
        pendingUID = deviceUID
        pendingTimestamp = timestamp
        os_unfair_lock_unlock(lockPtr)
        return token
    }

    /// Returns the settled device UID if `generation` is still the latest event and at least
    /// `debounceSec` (50 ms) has elapsed since it arrived; otherwise returns `nil`.
    public func consumeIfSettled(
        generation token: UInt64,
        at timestamp: TimeInterval,
        force: Bool = false
    ) -> String? {
        os_unfair_lock_lock(lockPtr)
        defer { os_unfair_lock_unlock(lockPtr) }

        guard token == generation, let candidate = pendingUID else {
            return nil
        }
        guard (timestamp - pendingTimestamp) + 1e-6 >= debounceSec else {
            return nil
        }

        pendingUID = nil
        if !force && candidate == lastCommittedUID {
            return nil
        }
        lastCommittedUID = candidate
        return candidate
    }
}
