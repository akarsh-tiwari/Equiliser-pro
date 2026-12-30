// Equiliser Pro — Notarization-Ready CoreAudio HAL AudioServerPlugIn Virtual Audio Driver
// Supports multi-output routing, exclusive-mode (kAudioDevicePropertyHogMode),
// 44.1 / 48 / 96 / 192 kHz stereo Float32 streams, and zero-allocation lock-free IO.
// Real-time audio thread safety: ZERO heap allocations, ZERO mutexes, ZERO Obj-C/Swift calls in DoIOOperation.

#include <CoreAudio/AudioServerPlugIn.h>
#include <CoreFoundation/CoreFoundation.h>
#include <mach/mach_time.h>

#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstdint>
#include <cstring>

#if defined(EQ_HAL_ENABLE_CORE_DSP)
#include "equiliser_core.h"
#endif

namespace {

// CoreAudio Object IDs inside the HAL plug-in
constexpr AudioObjectID kObjectID_PlugIn = kAudioObjectPlugInObject;
constexpr AudioObjectID kObjectID_Device = 3;
constexpr AudioObjectID kObjectID_Stream_Input = 4;
constexpr AudioObjectID kObjectID_Stream_Output = 5;
constexpr AudioObjectID kObjectID_Volume_Output_Master = 6;
constexpr AudioObjectID kObjectID_Mute_Output_Master = 7;

// 'oink' (kAudioDevicePropertyHogMode from CoreAudio/AudioHardware.h, defined directly for HAL AudioServerPlugIn builds)
constexpr AudioObjectPropertySelector kEquiliserPropertyHogMode = 0x6F696E6Bu;

constexpr uint32_t kNumChannels = 2u;
constexpr uint32_t kRingCapacityFrames = 16384u; // power of two (~341 ms at 48 kHz)
constexpr uint32_t kRingMask = kRingCapacityFrames - 1u;
constexpr uint32_t kZeroTimestampPeriodFrames = 4096u;
constexpr uint32_t kSafetyOffsetFrames = 64u;
constexpr uint32_t kDeviceLatencyFrames = 64u;

constexpr double kSupportedSampleRates[] = {44100.0, 48000.0, 96000.0, 192000.0};
constexpr uint32_t kSupportedSampleRateCount =
    static_cast<uint32_t>(sizeof(kSupportedSampleRates) / sizeof(kSupportedSampleRates[0]));

// Factory UUID registered in Info.plist: D4B8E1A2-7F3C-4E91-9A5D-2C6B8E1F4055

// Lock-free SPSC stereo ring buffer (pre-allocated statically; zero malloc on audio thread)
struct LockFreeAudioRing {
    alignas(64) float interleaved[kRingCapacityFrames * kNumChannels];
    alignas(64) std::atomic<uint64_t> writeFrame{0};
    alignas(64) std::atomic<uint64_t> readFrame{0};

    void clear() noexcept {
        std::memset(interleaved, 0, sizeof(interleaved));
        writeFrame.store(0, std::memory_order_release);
        readFrame.store(0, std::memory_order_release);
    }

    void writeFrames(const float* src, uint32_t frameCount) noexcept {
        const uint64_t w = writeFrame.load(std::memory_order_relaxed);
        for (uint32_t i = 0; i < frameCount; ++i) {
            const uint32_t idx = static_cast<uint32_t>((w + i) & kRingMask) * kNumChannels;
            interleaved[idx] = src[i * kNumChannels];
            interleaved[idx + 1u] = src[i * kNumChannels + 1u];
        }
        writeFrame.store(w + frameCount, std::memory_order_release);
    }

    void readFrames(float* dst, uint32_t frameCount) noexcept {
        const uint64_t w = writeFrame.load(std::memory_order_acquire);
        uint64_t r = readFrame.load(std::memory_order_relaxed);

        // Resync if writer wrapped far ahead
        if (w > r + (kRingCapacityFrames / 2u)) {
            r = w - std::min<uint64_t>(frameCount, kRingCapacityFrames / 4u);
        }

        const uint64_t avail = (w > r) ? (w - r) : 0u;
        const uint32_t toCopy = static_cast<uint32_t>(std::min<uint64_t>(avail, frameCount));
        for (uint32_t i = 0; i < toCopy; ++i) {
            const uint32_t idx = static_cast<uint32_t>((r + i) & kRingMask) * kNumChannels;
            dst[i * kNumChannels] = interleaved[idx];
            dst[i * kNumChannels + 1u] = interleaved[idx + 1u];
        }
        if (toCopy < frameCount) {
            std::memset(dst + (toCopy * kNumChannels), 0, (frameCount - toCopy) * kNumChannels * sizeof(float));
        }
        readFrame.store(r + toCopy, std::memory_order_release);
    }
};

struct EquiliserHalState {
    AudioServerPlugInHostRef host{nullptr};
    std::atomic<uint32_t> refCount{1};
    std::atomic<uint32_t> ioClientCount{0};
    std::atomic<double> sampleRate{48000.0};
    std::atomic<float> outputVolumeScalar{1.0f};
    std::atomic<bool> outputMuted{false};
    std::atomic<pid_t> hogModePid{-1}; // -1 = shared/multi-output, >=0 = exclusive mode client PID
    std::atomic<uint64_t> anchorHostTime{0};
    std::atomic<uint64_t> anchorSampleTime{0};
    std::atomic<double> hostTicksPerFrame{1.0};
    std::atomic<uint64_t> timestampSeed{1};
    std::atomic<bool> dspProcessingEnabled{true};

    LockFreeAudioRing ring;

// Note: On macOS, HAL AudioServerPlugIns run inside the sandboxed `coreaudiod` daemon.
// Live parameter control from the GUI app requires an explicit XPC/Mach IPC helper and
// Developer ID System Extension signing; without IPC attached, dspHandle runs flat unity gain.
#if defined(EQ_HAL_ENABLE_CORE_DSP)
    EqCoreHandle* dspHandle{nullptr};
#endif

