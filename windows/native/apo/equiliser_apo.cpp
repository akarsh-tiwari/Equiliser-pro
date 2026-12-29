#include "equiliser_apo.h"

#include <olectl.h>

#include <algorithm>
#include <cstring>
#include <new>

namespace {

std::atomic<ULONG> gDllRefCount{0};
HMODULE gModuleHandle = nullptr;

class EquiliserApoClassFactory final : public IClassFactory {
public:
    EquiliserApoClassFactory() noexcept {
        gDllRefCount.fetch_add(1u, std::memory_order_acq_rel);
    }

    ~EquiliserApoClassFactory() noexcept {
        gDllRefCount.fetch_sub(1u, std::memory_order_acq_rel);
    }

    HRESULT STDMETHODCALLTYPE QueryInterface(REFIID riid, void** ppvObject) override {
        if (ppvObject == nullptr) return E_POINTER;
        if (IsEqualIID(riid, IID_IUnknown) || IsEqualIID(riid, IID_IClassFactory)) {
            *ppvObject = static_cast<IClassFactory*>(this);
            AddRef();
            return S_OK;
        }
        *ppvObject = nullptr;
        return E_NOINTERFACE;
    }

    ULONG STDMETHODCALLTYPE AddRef() override {
        return refCount_.fetch_add(1u, std::memory_order_acq_rel) + 1u;
    }

    ULONG STDMETHODCALLTYPE Release() override {
        const ULONG next = refCount_.fetch_sub(1u, std::memory_order_acq_rel) - 1u;
        if (next == 0u) {
            delete this;
        }
        return next;
    }

    HRESULT STDMETHODCALLTYPE CreateInstance(IUnknown* pUnkOuter, REFIID riid, void** ppvObject) override {
        if (ppvObject == nullptr) return E_POINTER;
        *ppvObject = nullptr;
        if (pUnkOuter != nullptr) return CLASS_E_NOAGGREGATION;

        auto* apo = new (std::nothrow) EquiliserProAPO();
        if (apo == nullptr) return E_OUTOFMEMORY;

        const HRESULT hr = apo->QueryInterface(riid, ppvObject);
        apo->Release();
        return hr;
    }

    HRESULT STDMETHODCALLTYPE LockServer(BOOL fLock) override {
        if (fLock) {
            gDllRefCount.fetch_add(1u, std::memory_order_acq_rel);
        } else {
            gDllRefCount.fetch_sub(1u, std::memory_order_acq_rel);
        }
        return S_OK;
    }

private:
    std::atomic<ULONG> refCount_{1};
};

} // namespace

EquiliserProAPO::EquiliserProAPO() noexcept {
    gDllRefCount.fetch_add(1u, std::memory_order_acq_rel);
    eq_core_default_params(&localParams_);
    dspHandle_ = eq_core_create(sampleRate_, 4096u);
    if (dspHandle_ != nullptr) {
        eq_core_set_params(dspHandle_, &localParams_);
    }

    // Attach to shared-memory parameter block if the Equiliser Pro desktop controller is active.
    // Prefer Global\ for Session 0 (audiodg.exe) <-> user session IPC, then fall back to Local\.
    shmHandle_ = OpenFileMappingW(FILE_MAP_READ | FILE_MAP_WRITE, FALSE, kEquiliserApoShmName);
    if (shmHandle_ == nullptr) {
        shmHandle_ = OpenFileMappingW(FILE_MAP_READ | FILE_MAP_WRITE, FALSE, kEquiliserApoShmLocalName);
    }
    if (shmHandle_ != nullptr) {
        shmView_ = static_cast<EquiliserApoSharedMemory*>(
            MapViewOfFile(shmHandle_, FILE_MAP_READ | FILE_MAP_WRITE, 0, 0, sizeof(EquiliserApoSharedMemory)));
        if (shmView_ == nullptr) {
            CloseHandle(shmHandle_);
            shmHandle_ = nullptr;
        }
    }
}

EquiliserProAPO::~EquiliserProAPO() noexcept {
    if (shmView_ != nullptr) {
        UnmapViewOfFile(shmView_);
        shmView_ = nullptr;
    }
    if (shmHandle_ != nullptr) {
        CloseHandle(shmHandle_);
        shmHandle_ = nullptr;
    }
    if (dspHandle_ != nullptr) {
        eq_core_destroy(dspHandle_);
        dspHandle_ = nullptr;
    }
    gDllRefCount.fetch_sub(1u, std::memory_order_acq_rel);
}

