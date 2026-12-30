import AppKit
import Combine
import Darwin
import EquiliserAUv3
import EquiliserCore
import Security
import SwiftUI

#if !DEBUG
private enum BundleIntegrityVerifier {
    private typealias PtraceFn = @convention(c) (CInt, pid_t, UnsafeMutablePointer<Int8>?, CInt) -> CInt
    private static let ptDenyAttach: CInt = 31

    static func enforce() {
        let rtldDefault = UnsafeMutableRawPointer(bitPattern: -2)
        if let sym = dlsym(rtldDefault, "ptrace") {
            let fn = unsafeBitCast(sym, to: PtraceFn.self)
            _ = fn(ptDenyAttach, 0, nil, 0)
        }
        if isTraced() || !hasValidSignature() {
            _exit(1)
        }
    }

    private static func isTraced() -> Bool {
        var info = kinfo_proc()
        var size = MemoryLayout<kinfo_proc>.stride
        var mib: [Int32] = [CTL_KERN, KERN_PROC, KERN_PROC_PID, getpid()]
        guard sysctl(&mib, UInt32(mib.count), &info, &size, nil, 0) == 0 else { return false }
        return (info.kp_proc.p_flag & P_TRACED) != 0
    }

    private static func hasValidSignature() -> Bool {
        var selfCode: SecCode?
        guard SecCodeCopySelf(SecCSFlags(), &selfCode) == errSecSuccess,
              let code = selfCode else {
            return false
        }
        return SecCodeCheckValidity(code, SecCSFlags(), nil) == errSecSuccess
    }
}
#endif

@MainActor
final class EquiliserAppDelegate: NSObject, NSApplicationDelegate {
    weak var store: EquiliserStore?
    private var pendingOpenedURLs: [URL] = []
    let bezelGlowController = MacBezelEdgeGlowController()
    private var cancellables = Set<AnyCancellable>()
    private var closeObserver: NSObjectProtocol?
    private var sleepObserver: NSObjectProtocol?
    private var wakeObserver: NSObjectProtocol?
    private var lockObserver: NSObjectProtocol?
    private var unlockObserver: NSObjectProtocol?
    private var occlusionObserver: NSObjectProtocol?
    private var minimizeObserver: NSObjectProtocol?
    private var deminiaturizeObserver: NSObjectProtocol?
    private var cmdQMonitor: Any?

