#pragma once

// Equiliser Pro — Native Windows Audio Processing Object (APO) DLL
// Low-latency (< 5 ms) system-wide SFX/EFX COM Audio Processing Object & virtual playback endpoint DSP.
// Real-time thread contract: ZERO heap allocations, ZERO mutexes, ZERO exceptions inside APOProcess().

#ifndef WIN32_LEAN_AND_MEAN
#define WIN32_LEAN_AND_MEAN
#endif
#ifndef NOMINMAX
#define NOMINMAX
#endif

#include <windows.h>
#include <unknwn.h>
#include <mmreg.h>

#include <atomic>
#include <cstdint>

#include "equiliser_core.h"

#if defined(__has_include) && __has_include(<audioenginebaseapo.h>)
#include <audioenginebaseapo.h>
#define EQ_APO_HAS_SYSTEM_HEADER 1
#else
#define EQ_APO_HAS_SYSTEM_HEADER 0

// Exact COM ABI-compatible Windows Audio Processing Object definitions for standard MSVC SDK builds.
typedef enum APO_BUFFER_FLAGS {
    BUFFER_INVALID = 0,
    BUFFER_VALID = 1,
    BUFFER_SILENT = 2
} APO_BUFFER_FLAGS;

typedef struct APO_CONNECTION_PROPERTY {
    UINT_PTR pBuffer;
    UINT32 u32ValidFrameCount;
    APO_BUFFER_FLAGS u32BufferFlags;
    UINT32 u32Signature;
} APO_CONNECTION_PROPERTY;

typedef struct APO_CONNECTION_DESCRIPTOR {
    UINT32 Type;
    UINT_PTR pBuffer;
    UINT32 u32MaxFrameCount;
    void* pFormat;
    UINT32 u32Signature;
} APO_CONNECTION_DESCRIPTOR;

typedef enum APO_FLAG {
    APO_FLAG_NONE = 0x00000000,
    APO_FLAG_INPLACE = 0x00000001,
    APO_FLAG_SAMPLESPERFRAME_MUST_MATCH = 0x00000002,
    APO_FLAG_FRAMESPERSECOND_MUST_MATCH = 0x00000004,
    APO_FLAG_BITSPERSAMPLE_MUST_MATCH = 0x00000008,
    APO_FLAG_DEFAULT = (APO_FLAG_SAMPLESPERFRAME_MUST_MATCH | APO_FLAG_FRAMESPERSECOND_MUST_MATCH | APO_FLAG_BITSPERSAMPLE_MUST_MATCH)
} APO_FLAG;

typedef struct APO_REG_PROPERTIES {
    CLSID clsid;
    APO_FLAG Flags;
    WCHAR szFriendlyName[256];
    WCHAR szCopyrightInfo[256];
    UINT32 u32MajorVersion;
    UINT32 u32MinorVersion;
    UINT32 u32MinInputConnections;
    UINT32 u32MaxInputConnections;
    UINT32 u32MinOutputConnections;
    UINT32 u32MaxOutputConnections;
    UINT32 u32MaxInstances;
    UINT32 u32NumAPOInterfaces;
    IID iidAPOInterfaceList[1];
} APO_REG_PROPERTIES;

// {FD7F2B29-24D0-4b5c-B177-592C39F9CA10}
static const IID IID_IAudioProcessingObject =
    {0xfd7f2b29, 0x24d0, 0x4b5c, {0xb1, 0x77, 0x59, 0x2c, 0x39, 0xf9, 0xca, 0x10}};

// {9E1D6A6D-DDBC-4e95-A4C7-AD64BA37846C}
static const IID IID_IAudioProcessingObjectRT =
    {0x9e1d6a6d, 0xddbc, 0x4e95, {0xa4, 0xc7, 0xad, 0x64, 0xba, 0x37, 0x84, 0x6c}};

// {0E5ED805-ABA6-49c3-8F9A-2B8C889C4FA8}
static const IID IID_IAudioProcessingObjectConfiguration =
    {0x0e5ed805, 0xaba6, 0x49c3, {0x8f, 0x9a, 0x2b, 0x8c, 0x88, 0x9c, 0x4f, 0xa8}};