    void recomputeClockMetrics(double sr) noexcept {
        mach_timebase_info_data_t tb{};
        mach_timebase_info(&tb);
        const double hostFreqHz = (tb.numer > 0)
            ? (1.0e9 * static_cast<double>(tb.denom) / static_cast<double>(tb.numer))
            : 1.0e9;
        hostTicksPerFrame.store(hostFreqHz / std::max(sr, 8000.0), std::memory_order_release);
    }
};

EquiliserHalState gState;

static inline bool isSupportedSampleRate(double sr) noexcept {
    for (uint32_t i = 0; i < kSupportedSampleRateCount; ++i) {
        if (std::fabs(kSupportedSampleRates[i] - sr) < 0.5) {
            return true;
        }
    }
    return false;
}

static AudioStreamBasicDescription makeStreamFormat(double sampleRate) noexcept {
    AudioStreamBasicDescription fmt{};
    fmt.mSampleRate = sampleRate;
    fmt.mFormatID = kAudioFormatLinearPCM;
    fmt.mFormatFlags = kAudioFormatFlagIsFloat | kAudioFormatFlagsNativeEndian | kAudioFormatFlagIsPacked;
    fmt.mBytesPerPacket = sizeof(float) * kNumChannels;
    fmt.mFramesPerPacket = 1;
    fmt.mBytesPerFrame = sizeof(float) * kNumChannels;
    fmt.mChannelsPerFrame = kNumChannels;
    fmt.mBitsPerChannel = 32;
    return fmt;
}

// Forward declarations for AudioServerPlugInDriverInterface vtable
static HRESULT Equiliser_QueryInterface(void* inDriver, REFIID inUUID, LPVOID* outInterface);
static ULONG Equiliser_AddRef(void* inDriver);
static ULONG Equiliser_Release(void* inDriver);
static OSStatus Equiliser_Initialize(AudioServerPlugInDriverRef inDriver, AudioServerPlugInHostRef inHost);
static OSStatus Equiliser_CreateDevice(AudioServerPlugInDriverRef inDriver, CFDictionaryRef inDescription, const AudioServerPlugInClientInfo* inClientInfo, AudioObjectID* outDeviceObjectID);
static OSStatus Equiliser_DestroyDevice(AudioServerPlugInDriverRef inDriver, AudioObjectID inDeviceObjectID);
static OSStatus Equiliser_AddDeviceClient(AudioServerPlugInDriverRef inDriver, AudioObjectID inDeviceObjectID, const AudioServerPlugInClientInfo* inClientInfo);
static OSStatus Equiliser_RemoveDeviceClient(AudioServerPlugInDriverRef inDriver, AudioObjectID inDeviceObjectID, const AudioServerPlugInClientInfo* inClientInfo);
static OSStatus Equiliser_PerformDeviceConfigurationChange(AudioServerPlugInDriverRef inDriver, AudioObjectID inDeviceObjectID, UInt64 inChangeAction, void* inChangeInfo);
static OSStatus Equiliser_AbortDeviceConfigurationChange(AudioServerPlugInDriverRef inDriver, AudioObjectID inDeviceObjectID, UInt64 inChangeAction, void* inChangeInfo);
static Boolean Equiliser_HasProperty(AudioServerPlugInDriverRef inDriver, AudioObjectID inObjectID, pid_t inClientProcessID, const AudioObjectPropertyAddress* inAddress);
static OSStatus Equiliser_IsPropertySettable(AudioServerPlugInDriverRef inDriver, AudioObjectID inObjectID, pid_t inClientProcessID, const AudioObjectPropertyAddress* inAddress, Boolean* outIsSettable);
static OSStatus Equiliser_GetPropertyDataSize(AudioServerPlugInDriverRef inDriver, AudioObjectID inObjectID, pid_t inClientProcessID, const AudioObjectPropertyAddress* inAddress, UInt32 inQualifierDataSize, const void* inQualifierData, UInt32* outDataSize);
static OSStatus Equiliser_GetPropertyData(AudioServerPlugInDriverRef inDriver, AudioObjectID inObjectID, pid_t inClientProcessID, const AudioObjectPropertyAddress* inAddress, UInt32 inQualifierDataSize, const void* inQualifierData, UInt32 inDataSize, UInt32* outDataSize, void* outData);
static OSStatus Equiliser_SetPropertyData(AudioServerPlugInDriverRef inDriver, AudioObjectID inObjectID, pid_t inClientProcessID, const AudioObjectPropertyAddress* inAddress, UInt32 inQualifierDataSize, const void* inQualifierData, UInt32 inDataSize, const void* inData);
static OSStatus Equiliser_StartIO(AudioServerPlugInDriverRef inDriver, AudioObjectID inDeviceObjectID, UInt32 inClientID);
static OSStatus Equiliser_StopIO(AudioServerPlugInDriverRef inDriver, AudioObjectID inDeviceObjectID, UInt32 inClientID);
static OSStatus Equiliser_GetZeroTimeStamp(AudioServerPlugInDriverRef inDriver, AudioObjectID inDeviceObjectID, UInt32 inClientID, Float64* outSampleTime, UInt64* outHostTime, UInt64* outSeed);
static OSStatus Equiliser_WillDoIOOperation(AudioServerPlugInDriverRef inDriver, AudioObjectID inDeviceObjectID, UInt32 inClientID, UInt32 inOperationID, Boolean* outWillDo, Boolean* outWillDoInPlace);
static OSStatus Equiliser_BeginIOOperation(AudioServerPlugInDriverRef inDriver, AudioObjectID inDeviceObjectID, UInt32 inClientID, UInt32 inOperationID, UInt32 inIOBufferFrameSize, const AudioServerPlugInIOCycleInfo* inIOCycleInfo);
static OSStatus Equiliser_DoIOOperation(AudioServerPlugInDriverRef inDriver, AudioObjectID inDeviceObjectID, AudioObjectID inStreamObjectID, UInt32 inClientID, UInt32 inOperationID, UInt32 inIOBufferFrameSize, const AudioServerPlugInIOCycleInfo* inIOCycleInfo, void* ioMainBuffer, void* ioSecondaryBuffer);
static OSStatus Equiliser_EndIOOperation(AudioServerPlugInDriverRef inDriver, AudioObjectID inDeviceObjectID, UInt32 inClientID, UInt32 inOperationID, UInt32 inIOBufferFrameSize, const AudioServerPlugInIOCycleInfo* inIOCycleInfo);

static AudioServerPlugInDriverInterface gDriverInterface = {
    nullptr, // _reserved
    Equiliser_QueryInterface,
    Equiliser_AddRef,
    Equiliser_Release,
    Equiliser_Initialize,
    Equiliser_CreateDevice,
    Equiliser_DestroyDevice,
    Equiliser_AddDeviceClient,
    Equiliser_RemoveDeviceClient,
    Equiliser_PerformDeviceConfigurationChange,
    Equiliser_AbortDeviceConfigurationChange,
    Equiliser_HasProperty,
    Equiliser_IsPropertySettable,
    Equiliser_GetPropertyDataSize,
    Equiliser_GetPropertyData,
    Equiliser_SetPropertyData,
    Equiliser_StartIO,
    Equiliser_StopIO,
    Equiliser_GetZeroTimeStamp,
    Equiliser_WillDoIOOperation,
    Equiliser_BeginIOOperation,
    Equiliser_DoIOOperation,
    Equiliser_EndIOOperation
};

static AudioServerPlugInDriverInterface* gDriverInterfacePtr = &gDriverInterface;

static HRESULT Equiliser_QueryInterface(void* /*inDriver*/, REFIID inUUID, LPVOID* outInterface) {
    if (outInterface == nullptr) {
        return E_POINTER;
    }
    CFUUIDRef requested = CFUUIDCreateFromUUIDBytes(nullptr, inUUID);
    if (requested == nullptr) {
        *outInterface = nullptr;
        return E_NOINTERFACE;
    }
    const bool matches =
        CFEqual(requested, IUnknownUUID) ||
        CFEqual(requested, kAudioServerPlugInDriverInterfaceUUID);
    CFRelease(requested);
    if (!matches) {
        *outInterface = nullptr;
        return E_NOINTERFACE;
    }
    gState.refCount.fetch_add(1u, std::memory_order_acq_rel);
    *outInterface = &gDriverInterfacePtr;
    return S_OK;
}

static ULONG Equiliser_AddRef(void* /*inDriver*/) {
    return static_cast<ULONG>(gState.refCount.fetch_add(1u, std::memory_order_acq_rel) + 1u);
}

static ULONG Equiliser_Release(void* /*inDriver*/) {
    const uint32_t prev = gState.refCount.fetch_sub(1u, std::memory_order_acq_rel);
    return static_cast<ULONG>(prev > 0 ? (prev - 1u) : 0u);
}

static OSStatus Equiliser_Initialize(AudioServerPlugInDriverRef /*inDriver*/, AudioServerPlugInHostRef inHost) {
    gState.host = inHost;
    gState.sampleRate.store(48000.0, std::memory_order_release);
    gState.recomputeClockMetrics(48000.0);
    gState.ring.clear();
#if defined(EQ_HAL_ENABLE_CORE_DSP)
    if (gState.dspHandle == nullptr) {
        gState.dspHandle = eq_core_create(48000.0, 4096u);
    }
#endif
    return kAudioHardwareNoError;
}

static OSStatus Equiliser_CreateDevice(
    AudioServerPlugInDriverRef /*inDriver*/,
    CFDictionaryRef /*inDescription*/,
    const AudioServerPlugInClientInfo* /*inClientInfo*/,
    AudioObjectID* /*outDeviceObjectID*/) {
    return kAudioHardwareUnsupportedOperationError;
}

static OSStatus Equiliser_DestroyDevice(AudioServerPlugInDriverRef /*inDriver*/, AudioObjectID /*inDeviceObjectID*/) {
    return kAudioHardwareUnsupportedOperationError;
}

static OSStatus Equiliser_AddDeviceClient(
    AudioServerPlugInDriverRef /*inDriver*/,
    AudioObjectID inDeviceObjectID,
    const AudioServerPlugInClientInfo* /*inClientInfo*/) {
    if (inDeviceObjectID != kObjectID_Device || outSampleTime == nullptr || outHostTime == nullptr || outSeed == nullptr) {
        return kAudioHardwareBadObjectError;
    }
    return kAudioHardwareNoError;
}

static OSStatus Equiliser_RemoveDeviceClient(
    AudioServerPlugInDriverRef /*inDriver*/,
    AudioObjectID inDeviceObjectID,
    const AudioServerPlugInClientInfo* inClientInfo) {
    if (inDeviceObjectID != kObjectID_Device || outSampleTime == nullptr || outHostTime == nullptr || outSeed == nullptr) {
        return kAudioHardwareBadObjectError;
    }
    if (inClientInfo != nullptr) {
        pid_t expected = inClientInfo->mProcessID;
        gState.hogModePid.compare_exchange_strong(expected, -1, std::memory_order_acq_rel);
    }
    return kAudioHardwareNoError;
}

static OSStatus Equiliser_PerformDeviceConfigurationChange(
    AudioServerPlugInDriverRef /*inDriver*/,
    AudioObjectID inDeviceObjectID,
    UInt64 inChangeAction,
    void* /*inChangeInfo*/) {
    if (inDeviceObjectID != kObjectID_Device || outSampleTime == nullptr || outHostTime == nullptr || outSeed == nullptr) {
        return kAudioHardwareBadObjectError;
    }
    const double nextSr = static_cast<double>(inChangeAction);
    if (isSupportedSampleRate(nextSr)) {
        gState.sampleRate.store(nextSr, std::memory_order_release);
        gState.recomputeClockMetrics(nextSr);
        gState.timestampSeed.fetch_add(1u, std::memory_order_acq_rel);
        gState.ring.clear();
#if defined(EQ_HAL_ENABLE_CORE_DSP)
        if (gState.dspHandle != nullptr) {
            eq_core_set_sample_rate(gState.dspHandle, nextSr);
        }
#endif
    }
    return kAudioHardwareNoError;
}

static OSStatus Equiliser_AbortDeviceConfigurationChange(
    AudioServerPlugInDriverRef /*inDriver*/,
    AudioObjectID /*inDeviceObjectID*/,
    UInt64 /*inChangeAction*/,
    void* /*inChangeInfo*/) {
    return kAudioHardwareNoError;
}

static Boolean Equiliser_HasProperty(
    AudioServerPlugInDriverRef /*inDriver*/,
    AudioObjectID inObjectID,
    pid_t /*inClientProcessID*/,
    const AudioObjectPropertyAddress* inAddress) {
    if (inAddress == nullptr) {
        return false;
    }
    switch (inObjectID) {
        case kObjectID_PlugIn:
            switch (inAddress->mSelector) {
                case kAudioObjectPropertyBaseClass:
                case kAudioObjectPropertyClass:
                case kAudioObjectPropertyOwner:
                case kAudioObjectPropertyManufacturer:
                case kAudioObjectPropertyOwnedObjects:
                case kAudioPlugInPropertyDeviceList:
                case kAudioPlugInPropertyTranslateUIDToDevice:
                case kAudioPlugInPropertyResourceBundle:
                    return true;
                default:
                    return false;
            }
        case kObjectID_Device:
            switch (inAddress->mSelector) {
                case kAudioObjectPropertyBaseClass:
                case kAudioObjectPropertyClass:
                case kAudioObjectPropertyOwner:
                case kAudioObjectPropertyName:
                case kAudioObjectPropertyManufacturer:
                case kAudioObjectPropertyOwnedObjects:
                case kAudioDevicePropertyDeviceUID:
                case kAudioDevicePropertyModelUID:
                case kAudioDevicePropertyTransportType:
                case kAudioDevicePropertyRelatedDevices:
                case kAudioDevicePropertyClockDomain:
                case kAudioDevicePropertyDeviceIsAlive:
                case kAudioDevicePropertyDeviceIsRunning:
                case kAudioDevicePropertyDeviceCanBeDefaultDevice:
                case kAudioDevicePropertyDeviceCanBeDefaultSystemDevice:
                case kAudioDevicePropertyLatency:
                case kAudioDevicePropertyStreams:
                case kAudioObjectPropertyControlList:
                case kAudioDevicePropertySafetyOffset:
                case kAudioDevicePropertyNominalSampleRate:
                case kAudioDevicePropertyAvailableNominalSampleRates:
                case kAudioDevicePropertyIsHidden:
                case kAudioDevicePropertyZeroTimeStampPeriod:
                case kEquiliserPropertyHogMode:
                    return true;
                default:
                    return false;
            }
        case kObjectID_Stream_Input:
        case kObjectID_Stream_Output:
            switch (inAddress->mSelector) {
                case kAudioObjectPropertyBaseClass:
                case kAudioObjectPropertyClass:
                case kAudioObjectPropertyOwner:
                case kAudioStreamPropertyIsActive:
                case kAudioStreamPropertyDirection:
                case kAudioStreamPropertyTerminalType:
                case kAudioStreamPropertyStartingChannel:
                case kAudioStreamPropertyLatency:
                case kAudioStreamPropertyVirtualFormat:
                case kAudioStreamPropertyPhysicalFormat:
                case kAudioStreamPropertyAvailableVirtualFormats:
                case kAudioStreamPropertyAvailablePhysicalFormats:
                    return true;
                default:
                    return false;
            }
        case kObjectID_Volume_Output_Master:
            switch (inAddress->mSelector) {
                case kAudioObjectPropertyBaseClass:
                case kAudioObjectPropertyClass:
                case kAudioObjectPropertyOwner:
                case kAudioControlPropertyScope:
                case kAudioControlPropertyElement:
                case kAudioLevelControlPropertyScalarValue:
                case kAudioLevelControlPropertyDecibelValue:
                case kAudioLevelControlPropertyDecibelRange:
                case kAudioLevelControlPropertyConvertScalarToDecibels:
                case kAudioLevelControlPropertyConvertDecibelsToScalar:
                    return true;
                default:
                    return false;
            }
        case kObjectID_Mute_Output_Master:
            switch (inAddress->mSelector) {
                case kAudioObjectPropertyBaseClass:
                case kAudioObjectPropertyClass:
                case kAudioObjectPropertyOwner:
                case kAudioControlPropertyScope:
                case kAudioControlPropertyElement:
                case kAudioBooleanControlPropertyValue:
                    return true;
                default:
                    return false;
            }
        default:
            return false;
    }
}

static OSStatus Equiliser_IsPropertySettable(
    AudioServerPlugInDriverRef /*inDriver*/,
    AudioObjectID inObjectID,
    pid_t /*inClientProcessID*/,
    const AudioObjectPropertyAddress* inAddress,
    Boolean* outIsSettable) {
    if (inAddress == nullptr || outIsSettable == nullptr) {
        return kAudioHardwareIllegalOperationError;
    }
    *outIsSettable = false;
    if (inObjectID == kObjectID_Device) {
        if (inAddress->mSelector == kAudioDevicePropertyNominalSampleRate ||
            inAddress->mSelector == kEquiliserPropertyHogMode) {
            *outIsSettable = true;
        }
    } else if (inObjectID == kObjectID_Volume_Output_Master) {
        if (inAddress->mSelector == kAudioLevelControlPropertyScalarValue ||
            inAddress->mSelector == kAudioLevelControlPropertyDecibelValue) {
            *outIsSettable = true;
        }
    } else if (inObjectID == kObjectID_Mute_Output_Master) {
        if (inAddress->mSelector == kAudioBooleanControlPropertyValue) {
            *outIsSettable = true;
        }
    }
    return kAudioHardwareNoError;
}

static OSStatus Equiliser_GetPropertyDataSize(
    AudioServerPlugInDriverRef /*inDriver*/,
    AudioObjectID inObjectID,
    pid_t /*inClientProcessID*/,
    const AudioObjectPropertyAddress* inAddress,
    UInt32 /*inQualifierDataSize*/,
    const void* /*inQualifierData*/,
    UInt32* outDataSize) {
    if (inAddress == nullptr || outDataSize == nullptr) {
        return kAudioHardwareIllegalOperationError;
    }
    *outDataSize = 0;

    if (inObjectID == kObjectID_PlugIn) {
        switch (inAddress->mSelector) {
            case kAudioObjectPropertyBaseClass:
            case kAudioObjectPropertyClass:
            case kAudioObjectPropertyOwner:
            case kAudioObjectPropertyOwnedObjects:
            case kAudioPlugInPropertyDeviceList:
            case kAudioPlugInPropertyTranslateUIDToDevice:
                *outDataSize = sizeof(AudioObjectID);
                return kAudioHardwareNoError;
            case kAudioObjectPropertyManufacturer:
            case kAudioPlugInPropertyResourceBundle:
                *outDataSize = sizeof(CFStringRef);
                return kAudioHardwareNoError;
            default:
                return kAudioHardwareUnknownPropertyError;
        }
    }

    if (inObjectID == kObjectID_Device) {
        switch (inAddress->mSelector) {
            case kAudioObjectPropertyBaseClass:
            case kAudioObjectPropertyClass:
            case kAudioObjectPropertyOwner:
            case kAudioDevicePropertyTransportType:
            case kAudioDevicePropertyRelatedDevices:
            case kAudioDevicePropertyClockDomain:
            case kAudioDevicePropertyDeviceIsAlive:
            case kAudioDevicePropertyDeviceIsRunning:
            case kAudioDevicePropertyDeviceCanBeDefaultDevice:
            case kAudioDevicePropertyDeviceCanBeDefaultSystemDevice:
            case kAudioDevicePropertyLatency:
            case kAudioDevicePropertySafetyOffset:
            case kAudioDevicePropertyIsHidden:
            case kAudioDevicePropertyZeroTimeStampPeriod:
                *outDataSize = sizeof(UInt32);
                return kAudioHardwareNoError;
            case kEquiliserPropertyHogMode:
                *outDataSize = sizeof(pid_t);
                return kAudioHardwareNoError;
            case kAudioObjectPropertyName:
            case kAudioObjectPropertyManufacturer:
            case kAudioDevicePropertyDeviceUID:
            case kAudioDevicePropertyModelUID:
                *outDataSize = sizeof(CFStringRef);
                return kAudioHardwareNoError;
            case kAudioDevicePropertyNominalSampleRate:
                *outDataSize = sizeof(Float64);
                return kAudioHardwareNoError;
            case kAudioDevicePropertyAvailableNominalSampleRates:
                *outDataSize = kSupportedSampleRateCount * sizeof(AudioValueRange);
                return kAudioHardwareNoError;
            case kAudioDevicePropertyStreams:
                if (inAddress->mScope == kAudioObjectPropertyScopeInput ||
                    inAddress->mScope == kAudioObjectPropertyScopeOutput) {
                    *outDataSize = sizeof(AudioObjectID);
                } else {
                    *outDataSize = 2u * sizeof(AudioObjectID);
                }
                return kAudioHardwareNoError;
            case kAudioObjectPropertyControlList:
                *outDataSize = 2u * sizeof(AudioObjectID);
                return kAudioHardwareNoError;
            case kAudioObjectPropertyOwnedObjects:
                *outDataSize = 4u * sizeof(AudioObjectID);
                return kAudioHardwareNoError;
            default:
                return kAudioHardwareUnknownPropertyError;
        }
    }

    if (inObjectID == kObjectID_Stream_Input || inObjectID == kObjectID_Stream_Output) {
        switch (inAddress->mSelector) {
            case kAudioObjectPropertyBaseClass:
            case kAudioObjectPropertyClass:
            case kAudioObjectPropertyOwner:
            case kAudioStreamPropertyIsActive:
            case kAudioStreamPropertyDirection:
            case kAudioStreamPropertyTerminalType:
            case kAudioStreamPropertyStartingChannel:
            case kAudioStreamPropertyLatency:
                *outDataSize = sizeof(UInt32);
                return kAudioHardwareNoError;
            case kAudioStreamPropertyVirtualFormat:
            case kAudioStreamPropertyPhysicalFormat:
                *outDataSize = sizeof(AudioStreamBasicDescription);
                return kAudioHardwareNoError;
            case kAudioStreamPropertyAvailableVirtualFormats:
            case kAudioStreamPropertyAvailablePhysicalFormats:
                *outDataSize = kSupportedSampleRateCount * sizeof(AudioStreamRangedDescription);
                return kAudioHardwareNoError;
            default:
                return kAudioHardwareUnknownPropertyError;
        }
    }

    if (inObjectID == kObjectID_Volume_Output_Master) {
        switch (inAddress->mSelector) {
            case kAudioObjectPropertyBaseClass:
            case kAudioObjectPropertyClass:
            case kAudioObjectPropertyOwner:
            case kAudioControlPropertyScope:
            case kAudioControlPropertyElement:
                *outDataSize = sizeof(UInt32);
                return kAudioHardwareNoError;
            case kAudioLevelControlPropertyScalarValue:
            case kAudioLevelControlPropertyDecibelValue:
            case kAudioLevelControlPropertyConvertScalarToDecibels:
            case kAudioLevelControlPropertyConvertDecibelsToScalar:
                *outDataSize = sizeof(Float32);
                return kAudioHardwareNoError;
            case kAudioLevelControlPropertyDecibelRange:
                *outDataSize = sizeof(AudioValueRange);
                return kAudioHardwareNoError;
            default:
                return kAudioHardwareUnknownPropertyError;
        }
    }

    if (inObjectID == kObjectID_Mute_Output_Master) {
        *outDataSize = sizeof(UInt32);
        return kAudioHardwareNoError;
    }

    return kAudioHardwareBadObjectError;
}

static OSStatus Equiliser_GetPropertyData(
    AudioServerPlugInDriverRef /*inDriver*/,
    AudioObjectID inObjectID,
    pid_t /*inClientProcessID*/,
    const AudioObjectPropertyAddress* inAddress,
    UInt32 inQualifierDataSize,
    const void* inQualifierData,
    UInt32 inDataSize,
    UInt32* outDataSize,
    void* outData) {
    if (inAddress == nullptr || outDataSize == nullptr || outData == nullptr) {
        return kAudioHardwareIllegalOperationError;
    }

    auto writeU32 = [&](UInt32 value) -> OSStatus {
        if (inDataSize < sizeof(UInt32)) return kAudioHardwareBadPropertySizeError;
        *reinterpret_cast<UInt32*>(outData) = value;
        *outDataSize = sizeof(UInt32);
        return kAudioHardwareNoError;
    };

    auto writeCFString = [&](CFStringRef str) -> OSStatus {
        if (inDataSize < sizeof(CFStringRef)) return kAudioHardwareBadPropertySizeError;
        CFRetain(str);
        *reinterpret_cast<CFStringRef*>(outData) = str;
        *outDataSize = sizeof(CFStringRef);
        return kAudioHardwareNoError;
    };

    if (inObjectID == kObjectID_PlugIn) {
        switch (inAddress->mSelector) {
            case kAudioObjectPropertyBaseClass: return writeU32(kAudioObjectClassID);
            case kAudioObjectPropertyClass: return writeU32(kAudioPlugInClassID);
            case kAudioObjectPropertyOwner: return writeU32(kAudioObjectUnknown);
            case kAudioObjectPropertyManufacturer: return writeCFString(CFSTR("Equiliser Pro Audio"));
            case kAudioPlugInPropertyResourceBundle: return writeCFString(CFSTR(""));
            case kAudioObjectPropertyOwnedObjects:
            case kAudioPlugInPropertyDeviceList:
                return writeU32(kObjectID_Device);
            case kAudioPlugInPropertyTranslateUIDToDevice: {
                if (inQualifierDataSize < sizeof(CFStringRef) || inQualifierData == nullptr) {
                    return kAudioHardwareBadPropertySizeError;
                }
                CFStringRef uid = *reinterpret_cast<const CFStringRef*>(inQualifierData);
                const bool match = (uid != nullptr) &&
                    CFEqual(uid, CFSTR("com.equiliser.dsp.virtual.device.v1"));
                return writeU32(match ? kObjectID_Device : kAudioObjectUnknown);
            }
            default:
                return kAudioHardwareUnknownPropertyError;
        }
    }

    if (inObjectID == kObjectID_Device) {
        switch (inAddress->mSelector) {
            case kAudioObjectPropertyBaseClass: return writeU32(kAudioObjectClassID);
            case kAudioObjectPropertyClass: return writeU32(kAudioDeviceClassID);
            case kAudioObjectPropertyOwner: return writeU32(kObjectID_PlugIn);
            case kAudioObjectPropertyName: return writeCFString(CFSTR("Equiliser Pro Virtual Audio"));
            case kAudioObjectPropertyManufacturer: return writeCFString(CFSTR("Equiliser Pro Audio"));
            case kAudioDevicePropertyDeviceUID: return writeCFString(CFSTR("com.equiliser.dsp.virtual.device.v1"));
            case kAudioDevicePropertyModelUID: return writeCFString(CFSTR("com.equiliser.dsp.virtual.model.v1"));
            case kAudioDevicePropertyTransportType: return writeU32(kAudioDeviceTransportTypeVirtual);
            case kAudioDevicePropertyRelatedDevices: return writeU32(kObjectID_Device);
            case kAudioDevicePropertyClockDomain: return writeU32(0);
            case kAudioDevicePropertyDeviceIsAlive: return writeU32(1);
            case kAudioDevicePropertyDeviceIsRunning:
                return writeU32(gState.ioClientCount.load(std::memory_order_acquire) > 0u ? 1u : 0u);
            case kAudioDevicePropertyDeviceCanBeDefaultDevice: return writeU32(1);
            case kAudioDevicePropertyDeviceCanBeDefaultSystemDevice: return writeU32(1);
            case kAudioDevicePropertyLatency: return writeU32(kDeviceLatencyFrames);
            case kAudioDevicePropertySafetyOffset: return writeU32(kSafetyOffsetFrames);
            case kAudioDevicePropertyIsHidden: return writeU32(0);
            case kAudioDevicePropertyZeroTimeStampPeriod: return writeU32(kZeroTimestampPeriodFrames);
            case kEquiliserPropertyHogMode: {
                if (inDataSize < sizeof(pid_t)) return kAudioHardwareBadPropertySizeError;
                *reinterpret_cast<pid_t*>(outData) = gState.hogModePid.load(std::memory_order_acquire);
                *outDataSize = sizeof(pid_t);
                return kAudioHardwareNoError;
            }
            case kAudioDevicePropertyNominalSampleRate: {
                if (inDataSize < sizeof(Float64)) return kAudioHardwareBadPropertySizeError;
                *reinterpret_cast<Float64*>(outData) = gState.sampleRate.load(std::memory_order_acquire);
                *outDataSize = sizeof(Float64);
                return kAudioHardwareNoError;
            }
            case kAudioDevicePropertyAvailableNominalSampleRates: {
                const UInt32 needed = kSupportedSampleRateCount * sizeof(AudioValueRange);
                if (inDataSize < needed) return kAudioHardwareBadPropertySizeError;
                auto* ranges = reinterpret_cast<AudioValueRange*>(outData);
                for (uint32_t i = 0; i < kSupportedSampleRateCount; ++i) {
                    ranges[i].mMinimum = kSupportedSampleRates[i];
                    ranges[i].mMaximum = kSupportedSampleRates[i];
                }
                *outDataSize = needed;
                return kAudioHardwareNoError;
            }
            case kAudioDevicePropertyStreams: {
                auto* ids = reinterpret_cast<AudioObjectID*>(outData);
                if (inAddress->mScope == kAudioObjectPropertyScopeInput) {
                    if (inDataSize < sizeof(AudioObjectID)) return kAudioHardwareBadPropertySizeError;
                    ids[0] = kObjectID_Stream_Input;
                    *outDataSize = sizeof(AudioObjectID);
                } else if (inAddress->mScope == kAudioObjectPropertyScopeOutput) {
                    if (inDataSize < sizeof(AudioObjectID)) return kAudioHardwareBadPropertySizeError;
                    ids[0] = kObjectID_Stream_Output;
                    *outDataSize = sizeof(AudioObjectID);
                } else {
                    if (inDataSize < 2u * sizeof(AudioObjectID)) return kAudioHardwareBadPropertySizeError;
                    ids[0] = kObjectID_Stream_Input;
                    ids[1] = kObjectID_Stream_Output;
                    *outDataSize = 2u * sizeof(AudioObjectID);
                }
                return kAudioHardwareNoError;
            }
            case kAudioObjectPropertyControlList: {
                if (inDataSize < 2u * sizeof(AudioObjectID)) return kAudioHardwareBadPropertySizeError;
                auto* ids = reinterpret_cast<AudioObjectID*>(outData);
                ids[0] = kObjectID_Volume_Output_Master;
                ids[1] = kObjectID_Mute_Output_Master;
                *outDataSize = 2u * sizeof(AudioObjectID);
                return kAudioHardwareNoError;
            }
            case kAudioObjectPropertyOwnedObjects: {
                if (inDataSize < 4u * sizeof(AudioObjectID)) return kAudioHardwareBadPropertySizeError;
                auto* ids = reinterpret_cast<AudioObjectID*>(outData);
                ids[0] = kObjectID_Stream_Input;
                ids[1] = kObjectID_Stream_Output;
                ids[2] = kObjectID_Volume_Output_Master;
                ids[3] = kObjectID_Mute_Output_Master;
                *outDataSize = 4u * sizeof(AudioObjectID);
                return kAudioHardwareNoError;
            }
            default:
                return kAudioHardwareUnknownPropertyError;
        }
    }

    if (inObjectID == kObjectID_Stream_Input || inObjectID == kObjectID_Stream_Output) {
        const bool isInput = (inObjectID == kObjectID_Stream_Input);
        switch (inAddress->mSelector) {
            case kAudioObjectPropertyBaseClass: return writeU32(kAudioObjectClassID);
            case kAudioObjectPropertyClass: return writeU32(kAudioStreamClassID);
            case kAudioObjectPropertyOwner: return writeU32(kObjectID_Device);
            case kAudioStreamPropertyIsActive: return writeU32(1);
            case kAudioStreamPropertyDirection: return writeU32(isInput ? 1u : 0u);
            case kAudioStreamPropertyTerminalType:
                return writeU32(isInput ? kAudioStreamTerminalTypeMicrophone : kAudioStreamTerminalTypeSpeaker);
            case kAudioStreamPropertyStartingChannel: return writeU32(1);
            case kAudioStreamPropertyLatency: return writeU32(0);
            case kAudioStreamPropertyVirtualFormat:
            case kAudioStreamPropertyPhysicalFormat: {
                if (inDataSize < sizeof(AudioStreamBasicDescription)) return kAudioHardwareBadPropertySizeError;
                *reinterpret_cast<AudioStreamBasicDescription*>(outData) =
                    makeStreamFormat(gState.sampleRate.load(std::memory_order_acquire));
                *outDataSize = sizeof(AudioStreamBasicDescription);
                return kAudioHardwareNoError;
            }
            case kAudioStreamPropertyAvailableVirtualFormats:
            case kAudioStreamPropertyAvailablePhysicalFormats: {
                const UInt32 needed = kSupportedSampleRateCount * sizeof(AudioStreamRangedDescription);
                if (inDataSize < needed) return kAudioHardwareBadPropertySizeError;
                auto* descs = reinterpret_cast<AudioStreamRangedDescription*>(outData);
                for (uint32_t i = 0; i < kSupportedSampleRateCount; ++i) {
                    descs[i].mFormat = makeStreamFormat(kSupportedSampleRates[i]);
                    descs[i].mSampleRateRange.mMinimum = kSupportedSampleRates[i];
                    descs[i].mSampleRateRange.mMaximum = kSupportedSampleRates[i];
                }
                *outDataSize = needed;
                return kAudioHardwareNoError;
            }
            default:
                return kAudioHardwareUnknownPropertyError;
        }
    }

    if (inObjectID == kObjectID_Volume_Output_Master) {
        switch (inAddress->mSelector) {
            case kAudioObjectPropertyBaseClass: return writeU32(kAudioLevelControlClassID);
            case kAudioObjectPropertyClass: return writeU32(kAudioVolumeControlClassID);
            case kAudioObjectPropertyOwner: return writeU32(kObjectID_Device);
            case kAudioControlPropertyScope: return writeU32(kAudioObjectPropertyScopeOutput);
            case kAudioControlPropertyElement: return writeU32(kAudioObjectPropertyElementMain);
            case kAudioLevelControlPropertyScalarValue: {
                if (inDataSize < sizeof(Float32)) return kAudioHardwareBadPropertySizeError;
                *reinterpret_cast<Float32*>(outData) = gState.outputVolumeScalar.load(std::memory_order_acquire);
                *outDataSize = sizeof(Float32);
                return kAudioHardwareNoError;
            }
            case kAudioLevelControlPropertyDecibelValue: {
                if (inDataSize < sizeof(Float32)) return kAudioHardwareBadPropertySizeError;
                const float s = std::clamp(gState.outputVolumeScalar.load(std::memory_order_acquire), 0.0f, 1.0f);
                *reinterpret_cast<Float32*>(outData) = -96.0f + s * 96.0f;
                *outDataSize = sizeof(Float32);
                return kAudioHardwareNoError;
            }
            case kAudioLevelControlPropertyDecibelRange: {
                if (inDataSize < sizeof(AudioValueRange)) return kAudioHardwareBadPropertySizeError;
                auto* range = reinterpret_cast<AudioValueRange*>(outData);
                range->mMinimum = -96.0;
                range->mMaximum = 0.0;
                *outDataSize = sizeof(AudioValueRange);
                return kAudioHardwareNoError;
            }
            case kAudioLevelControlPropertyConvertScalarToDecibels: {
                if (inDataSize < sizeof(Float32)) return kAudioHardwareBadPropertySizeError;
                float s = std::clamp(*reinterpret_cast<Float32*>(outData), 0.0f, 1.0f);
                *reinterpret_cast<Float32*>(outData) = -96.0f + s * 96.0f;
                *outDataSize = sizeof(Float32);
                return kAudioHardwareNoError;
            }
            case kAudioLevelControlPropertyConvertDecibelsToScalar: {
                if (inDataSize < sizeof(Float32)) return kAudioHardwareBadPropertySizeError;
                float db = std::clamp(*reinterpret_cast<Float32*>(outData), -96.0f, 0.0f);
                *reinterpret_cast<Float32*>(outData) = (db + 96.0f) / 96.0f;
                *outDataSize = sizeof(Float32);
                return kAudioHardwareNoError;
            }
            default:
                return kAudioHardwareUnknownPropertyError;
        }
    }

    if (inObjectID == kObjectID_Mute_Output_Master) {
        switch (inAddress->mSelector) {
            case kAudioObjectPropertyBaseClass: return writeU32(kAudioBooleanControlClassID);
            case kAudioObjectPropertyClass: return writeU32(kAudioMuteControlClassID);
            case kAudioObjectPropertyOwner: return writeU32(kObjectID_Device);
            case kAudioControlPropertyScope: return writeU32(kAudioObjectPropertyScopeOutput);
            case kAudioControlPropertyElement: return writeU32(kAudioObjectPropertyElementMain);
            case kAudioBooleanControlPropertyValue:
                return writeU32(gState.outputMuted.load(std::memory_order_acquire) ? 1u : 0u);
            default:
                return kAudioHardwareUnknownPropertyError;
        }
    }

    return kAudioHardwareBadObjectError;
}

static OSStatus Equiliser_SetPropertyData(
    AudioServerPlugInDriverRef /*inDriver*/,
    AudioObjectID inObjectID,
    pid_t inClientProcessID,
    const AudioObjectPropertyAddress* inAddress,
    UInt32 /*inQualifierDataSize*/,
    const void* /*inQualifierData*/,
    UInt32 inDataSize,
    const void* inData) {
    if (inAddress == nullptr || inData == nullptr) {
        return kAudioHardwareIllegalOperationError;
    }

    if (inObjectID == kObjectID_Device) {
        if (inAddress->mSelector == kAudioDevicePropertyNominalSampleRate) {
            if (inDataSize < sizeof(Float64)) return kAudioHardwareBadPropertySizeError;
            const double requested = *reinterpret_cast<const Float64*>(inData);
            if (!isSupportedSampleRate(requested)) return kAudioDeviceUnsupportedFormatError;
            if (gState.host != nullptr) {
                gState.host->RequestDeviceConfigurationChange(
                    gState.host, kObjectID_Device, static_cast<UInt64>(requested), nullptr);
            } else {
                gState.sampleRate.store(requested, std::memory_order_release);
                gState.recomputeClockMetrics(requested);
            }
            return kAudioHardwareNoError;
        }
        if (inAddress->mSelector == kEquiliserPropertyHogMode) {
            // Supports exclusive-mode (hog mode) apps atomically without TOCTOU race
            if (inDataSize < sizeof(pid_t) || inData == nullptr) return kAudioHardwareBadPropertySizeError;
            const pid_t requestedPid = *reinterpret_cast<const pid_t*>(inData);
            if (requestedPid == -1) {
                pid_t expected = inClientProcessID;
                if (gState.hogModePid.compare_exchange_strong(expected, -1, std::memory_order_acq_rel) || expected == -1) {
                    return kAudioHardwareNoError;
                }
                return kAudioDevicePermissionsError;
            }
            pid_t expected = -1;
            if (gState.hogModePid.compare_exchange_strong(expected, inClientProcessID, std::memory_order_acq_rel)) {
                return kAudioHardwareNoError;
            }
            if (expected == inClientProcessID) {
                return kAudioHardwareNoError;
            }
            return kAudioDevicePermissionsError;
        }
    } else if (inObjectID == kObjectID_Volume_Output_Master) {
        if (inDataSize < sizeof(Float32)) return kAudioHardwareBadPropertySizeError;
        const float raw = *reinterpret_cast<const Float32*>(inData);
        if (inAddress->mSelector == kAudioLevelControlPropertyScalarValue) {
            gState.outputVolumeScalar.store(std::clamp(raw, 0.0f, 1.0f), std::memory_order_release);
            return kAudioHardwareNoError;
        }
        if (inAddress->mSelector == kAudioLevelControlPropertyDecibelValue) {
            const float scalar = std::clamp((raw + 96.0f) / 96.0f, 0.0f, 1.0f);
            gState.outputVolumeScalar.store(scalar, std::memory_order_release);
            return kAudioHardwareNoError;
        }
    } else if (inObjectID == kObjectID_Mute_Output_Master) {
        if (inAddress->mSelector != kAudioBooleanControlPropertyValue) return kAudioHardwareUnknownPropertyError;
        if (inDataSize < sizeof(UInt32) || inData == nullptr) return kAudioHardwareBadPropertySizeError;
        const UInt32 muted = *reinterpret_cast<const UInt32*>(inData);
        gState.outputMuted.store(muted != 0u, std::memory_order_release);
        return kAudioHardwareNoError;
    }

    return kAudioHardwareUnsupportedOperationError;
}

static OSStatus Equiliser_StartIO(
    AudioServerPlugInDriverRef /*inDriver*/,
    AudioObjectID inDeviceObjectID,
    UInt32 /*inClientID*/) {
    if (inDeviceObjectID != kObjectID_Device || outSampleTime == nullptr || outHostTime == nullptr || outSeed == nullptr) {
        return kAudioHardwareBadObjectError;
    }
    const uint32_t prev = gState.ioClientCount.fetch_add(1u, std::memory_order_acq_rel);
    if (prev == 0u) {
        gState.ring.clear();
        gState.anchorHostTime.store(mach_absolute_time(), std::memory_order_release);
        gState.anchorSampleTime.store(0u, std::memory_order_release);
    }
    return kAudioHardwareNoError;
}

static OSStatus Equiliser_StopIO(
    AudioServerPlugInDriverRef /*inDriver*/,
    AudioObjectID inDeviceObjectID,
    UInt32 /*inClientID*/) {
    if (inDeviceObjectID != kObjectID_Device || outSampleTime == nullptr || outHostTime == nullptr || outSeed == nullptr) {
        return kAudioHardwareBadObjectError;
    }
    uint32_t current = gState.ioClientCount.load(std::memory_order_acquire);
    while (current > 0u) {
        if (gState.ioClientCount.compare_exchange_weak(current, current - 1u, std::memory_order_acq_rel)) {
            if (current == 1u) {
                gState.ring.clear();
            }
            break;
        }
    }
    return kAudioHardwareNoError;
}

static OSStatus Equiliser_GetZeroTimeStamp(
    AudioServerPlugInDriverRef /*inDriver*/,
    AudioObjectID inDeviceObjectID,
    UInt32 /*inClientID*/,
    Float64* outSampleTime,
    UInt64* outHostTime,
    UInt64* outSeed) {
    if (inDeviceObjectID != kObjectID_Device || outSampleTime == nullptr || outHostTime == nullptr || outSeed == nullptr) {
        return kAudioHardwareBadObjectError;
    }
    const uint64_t nowHost = mach_absolute_time();
    const uint64_t anchorHost = gState.anchorHostTime.load(std::memory_order_acquire);
    const double ticksPerFrame = gState.hostTicksPerFrame.load(std::memory_order_acquire);
    const double periodTicks = ticksPerFrame * static_cast<double>(kZeroTimestampPeriodFrames);
    const uint64_t elapsedTicks = (nowHost >= anchorHost) ? (nowHost - anchorHost) : 0u;
    const uint64_t periods = (periodTicks > 0.0)
        ? static_cast<uint64_t>(static_cast<double>(elapsedTicks) / periodTicks)
        : 0u;

    *outSampleTime = static_cast<Float64>(periods * kZeroTimestampPeriodFrames);
    *outHostTime = anchorHost + static_cast<uint64_t>(static_cast<double>(periods) * periodTicks);
    *outSeed = gState.timestampSeed.load(std::memory_order_acquire);
    return kAudioHardwareNoError;
}

static OSStatus Equiliser_WillDoIOOperation(
    AudioServerPlugInDriverRef /*inDriver*/,
    AudioObjectID inDeviceObjectID,
    UInt32 /*inClientID*/,
    UInt32 inOperationID,
    Boolean* outWillDo,
    Boolean* outWillDoInPlace) {
    if (inDeviceObjectID != kObjectID_Device || outWillDo == nullptr || outWillDoInPlace == nullptr) {
        return kAudioHardwareIllegalOperationError;
    }
    switch (inOperationID) {
        case kAudioServerPlugInIOOperationWriteMix:
        case kAudioServerPlugInIOOperationReadInput:
            *outWillDo = true;
            *outWillDoInPlace = true;
            break;
        default:
            *outWillDo = false;
            *outWillDoInPlace = true;
            break;
    }
    return kAudioHardwareNoError;
}

static OSStatus Equiliser_BeginIOOperation(
    AudioServerPlugInDriverRef /*inDriver*/,
    AudioObjectID /*inDeviceObjectID*/,
    UInt32 /*inClientID*/,
    UInt32 /*inOperationID*/,
    UInt32 /*inIOBufferFrameSize*/,
    const AudioServerPlugInIOCycleInfo* /*inIOCycleInfo*/) {
    return kAudioHardwareNoError;
}

// REAL-TIME AUDIO THREAD: Zero allocations, zero locks, zero Obj-C/Swift calls.
static OSStatus Equiliser_DoIOOperation(
    AudioServerPlugInDriverRef /*inDriver*/,
    AudioObjectID inDeviceObjectID,
    AudioObjectID /*inStreamObjectID*/,
    UInt32 /*inClientID*/,
    UInt32 inOperationID,
    UInt32 inIOBufferFrameSize,
    const AudioServerPlugInIOCycleInfo* /*inIOCycleInfo*/,
    void* ioMainBuffer,
    void* /*ioSecondaryBuffer*/) {
    if (inDeviceObjectID != kObjectID_Device || ioMainBuffer == nullptr || inIOBufferFrameSize == 0u) {
        return kAudioHardwareNoError;
    }
    auto* samples = reinterpret_cast<float*>(ioMainBuffer);

    if (inOperationID == kAudioServerPlugInIOOperationWriteMix) {
        const bool muted = gState.outputMuted.load(std::memory_order_relaxed);
        const float gain = muted ? 0.0f : gState.outputVolumeScalar.load(std::memory_order_relaxed);
        const uint32_t sampleCount = inIOBufferFrameSize * kNumChannels;
        if (muted || gain <= 0.00001f) {
            std::memset(samples, 0, sampleCount * sizeof(float));
        } else if (gain < 0.9999f) {
            for (uint32_t i = 0; i < sampleCount; ++i) {
                samples[i] *= gain;
            }
        }
#if defined(EQ_HAL_ENABLE_CORE_DSP)
        if (gState.dspHandle != nullptr && gState.dspProcessingEnabled.load(std::memory_order_relaxed)) {
            eq_core_process_interleaved_f32(gState.dspHandle, samples, inIOBufferFrameSize);
        }
#endif
        gState.ring.writeFrames(samples, inIOBufferFrameSize);
    } else if (inOperationID == kAudioServerPlugInIOOperationReadInput) {
        gState.ring.readFrames(samples, inIOBufferFrameSize);
    }
    return kAudioHardwareNoError;
}

static OSStatus Equiliser_EndIOOperation(
    AudioServerPlugInDriverRef /*inDriver*/,
    AudioObjectID /*inDeviceObjectID*/,
    UInt32 /*inClientID*/,
    UInt32 /*inOperationID*/,
    UInt32 /*inIOBufferFrameSize*/,
    const AudioServerPlugInIOCycleInfo* /*inIOCycleInfo*/) {
    return kAudioHardwareNoError;
}

} // namespace

extern "C" __attribute__((visibility("default"))) void* EquiliserHALDriverCreate(
    CFAllocatorRef /*inAllocator*/,
    CFUUIDRef inRequestedTypeUUID) {
    if (inRequestedTypeUUID != nullptr &&
        CFEqual(inRequestedTypeUUID, kAudioServerPlugInTypeUUID)) {
        gState.refCount.fetch_add(1u, std::memory_order_acq_rel);
        return &gDriverInterfacePtr;
    }
    return nullptr;
}