    func bind(store: EquiliserStore) {
        guard self.store == nil else { return }
        self.store = store
        if !pendingOpenedURLs.isEmpty {
            let queued = pendingOpenedURLs
            pendingOpenedURLs.removeAll()
            for url in queued {
                store.handleIncomingOpenURL(url)
            }
        }

        Publishers.CombineLatest(store.$config, store.visualizerModel.$frame)
            .receive(on: RunLoop.main)
            .sink { [weak self] cfg, frame in
                guard cfg.edgeLightingEnabled && cfg.edgeOverlayOverOtherApps else {
                    self?.bezelGlowController.detach()
                    return
                }
                self?.bezelGlowController.sync(config: cfg, frame: frame)
            }
            .store(in: &cancellables)

        occlusionObserver = NotificationCenter.default.addObserver(
            forName: NSWindow.didChangeOcclusionStateNotification,
            object: nil,
            queue: .main
        ) { [weak self] _ in
            Task { @MainActor in self?.store?.refreshUiActivityState() }
        }
        minimizeObserver = NotificationCenter.default.addObserver(
            forName: NSWindow.willMiniaturizeNotification,
            object: nil,
            queue: .main
        ) { [weak self] _ in
            Task { @MainActor in self?.store?.refreshUiActivityState() }
        }
        deminiaturizeObserver = NotificationCenter.default.addObserver(
            forName: NSWindow.didDeminiaturizeNotification,
            object: nil,
            queue: .main
        ) { [weak self] _ in
            Task { @MainActor in self?.store?.refreshUiActivityState() }
        }

        let wsCenter = NSWorkspace.shared.notificationCenter
        sleepObserver = wsCenter.addObserver(
            forName: NSWorkspace.screensDidSleepNotification,
            object: nil,
            queue: .main
        ) { [weak self] _ in
            Task { @MainActor in
                self?.bezelGlowController.setDisplayAwake(false)
                self?.store?.setDisplayAwake(false)
            }
        }
        wakeObserver = wsCenter.addObserver(
            forName: NSWorkspace.screensDidWakeNotification,
            object: nil,
            queue: .main
        ) { [weak self] _ in
            Task { @MainActor in
                self?.bezelGlowController.setDisplayAwake(true)
                self?.store?.setDisplayAwake(true)
            }
        }

        let distCenter = DistributedNotificationCenter.default()
        lockObserver = distCenter.addObserver(
            forName: Notification.Name("com.apple.screenIsLocked"),
            object: nil,
            queue: .main
        ) { [weak self] _ in
            Task { @MainActor in
                self?.bezelGlowController.setDisplayAwake(false)
                self?.store?.setDisplayAwake(false)
            }
        }
        unlockObserver = distCenter.addObserver(
            forName: Notification.Name("com.apple.screenIsUnlocked"),
            object: nil,
            queue: .main
        ) { [weak self] _ in
            Task { @MainActor in
                self?.bezelGlowController.setDisplayAwake(true)
                self?.store?.setDisplayAwake(true)
            }
        }

        closeObserver = NotificationCenter.default.addObserver(
            forName: NSWindow.willCloseNotification,
            object: nil,
            queue: .main
        ) { [weak self] note in
            Task { @MainActor in
                guard let self = self,
                      let store = self.store,
                      let closingWindow = note.object as? NSWindow,
                      closingWindow.canBecomeMain,
                      closingWindow.sheetParent == nil else { return }
                if store.config.permanentBackgroundMode {
                    let remainingStudioWindows = NSApp.windows.filter { win in
                        win !== closingWindow && win.isVisible && win.canBecomeMain && win.sheetParent == nil
                    }
                    if remainingStudioWindows.isEmpty {
                        NSApp.setActivationPolicy(.accessory)
                    }
                }
                store.refreshUiActivityState()
            }
        }

        cmdQMonitor = NSEvent.addLocalMonitorForEvents(matching: .keyDown) { [weak self] event in
            let flags = event.modifierFlags.intersection(.deviceIndependentFlagsMask)
            if flags == .command && event.charactersIgnoringModifiers?.lowercased() == "q" {
                if self?.store?.config.permanentBackgroundMode == true {
                    for win in NSApp.windows where win.isVisible && win.canBecomeMain {
                        win.close()
                    }
                    NSApp.setActivationPolicy(.accessory)
                    return nil
                }
            }
            return event
        }
    }

    func application(_ application: NSApplication, open urls: [URL]) {
        if let store = store {
            for url in urls {
                store.handleIncomingOpenURL(url)
            }
        } else {
            pendingOpenedURLs.append(contentsOf: urls)
        }
    }

    func applicationDidFinishLaunching(_ notification: Notification) {
        let hasVisibleStudio = NSApp.windows.contains { $0.isVisible && $0.canBecomeMain }
        if hasVisibleStudio {
            NSApp.setActivationPolicy(.regular)
            NSApp.activate()
        } else {
            NSApp.setActivationPolicy(.accessory)
        }
    }

    func applicationShouldHandleReopen(_ sender: NSApplication, hasVisibleWindows flag: Bool) -> Bool {
        NSApp.setActivationPolicy(.regular)
        for win in NSApp.windows where win.canBecomeMain {
            win.makeKeyAndOrderFront(nil)
        }
        NSApp.activate()
        return true
    }

    func applicationShouldTerminateAfterLastWindowClosed(_ sender: NSApplication) -> Bool {
        guard let store = store else { return true }
        return !store.config.permanentBackgroundMode
    }

    func applicationWillTerminate(_ notification: Notification) {
        if let obs = closeObserver {
            NotificationCenter.default.removeObserver(obs)
            closeObserver = nil
        }
        let wsCenter = NSWorkspace.shared.notificationCenter
        if let obs = sleepObserver { wsCenter.removeObserver(obs); sleepObserver = nil }
        if let obs = wakeObserver { wsCenter.removeObserver(obs); wakeObserver = nil }
        let distCenter = DistributedNotificationCenter.default()
        if let obs = lockObserver { distCenter.removeObserver(obs); lockObserver = nil }
        if let obs = unlockObserver { distCenter.removeObserver(obs); unlockObserver = nil }
        if let obs = occlusionObserver { NotificationCenter.default.removeObserver(obs); occlusionObserver = nil }
        if let obs = minimizeObserver { NotificationCenter.default.removeObserver(obs); minimizeObserver = nil }
        if let obs = deminiaturizeObserver { NotificationCenter.default.removeObserver(obs); deminiaturizeObserver = nil }
        if let monitor = cmdQMonitor {
            NSEvent.removeMonitor(monitor)
            cmdQMonitor = nil
        }
        bezelGlowController.detach()
        store?.shutdownForTermination()
    }
}