struct IAudioProcessingObject : public IUnknown {
    virtual HRESULT STDMETHODCALLTYPE Reset() = 0;
    virtual HRESULT STDMETHODCALLTYPE GetLatency(LONGLONG* pTime) = 0;
    virtual HRESULT STDMETHODCALLTYPE GetRegistrationProperties(APO_REG_PROPERTIES** ppRegProps) = 0;
    virtual HRESULT STDMETHODCALLTYPE Initialize(UINT32 cbDataSize, BYTE* pbyData) = 0;
    virtual HRESULT STDMETHODCALLTYPE IsInputFormatSupported(
        void* pOppositeFormat,
        void* pRequestedInputFormat,
        void** ppSupportedInputFormat) = 0;
    virtual HRESULT STDMETHODCALLTYPE IsOutputFormatSupported(
        void* pOppositeFormat,
        void* pRequestedOutputFormat,
        void** ppSupportedOutputFormat) = 0;
    virtual HRESULT STDMETHODCALLTYPE GetInputChannelCount(UINT32* pu32ChannelCount) = 0;
};

struct IAudioProcessingObjectRT : public IUnknown {
    virtual void STDMETHODCALLTYPE APOProcess(
        UINT32 u32NumInputConnections,
        APO_CONNECTION_PROPERTY** ppInputConnections,
        UINT32 u32NumOutputConnections,
        APO_CONNECTION_PROPERTY** ppOutputConnections) = 0;
    virtual UINT32 STDMETHODCALLTYPE CalcInputFrames(UINT32 u32OutputFrameCount) = 0;
    virtual UINT32 STDMETHODCALLTYPE CalcOutputFrames(UINT32 u32InputFrameCount) = 0;
};

struct IAudioProcessingObjectConfiguration : public IUnknown {
    virtual HRESULT STDMETHODCALLTYPE LockForProcess(
        UINT32 u32NumInputConnections,
        APO_CONNECTION_DESCRIPTOR** ppInputConnections,
        UINT32 u32NumOutputConnections,
        APO_CONNECTION_DESCRIPTOR** ppOutputConnections) = 0;
    virtual HRESULT STDMETHODCALLTYPE UnlockForProcess() = 0;
};
#endif

// Standard Microsoft Windows Audio Processing Object COM interface GUIDs defined inline
// so EquiliserProAPO.dll and smoke tests link cleanly without WDK-only AudioBaseProcessingObject.lib.
// {FD7F2B29-24D0-4b5c-B177-592C39F9CA10}
inline constexpr IID kIID_IAudioProcessingObject =
    {0xfd7f2b29, 0x24d0, 0x4b5c, {0xb1, 0x77, 0x59, 0x2c, 0x39, 0xf9, 0xca, 0x10}};

// {9E1D6A6D-DDBC-4e95-A4C7-AD64BA37846C}
inline constexpr IID kIID_IAudioProcessingObjectRT =
    {0x9e1d6a6d, 0xddbc, 0x4e95, {0xa4, 0xc7, 0xad, 0x64, 0xba, 0x37, 0x84, 0x6c}};

// {0E5ED805-ABA6-49c3-8F9A-2B8C889C4FA8}
inline constexpr IID kIID_IAudioProcessingObjectConfiguration =
    {0x0e5ed805, 0xaba6, 0x49c3, {0x8f, 0x9a, 0x2b, 0x8c, 0x88, 0x9c, 0x4f, 0xa8}};

// {A7E914C2-58B3-4F6E-91D4-7B82C3E10505}
inline constexpr CLSID CLSID_EquiliserProAPO =
    {0xa7e914c2, 0x58b3, 0x4f6e, {0x91, 0xd4, 0x7b, 0x82, 0xc3, 0xe1, 0x05, 0x05}};

static constexpr uint32_t kEquiliserApoShmMagic = 0x45515037u; // "EQP7"
static constexpr uint32_t kEquiliserApoShmVersion = 1u;
// Global\ allows cross-session visibility between user session UI and Session 0 audiodg.exe host.
// Falls back to Local\ when the controller process cannot create Global\ mappings.
static constexpr const wchar_t* kEquiliserApoShmName = L"Global\\EquiliserProApoShmV1";
static constexpr const wchar_t* kEquiliserApoShmLocalName = L"Local\\EquiliserProApoShmV1";

