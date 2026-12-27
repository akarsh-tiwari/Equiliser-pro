import AppKit
import EquiliserCore
import Foundation

/// Floating non-activating macOS Global Hotkey HUD panel (`⌘⌥J`).
/// Lets users switch presets, tweak Bass, toggle AI Mode, and bump Volume Boost
/// without leaving Spotify, YouTube, or fullscreen games.
@MainActor
public final class MacGlobalHotkeyHudController: NSObject {

    public struct HudActions {
        public let onCyclePreset: () -> Void
        public let onAdjustBass: (Double) -> Void
        public let onToggleAiAdaptive: () -> Void
        public let onAdjustVolumeBoost: (Double) -> Void
        public let onToggleDsp: () -> Void

        public init(
            onCyclePreset: @escaping () -> Void,
            onAdjustBass: @escaping (Double) -> Void,
            onToggleAiAdaptive: @escaping () -> Void,
            onAdjustVolumeBoost: @escaping (Double) -> Void,
            onToggleDsp: @escaping () -> Void
        ) {
            self.onCyclePreset = onCyclePreset
            self.onAdjustBass = onAdjustBass
            self.onToggleAiAdaptive = onToggleAiAdaptive
            self.onAdjustVolumeBoost = onAdjustVolumeBoost
            self.onToggleDsp = onToggleDsp
        }
    }

    private var panel: NSPanel?
    private var titleLabel: NSTextField?
    private var statusLabel: NSTextField?
    private var autoHideTimer: Timer?
    private var actions: HudActions?

    public func toggleHud(
        presetName: String,
        bassPercent: Double,
        aiEnabled: Bool,
        volumeBoostPercent: Double,
        dspEnabled: Bool,
        actions: HudActions
    ) {
        self.actions = actions
        if let existing = panel, existing.isVisible {
            hideHud()
            return
        }
        showOrUpdate(
            presetName: presetName,
            bassPercent: bassPercent,
            aiEnabled: aiEnabled,
            volumeBoostPercent: volumeBoostPercent,
            dspEnabled: dspEnabled,
            actions: actions
        )
    }

    public func showOrUpdate(
        presetName: String,
        bassPercent: Double,
        aiEnabled: Bool,
        volumeBoostPercent: Double,
        dspEnabled: Bool,
        actions: HudActions
    ) {
        self.actions = actions
        ensurePanelCreated()
        titleLabel?.stringValue = dspEnabled ? "Equiliser Pro • \(presetName)" : "Equiliser Pro • BYPASSED"
        statusLabel?.stringValue = String(
            format: "Bass %.0f%%  •  AI %@  •  Vol %.0f%%",
            bassPercent,
            aiEnabled ? "ON" : "OFF",
            volumeBoostPercent
        )

        if let p = panel, let screen = NSScreen.main {
            let frame = screen.visibleFrame
            let w: CGFloat = 340
            let h: CGFloat = 112
            let origin = NSPoint(
                x: frame.midX - w / 2.0,
                y: frame.minY + 96.0
            )
            p.setFrame(NSRect(origin: origin, size: NSSize(width: w, height: h)), display: true)
            p.orderFrontRegardless()
        }
        scheduleAutoHide()
    }

    public func hideHud() {
        autoHideTimer?.invalidate()
        autoHideTimer = nil
        panel?.orderOut(nil)
    }

    private func scheduleAutoHide() {
        autoHideTimer?.invalidate()
        autoHideTimer = Timer.scheduledTimer(withTimeInterval: 5.5, repeats: false) { [weak self] _ in
            Task { @MainActor in
                self?.panel?.orderOut(nil)
            }
        }
    }

    private func ensurePanelCreated() {
        if panel != nil { return }
        let p = NSPanel(
            contentRect: NSRect(x: 0, y: 0, width: 340, height: 112),
            styleMask: [.nonactivatingPanel, .borderless],
            backing: .buffered,
            defer: false
        )
        p.level = .floating
        p.isOpaque = false
        p.backgroundColor = .clear
        p.hasShadow = true
        p.collectionBehavior = [.canJoinAllSpaces, .fullScreenAuxiliary]

        let blur = NSVisualEffectView(frame: NSRect(x: 0, y: 0, width: 340, height: 112))
        blur.material = .hudWindow
        blur.blendingMode = .behindWindow
        blur.state = .active
        blur.wantsLayer = true
        blur.layer?.cornerRadius = 16
        blur.layer?.borderWidth = 1
        blur.layer?.borderColor = NSColor.white.withAlphaComponent(0.18).cgColor

        let title = NSTextField(labelWithString: "Equiliser Pro HUD")
        title.font = NSFont.systemFont(ofSize: 13, weight: .bold)
        title.textColor = .white
        title.frame = NSRect(x: 14, y: 80, width: 312, height: 20)
        blur.addSubview(title)
        titleLabel = title

        let status = NSTextField(labelWithString: "Bass 0% • AI OFF • Vol 100%")
        status.font = NSFont.monospacedDigitSystemFont(ofSize: 11, weight: .medium)
        status.textColor = NSColor.white.withAlphaComponent(0.82)
        status.frame = NSRect(x: 14, y: 58, width: 312, height: 18)
        blur.addSubview(status)
        statusLabel = status

        let specs: [(String, Selector, CGFloat)] = [
            ("Preset", #selector(handleCyclePreset), 14),
            ("Bass+", #selector(handleBassUp), 77),
            ("AI", #selector(handleToggleAi), 140),
            ("Vol+", #selector(handleBoostUp), 203),
            ("Power", #selector(handleToggleDsp), 266)
        ]
        for (label, sel, x) in specs {
            let btn = NSButton(title: label, target: self, action: sel)
            btn.bezelStyle = .rounded
            btn.frame = NSRect(x: x, y: 14, width: 58, height: 32)
            blur.addSubview(btn)
        }

        p.contentView = blur
        panel = p
    }

    @objc private func handleCyclePreset() {
        actions?.onCyclePreset()
        scheduleAutoHide()
    }

    @objc private func handleBassUp() {
        actions?.onAdjustBass(10.0)
        scheduleAutoHide()
    }

    @objc private func handleToggleAi() {
        actions?.onToggleAiAdaptive()
        scheduleAutoHide()
    }

    @objc private func handleBoostUp() {
        actions?.onAdjustVolumeBoost(15.0)
        scheduleAutoHide()
    }

    @objc private func handleToggleDsp() {
        actions?.onToggleDsp()
        scheduleAutoHide()
    }
}