@main
struct EquiliserMacApp: App {
    @NSApplicationDelegateAdaptor(EquiliserAppDelegate.self) private var appDelegate
    @StateObject private var store = EquiliserStore()

    init() {
        #if !DEBUG
        BundleIntegrityVerifier.enforce()
        #endif
        EquiliserAUv3Registry.registerInProcess()
    }

    var body: some Scene {
        Window("Equiliser Pro v1.1.2 (Apple Silicon vDSP)", id: "studio") {
            SafariTranslucentMainView(store: store)
                .frame(minWidth: 1020, minHeight: 700)
                .onAppear {
                    appDelegate.bind(store: store)
                    NSApp.setActivationPolicy(.regular)
                    NSApp.activate()
                    store.refreshUiActivityState()
                }
        }
        .windowStyle(.hiddenTitleBar)

        MenuBarExtra(
            "Equiliser Pro",
            systemImage: store.isCallClarityActive
                ? "phone.wave.2.fill"
                : (store.config.dspEnabled ? "waveform.circle.fill" : "waveform.circle"),
            isInserted: Binding(
                get: { store.config.permanentBackgroundMode },
                set: { newValue in
                    guard store.config.permanentBackgroundMode != newValue else { return }
                    Task { @MainActor in
                        store.setKeepAliveInMenuBar(newValue)
                    }
                }
            )
        ) {
            StatsMenuBarPopoverView(store: store)
        }
        .menuBarExtraStyle(.window)
    }
}

private struct StatsMenuBarPopoverView: View {
    @ObservedObject var store: EquiliserStore
    @Environment(\.openWindow) private var openWindow

    var body: some View {
        let tokens = store.themeTokens
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    HStack(spacing: 6) {
                        Text(store.tr("app_title"))
                            .font(.system(size: 13, weight: .heavy, design: .rounded))
                        Text(DspConstants.aboutVersionDisplay)
                            .font(.system(size: 9.5, weight: .bold))
                            .padding(.horizontal, 6)
                            .padding(.vertical, 2)
                            .background(Capsule().fill(tokens.accentPrimary.opacity(0.18)))
                            .foregroundStyle(tokens.accentPrimary)
                    }
                    Text("\(store.connectedOutput.deviceName) • \(store.connectedOutput.profile.displayName)")
                        .font(.system(size: 10.5))
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
                Spacer()

                Button {
                    store.toggleAppLanguage()
                } label: {
                    Text(store.config.appLanguage.shortBadge)
                        .font(.system(size: 10, weight: .bold))
                        .padding(.horizontal, 7)
                        .padding(.vertical, 3)
                        .background(Capsule().fill(Color.secondary.opacity(0.15)))
                }
                .buttonStyle(.plain)

                Text(store.isAutoIdleSleeping ? "15m Idle" : (store.isCallClarityActive ? "Call Boost" : ((store.isSilenceGateSleeping || store.isAppNapActive) ? "0 mW Idle" : "vDSP 64-bit")))
                    .font(.system(size: 10, weight: .bold, design: .monospaced))
                    .padding(.horizontal, 7)
                    .padding(.vertical, 3)
                    .background(Capsule().fill(tokens.accentSecondary.opacity(0.18)))
                    .foregroundStyle(tokens.accentSecondary)
            }

            Toggle("Master DSP Equalizer Active", isOn: Binding(
                get: { store.config.dspEnabled },
                set: { store.setDspEnabled($0) }
            ))
            .toggleStyle(.switch)
            .font(.system(size: 12, weight: .semibold))