HRESULT STDMETHODCALLTYPE EquiliserProAPO::QueryInterface(REFIID riid, void** ppvObject) {
    if (ppvObject == nullptr) return E_POINTER;
    if (IsEqualIID(riid, IID_IUnknown) || IsEqualIID(riid, kIID_IAudioProcessingObject)) {
        *ppvObject = static_cast<IAudioProcessingObject*>(this);
        AddRef();
        return S_OK;
    }
    if (IsEqualIID(riid, kIID_IAudioProcessingObjectRT)) {
        *ppvObject = static_cast<IAudioProcessingObjectRT*>(this);
        AddRef();
        return S_OK;
    }
    if (IsEqualIID(riid, kIID_IAudioProcessingObjectConfiguration)) {
        *ppvObject = static_cast<IAudioProcessingObjectConfiguration*>(this);
        AddRef();
        return S_OK;
    }
    *ppvObject = nullptr;
    return E_NOINTERFACE;
}

ULONG STDMETHODCALLTYPE EquiliserProAPO::AddRef() {
    return refCount_.fetch_add(1u, std::memory_order_acq_rel) + 1u;
}

ULONG STDMETHODCALLTYPE EquiliserProAPO::Release() {
    const ULONG next = refCount_.fetch_sub(1u, std::memory_order_acq_rel) - 1u;
    if (next == 0u) {
        delete this;
    }
    return next;
}

HRESULT STDMETHODCALLTYPE EquiliserProAPO::Reset() {
    if (dspHandle_ != nullptr) {
        eq_core_reset(dspHandle_);
    }
    return S_OK;
}

HRESULT STDMETHODCALLTYPE EquiliserProAPO::GetLatency(LONGLONG* pTime) {
    if (pTime == nullptr) return E_POINTER;
    // Report algorithmic DSP latency in 100-nanosecond REFERENCE_TIME units (< 5 ms target; ~1.33 ms in minimum-phase).
    EqCoreTelemetry telem{};
    int32_t latencySamples = 64;
    if (dspHandle_ != nullptr && eq_core_get_telemetry(dspHandle_, &telem) == EQ_CORE_OK) {
        latencySamples = std::max<int32_t>(telem.latency_samples, 0);
    }
    const double sr = std::max(sampleRate_, 8000.0);
    const double seconds = static_cast<double>(latencySamples) / sr;
    *pTime = static_cast<LONGLONG>(seconds * 10'000'000.0);
    return S_OK;
}

HRESULT STDMETHODCALLTYPE EquiliserProAPO::GetRegistrationProperties(APO_REG_PROPERTIES** ppRegProps) {
    if (ppRegProps == nullptr) return E_POINTER;
    const size_t totalBytes = sizeof(APO_REG_PROPERTIES) + 2u * sizeof(IID);
    auto* props = static_cast<APO_REG_PROPERTIES*>(CoTaskMemAlloc(totalBytes));
    if (props == nullptr) return E_OUTOFMEMORY;

    std::memset(props, 0, totalBytes);
    props->clsid = CLSID_EquiliserProAPO;
    props->Flags = static_cast<APO_FLAG>(APO_FLAG_INPLACE | APO_FLAG_DEFAULT);
    wcsncpy_s(props->szFriendlyName, L"Equiliser Pro Low-Latency DSP APO", _TRUNCATE);
    wcsncpy_s(props->szCopyrightInfo, L"Copyright (c) 2026 Equiliser Pro", _TRUNCATE);
    props->u32MajorVersion = EQ_CORE_VERSION_MAJOR;
    props->u32MinorVersion = EQ_CORE_VERSION_MINOR;
    props->u32MinInputConnections = 1;
    props->u32MaxInputConnections = 1;
    props->u32MinOutputConnections = 1;
    props->u32MaxOutputConnections = 1;
    props->u32MaxInstances = 16;
    props->u32NumAPOInterfaces = 3;
    props->iidAPOInterfaceList[0] = kIID_IAudioProcessingObject;
    props->iidAPOInterfaceList[1] = kIID_IAudioProcessingObjectRT;
    props->iidAPOInterfaceList[2] = kIID_IAudioProcessingObjectConfiguration;

    *ppRegProps = props;
    return S_OK;
}

HRESULT STDMETHODCALLTYPE EquiliserProAPO::Initialize(UINT32 /*cbDataSize*/, BYTE* /*pbyData*/) {
    return S_OK;
}