// Lock-free seqlock shared memory layout between Electron UI and Windows Audio Engine APO DLL.
struct EquiliserApoSharedMemory {
    uint32_t magic;
    uint32_t version;
    std::atomic<uint32_t> seqCounter; // odd = writer in progress, even = stable snapshot
    uint32_t sampleRateHz;
    EqCoreParams params;
    EqCoreTelemetry telemetry;
};

class EquiliserProAPO final
    : public IAudioProcessingObject,
      public IAudioProcessingObjectRT,
      public IAudioProcessingObjectConfiguration {
public:
    EquiliserProAPO() noexcept;
    ~EquiliserProAPO() noexcept;

    // IUnknown
    HRESULT STDMETHODCALLTYPE QueryInterface(REFIID riid, void** ppvObject) override;
    ULONG STDMETHODCALLTYPE AddRef() override;
    ULONG STDMETHODCALLTYPE Release() override;

    // IAudioProcessingObject
    HRESULT STDMETHODCALLTYPE Reset() override;
    HRESULT STDMETHODCALLTYPE GetLatency(LONGLONG* pTime) override;
    HRESULT STDMETHODCALLTYPE GetRegistrationProperties(APO_REG_PROPERTIES** ppRegProps) override;
    HRESULT STDMETHODCALLTYPE Initialize(UINT32 cbDataSize, BYTE* pbyData) override;
    HRESULT STDMETHODCALLTYPE IsInputFormatSupported(
#if EQ_APO_HAS_SYSTEM_HEADER
        IAudioMediaType* pOppositeFormat,
        IAudioMediaType* pRequestedInputFormat,
        IAudioMediaType** ppSupportedInputFormat
#else
        void* pOppositeFormat,
        void* pRequestedInputFormat,
        void** ppSupportedInputFormat
#endif
    ) override;
    HRESULT STDMETHODCALLTYPE IsOutputFormatSupported(
#if EQ_APO_HAS_SYSTEM_HEADER
        IAudioMediaType* pOppositeFormat,
        IAudioMediaType* pRequestedOutputFormat,
        IAudioMediaType** ppSupportedOutputFormat
#else
        void* pOppositeFormat,
        void* pRequestedOutputFormat,
        void** ppSupportedOutputFormat
#endif
    ) override;
    HRESULT STDMETHODCALLTYPE GetInputChannelCount(UINT32* pu32ChannelCount) override;

    // IAudioProcessingObjectRT (real-time audio engine thread: zero heap, zero locks)
    void STDMETHODCALLTYPE APOProcess(
        UINT32 u32NumInputConnections,
        APO_CONNECTION_PROPERTY** ppInputConnections,
        UINT32 u32NumOutputConnections,
        APO_CONNECTION_PROPERTY** ppOutputConnections) override;
    UINT32 STDMETHODCALLTYPE CalcInputFrames(UINT32 u32OutputFrameCount) override;
    UINT32 STDMETHODCALLTYPE CalcOutputFrames(UINT32 u32InputFrameCount) override;

    // IAudioProcessingObjectConfiguration
    HRESULT STDMETHODCALLTYPE LockForProcess(
        UINT32 u32NumInputConnections,
        APO_CONNECTION_DESCRIPTOR** ppInputConnections,
        UINT32 u32NumOutputConnections,
        APO_CONNECTION_DESCRIPTOR** ppOutputConnections) override;
    HRESULT STDMETHODCALLTYPE UnlockForProcess() override;

    // Direct C++ parameter helper for local unit tests / benchmarking
    void SetSampleRateAndParams(double sampleRateHz, const EqCoreParams& params) noexcept;

private:
    void tryRefreshFromSharedMemoryLockFree() noexcept;

    std::atomic<ULONG> refCount_{1};
    std::atomic<bool> locked_{false};
    double sampleRate_{48000.0};
    uint32_t channels_{2u};
    uint32_t lastObservedSeq_{0u};
    EqCoreHandle* dspHandle_{nullptr};
    EqCoreParams localParams_{};

    HANDLE shmHandle_{nullptr};
    EquiliserApoSharedMemory* shmView_{nullptr};
};
