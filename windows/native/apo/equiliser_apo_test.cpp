#include "equiliser_apo.h"

#include <chrono>
#include <cmath>
#include <cstdio>
#include <vector>

typedef HRESULT(STDAPICALLTYPE* DllGetClassObjectFn)(REFCLSID, REFIID, LPVOID*);

int main(int argc, char** argv) {
    const char* dllPath = (argc > 1) ? argv[1] : "EquiliserProAPO.dll";
    HMODULE mod = LoadLibraryA(dllPath);
    if (!mod) {
        std::fprintf(stderr, "FAIL: Could not load %s (err=%lu)\n", dllPath, GetLastError());
        return 1;
    }

    auto getClassObject = reinterpret_cast<DllGetClassObjectFn>(GetProcAddress(mod, "DllGetClassObject"));
    if (!getClassObject) {
        std::fprintf(stderr, "FAIL: DllGetClassObject export missing\n");
        FreeLibrary(mod);
        return 1;
    }

    IClassFactory* factory = nullptr;
    HRESULT hr = getClassObject(CLSID_EquiliserProAPO, IID_IClassFactory, reinterpret_cast<void**>(&factory));
    if (FAILED(hr) || !factory) {
        std::fprintf(stderr, "FAIL: DllGetClassObject returned 0x%08lx\n", static_cast<unsigned long>(hr));
        FreeLibrary(mod);
        return 1;
    }

    IAudioProcessingObject* apo = nullptr;
    hr = factory->CreateInstance(nullptr, kIID_IAudioProcessingObject, reinterpret_cast<void**>(&apo));
    factory->Release();
    if (FAILED(hr) || !apo) {
        std::fprintf(stderr, "FAIL: CreateInstance(IAudioProcessingObject) failed\n");
        FreeLibrary(mod);
        return 1;
    }

    LONGLONG latencyHns = 0;
    hr = apo->GetLatency(&latencyHns);
    const double latencyMs = static_cast<double>(latencyHns) / 10000.0;
    if (FAILED(hr) || latencyMs >= 5.0) {
        std::fprintf(stderr, "FAIL: APO latency %.3f ms exceeds 5.0 ms budget\n", latencyMs);
        apo->Release();
        FreeLibrary(mod);
        return 1;
    }

    IAudioProcessingObjectRT* apoRt = nullptr;
    hr = apo->QueryInterface(kIID_IAudioProcessingObjectRT, reinterpret_cast<void**>(&apoRt));
    if (FAILED(hr) || !apoRt) {
        std::fprintf(stderr, "FAIL: QueryInterface(IAudioProcessingObjectRT) failed\n");
        apo->Release();
        FreeLibrary(mod);
        return 1;
    }

    // Benchmark 1 second of 48 kHz stereo audio in 128-frame (2.67 ms) real-time blocks
    constexpr UINT32 kBlockFrames = 128u;
    constexpr int kBlocks = 375; // 1.0 second of audio
    std::vector<float> buf(kBlockFrames * 2u, 0.0f);
    for (UINT32 i = 0; i < kBlockFrames; ++i) {
        const float s = 0.25f * std::sin(2.0f * 3.14159265f * 1000.0f * static_cast<float>(i) / 48000.0f);
        buf[i * 2u] = s;
        buf[i * 2u + 1u] = s;
    }

    APO_CONNECTION_PROPERTY conn{};
    conn.pBuffer = reinterpret_cast<UINT_PTR>(buf.data());
    conn.u32ValidFrameCount = kBlockFrames;
    conn.u32BufferFlags = BUFFER_VALID;
    APO_CONNECTION_PROPERTY* connPtr = &conn;

    const auto start = std::chrono::steady_clock::now();
    for (int b = 0; b < kBlocks; ++b) {
        apoRt->APOProcess(1u, &connPtr, 1u, &connPtr);
    }
    const auto end = std::chrono::steady_clock::now();
    const double elapsedMs = std::chrono::duration<double, std::milli>(end - start).count();
    const double cpuPct = (elapsedMs / 1000.0) * 100.0;

    std::printf("PASS EquiliserProAPO.dll: latency=%.3f ms (<5ms), 1s-audio CPU=%.3f%% (elapsed=%.2f ms)\n",
                latencyMs, cpuPct, elapsedMs);

    apoRt->Release();
    apo->Release();
    FreeLibrary(mod);
    return (elapsedMs < 250.0) ? 0 : 1;
}