HRESULT STDMETHODCALLTYPE EquiliserProAPO::IsInputFormatSupported(
#if EQ_APO_HAS_SYSTEM_HEADER
    IAudioMediaType* /*pOppositeFormat*/,
    IAudioMediaType* pRequestedInputFormat,
    IAudioMediaType** ppSupportedInputFormat
#else
    void* /*pOppositeFormat*/,
    void* pRequestedInputFormat,
    void** ppSupportedInputFormat
#endif
) {
    if (pRequestedInputFormat == nullptr || ppSupportedInputFormat == nullptr) {
        return E_POINTER;
    }
    *ppSupportedInputFormat = pRequestedInputFormat;
#if EQ_APO_HAS_SYSTEM_HEADER
    pRequestedInputFormat->AddRef();
#endif
    return S_OK;
}

HRESULT STDMETHODCALLTYPE EquiliserProAPO::IsOutputFormatSupported(
#if EQ_APO_HAS_SYSTEM_HEADER
    IAudioMediaType* /*pOppositeFormat*/,
    IAudioMediaType* pRequestedOutputFormat,
    IAudioMediaType** ppSupportedOutputFormat
#else
    void* /*pOppositeFormat*/,
    void* pRequestedOutputFormat,
    void** ppSupportedOutputFormat
#endif
) {
    if (pRequestedOutputFormat == nullptr || ppSupportedOutputFormat == nullptr) {
        return E_POINTER;
    }
    *ppSupportedOutputFormat = pRequestedOutputFormat;
#if EQ_APO_HAS_SYSTEM_HEADER
    pRequestedOutputFormat->AddRef();
#endif
    return S_OK;
}

HRESULT STDMETHODCALLTYPE EquiliserProAPO::GetInputChannelCount(UINT32* pu32ChannelCount) {
    if (pu32ChannelCount == nullptr) return E_POINTER;
    *pu32ChannelCount = channels_;
    return S_OK;
}

void EquiliserProAPO::SetSampleRateAndParams(double sampleRateHz, const EqCoreParams& params) noexcept {
    sampleRate_ = std::max(sampleRateHz, 8000.0);
    localParams_ = params;
    if (dspHandle_ != nullptr) {
        eq_core_set_sample_rate(dspHandle_, sampleRate_);
        eq_core_set_params(dspHandle_, &localParams_);
    }
}

void EquiliserProAPO::tryRefreshFromSharedMemoryLockFree() noexcept {
    if (shmView_ == nullptr || shmView_->magic != kEquiliserApoShmMagic) {
        return;
    }
    const uint32_t seq1 = shmView_->seqCounter.load(std::memory_order_acquire);
    if ((seq1 & 1u) != 0u || seq1 == lastObservedSeq_) {
        return; // Writer active or unchanged -> never block RT audio thread
    }
    EqCoreParams candidate = shmView_->params;
    const uint32_t seq2 = shmView_->seqCounter.load(std::memory_order_acquire);
    if (seq1 == seq2 && dspHandle_ != nullptr) {
        localParams_ = candidate;
        lastObservedSeq_ = seq2;
        eq_core_set_params(dspHandle_, &localParams_);
    }
}

// REAL-TIME AUDIO ENGINE CALLBACK: Zero heap allocations, zero locks, zero exceptions.
void STDMETHODCALLTYPE EquiliserProAPO::APOProcess(
    UINT32 u32NumInputConnections,
    APO_CONNECTION_PROPERTY** ppInputConnections,
    UINT32 u32NumOutputConnections,
    APO_CONNECTION_PROPERTY** ppOutputConnections) {
    if (u32NumInputConnections == 0u || u32NumOutputConnections == 0u ||
        ppInputConnections == nullptr || ppOutputConnections == nullptr ||
        ppInputConnections[0] == nullptr || ppOutputConnections[0] == nullptr) {
        return;
    }

    APO_CONNECTION_PROPERTY* inConn = ppInputConnections[0];
    APO_CONNECTION_PROPERTY* outConn = ppOutputConnections[0];
    const UINT32 frames = inConn->u32ValidFrameCount;

    outConn->u32ValidFrameCount = frames;
    outConn->u32BufferFlags = inConn->u32BufferFlags;

    if (frames == 0u) {
        return;
    }

    auto* inSamples = reinterpret_cast<float*>(inConn->pBuffer);
    auto* outSamples = reinterpret_cast<float*>(outConn->pBuffer);
    if (inSamples == nullptr || outSamples == nullptr) {
        return;
    }

    if (inConn->u32BufferFlags == BUFFER_SILENT) {
        if (outSamples != inSamples) {
            std::memset(outSamples, 0, static_cast<size_t>(frames) * channels_ * sizeof(float));
        }
        return;
    }

    if (outSamples != inSamples) {
        std::memcpy(outSamples, inSamples, static_cast<size_t>(frames) * channels_ * sizeof(float));
    }

    tryRefreshFromSharedMemoryLockFree();

    if (dspHandle_ != nullptr && channels_ == 2u) {
        eq_core_process_interleaved_f32(dspHandle_, outSamples, frames);
        if (shmView_ != nullptr && shmView_->magic == kEquiliserApoShmMagic) {
            eq_core_get_telemetry(dspHandle_, &shmView_->telemetry);
        }
    }
}