            if #available(macOS 14.2, *) {
                Toggle("Driverless System DSP Active", isOn: Binding(
                    get: { store.isSystemLoopbackActive },
                    set: { _ in store.toggleSystemLoopback() }
                ))
                .toggleStyle(.switch)
                .font(.system(size: 12, weight: .semibold))
            }

            Toggle(store.tr("smart_auto_title"), isOn: Binding(
                get: { store.config.autoGenrePresetMode },
                set: { store.setAutoGenrePresetMode($0) }
            ))
            .toggleStyle(.switch)
            .font(.system(size: 11.5, weight: .medium))

            // Quick Menu Bar Bass Boost & Preamp Sliders
            VStack(spacing: 4) {
                HStack {
                    Text(store.tr("bass_boost"))
                        .font(.system(size: 10.5))
                    Slider(
                        value: Binding(get: { store.config.bassBoostPercent }, set: { store.setBassBoost($0) }),
                        in: 0...100
                    )
                    .controlSize(.small)
                    Text("\(Int(store.config.bassBoostPercent))%")
                        .font(.system(size: 10, design: .monospaced))
                        .frame(width: 32, alignment: .trailing)
                }
                HStack {
                    Text(store.tr("preamp_gain"))
                        .font(.system(size: 10.5))
                    Slider(
                        value: Binding(get: { store.config.preampDb }, set: { store.setPreampDb($0) }),
                        in: DspConstants.minPreampDb...DspConstants.maxPreampDb
                    )
                    .controlSize(.small)
                    Text(String(format: "%+.1f", store.effectivePreampDb))
                        .font(.system(size: 10, design: .monospaced))
                        .frame(width: 32, alignment: .trailing)
                }
            }

            HStack {
                Text(store.config.autoGenrePresetMode ? "Adaptive" : "Preset")
                    .font(.system(size: 11))
                    .foregroundStyle(.secondary)
                Spacer()
                Menu {
                    ForEach(store.allPresets) { preset in
                        Button(preset.name) {
                            store.selectPreset(preset.id)
                        }
                    }
                } label: {
                    Text(store.config.autoGenrePresetMode ? store.adaptiveModeLabel : (store.activePreset?.name ?? "Custom"))
                        .font(.system(size: 11, weight: .semibold))
                        .foregroundStyle(tokens.accentPrimary)
                        .lineLimit(1)
                }
            }

            HStack(spacing: 8) {
                Toggle("Karaoke", isOn: Binding(
                    get: { store.config.karaokeEnabled },
                    set: { store.setKaraokeEnabled($0) }
                ))
                .toggleStyle(.checkbox)
                .font(.system(size: 11))

                Spacer()

                Menu {
                    Button("15 min") { store.startSleepTimer(minutes: 15) }
                    Button("30 min") { store.startSleepTimer(minutes: 30) }
                    Button("60 min") { store.startSleepTimer(minutes: 60) }
                    if store.sleepRemainingSeconds > 0 {
                        Divider()
                        Button("Cancel Sleep Timer") { store.cancelSleepTimer() }
                    }
                } label: {
                    Label(
                        store.sleepRemainingSeconds > 0 ? "Sleep \(store.sleepFormattedRemaining)" : store.tr("sleep_timer"),
                        systemImage: "moon.zzz.fill"
                    )
                    .font(.system(size: 10.5, weight: .semibold))
                }
            }

            Divider()

            VStack(alignment: .leading, spacing: 5) {
                Toggle("Keep running in Menu Bar", isOn: Binding(
                    get: { store.config.permanentBackgroundMode },
                    set: { store.setKeepAliveInMenuBar($0) }
                ))
                .font(.system(size: 11))

                Toggle("Launch at Login", isOn: Binding(
                    get: { store.config.launchAtLogin },
                    set: { store.setLaunchAtLogin($0) }
                ))
                .font(.system(size: 11))
            }

            Divider()

            HStack {
                Button {
                    NSApp.setActivationPolicy(.regular)
                    openWindow(id: "studio")
                    NSApp.activate()
                } label: {
                    Label("Open Studio", systemImage: "slider.horizontal.3")
                        .font(.system(size: 11.5, weight: .semibold))
                }
                .buttonStyle(.borderedProminent)
                .tint(tokens.accentPrimary)

                Button(store.tr("quick_guide")) {
                    NSApp.setActivationPolicy(.regular)
                    openWindow(id: "studio")
                    store.openSetupGuide()
                    NSApp.activate()
                }
                .font(.system(size: 11))

                Button {
                    if store.hasPendingUpdate {
                        store.openPendingUpdateDownload()
                    } else {
                        store.checkForUpdatesViaSparkle()
                    }
                } label: {
                    HStack(spacing: 4) {
                        if store.hasPendingUpdate {
                            Circle()
                                .fill(Color.orange)
                                .frame(width: 6, height: 6)
                        }
                        Text(store.hasPendingUpdate ? "Update" : "Updates")
                    }
                }
                .font(.system(size: 11))

                Spacer()

                Button("Quit") {
                    NSApplication.shared.terminate(nil)
                }
                .font(.system(size: 11.5))
            }
        }
        .padding(14)
        .frame(width: 335)
        .onAppear {
            store.setMenuBarPopoverVisible(true)
        }
        .onDisappear {
            store.setMenuBarPopoverVisible(false)
        }
    }
}