UINT32 STDMETHODCALLTYPE EquiliserProAPO::CalcInputFrames(UINT32 u32OutputFrameCount) {
    return u32OutputFrameCount;
}

UINT32 STDMETHODCALLTYPE EquiliserProAPO::CalcOutputFrames(UINT32 u32InputFrameCount) {
    return u32InputFrameCount;
}

HRESULT STDMETHODCALLTYPE EquiliserProAPO::LockForProcess(
    UINT32 u32NumInputConnections,
    APO_CONNECTION_DESCRIPTOR** ppInputConnections,
    UINT32 u32NumOutputConnections,
    APO_CONNECTION_DESCRIPTOR** ppOutputConnections) {
    if (u32NumInputConnections != 1u || u32NumOutputConnections != 1u ||
        ppInputConnections == nullptr || ppOutputConnections == nullptr) {
        return E_INVALIDARG;
    }
    locked_.store(true, std::memory_order_release);
    return S_OK;
}

HRESULT STDMETHODCALLTYPE EquiliserProAPO::UnlockForProcess() {
    locked_.store(false, std::memory_order_release);
    return S_OK;
}

// Standard Windows COM DLL Entry Points
BOOL APIENTRY DllMain(HMODULE hModule, DWORD ulReasonForCall, LPVOID /*lpReserved*/) {
    if (ulReasonForCall == DLL_PROCESS_ATTACH) {
        gModuleHandle = hModule;
        DisableThreadLibraryCalls(hModule);
    }
    return TRUE;
}

STDAPI DllCanUnloadNow() {
    return (gDllRefCount.load(std::memory_order_acquire) == 0u) ? S_OK : S_FALSE;
}

STDAPI DllGetClassObject(REFCLSID rclsid, REFIID riid, LPVOID* ppv) {
    if (ppv == nullptr) return E_POINTER;
    *ppv = nullptr;
    if (!IsEqualCLSID(rclsid, CLSID_EquiliserProAPO)) {
        return CLASS_E_CLASSNOTAVAILABLE;
    }
    auto* factory = new (std::nothrow) EquiliserApoClassFactory();
    if (factory == nullptr) return E_OUTOFMEMORY;
    const HRESULT hr = factory->QueryInterface(riid, ppv);
    factory->Release();
    return hr;
}

STDAPI DllRegisterServer() {
    WCHAR modulePath[MAX_PATH] = {};
    if (gModuleHandle == nullptr || GetModuleFileNameW(gModuleHandle, modulePath, MAX_PATH) == 0) {
        return E_FAIL;
    }
    HKEY clsidKey = nullptr;
    const wchar_t* subKey = L"CLSID\\{A7E914C2-58B3-4F6E-91D4-7B82C3E10505}\\InprocServer32";
    if (RegCreateKeyExW(HKEY_CLASSES_ROOT, subKey, 0, nullptr, 0, KEY_WRITE, nullptr, &clsidKey, nullptr) != ERROR_SUCCESS) {
        return SELFREG_E_CLASS;
    }
    const DWORD pathBytes = static_cast<DWORD>((wcslen(modulePath) + 1) * sizeof(WCHAR));
    const LSTATUS setPath = RegSetValueExW(clsidKey, nullptr, 0, REG_SZ, reinterpret_cast<const BYTE*>(modulePath), pathBytes);
    const wchar_t* threading = L"Both";
    const LSTATUS setThread = RegSetValueExW(clsidKey, L"ThreadingModel", 0, REG_SZ, reinterpret_cast<const BYTE*>(threading), sizeof(L"Both"));
    RegCloseKey(clsidKey);
    if (setPath != ERROR_SUCCESS || setThread != ERROR_SUCCESS) {
        return SELFREG_E_CLASS;
    }
    return S_OK;
}

STDAPI DllUnregisterServer() {
    RegDeleteTreeW(HKEY_CLASSES_ROOT, L"CLSID\\{A7E914C2-58B3-4F6E-91D4-7B82C3E10505}");
    return S_OK;
}
