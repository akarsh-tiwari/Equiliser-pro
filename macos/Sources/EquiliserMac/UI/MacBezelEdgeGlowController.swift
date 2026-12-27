import AppKit
import EquiliserCore
import SwiftUI

@MainActor
private final class BezelOverlayState: ObservableObject {
    @Published var config: PersistedDspConfig
    @Published var frame: VisualizerFrame

    init(config: PersistedDspConfig, frame: VisualizerFrame) {
        self.config = config
        self.frame = frame
    }
}

private struct BezelOverlayContentView: View {
    @ObservedObject var state: BezelOverlayState

    var body: some View {
        MacEdgeGlowBorderView(
            config: state.config,
            frame: state.frame,
            cornerRadius: 16
        )
    }
}

/// Click-through full-screen bezel border overlay controller attached during active audio playback.
@MainActor
public final class MacBezelEdgeGlowController {

    private var overlayPanel: NSPanel?
    private var overlayState: BezelOverlayState?
    private var isDisplayAwake: Bool = true

    public init() {}

    public func setDisplayAwake(_ awake: Bool) {
        isDisplayAwake = awake
        if !awake {
            detach()
        }
    }

    public func sync(config: PersistedDspConfig, frame: VisualizerFrame) {
        let shouldShow = isDisplayAwake &&
            config.edgeLightingEnabled &&
            config.edgeOverlayOverOtherApps &&
            frame.isAudioActive

        guard shouldShow, let screen = NSScreen.main else {
            detach()
            return
        }

        if let panel = overlayPanel, let state = overlayState {
            if panel.frame != screen.frame {
                panel.setFrame(screen.frame, display: false)
            }
            if state.config != config {
                state.config = config
            }
            state.frame = frame
        } else {
            createPanel(for: screen, config: config, frame: frame)
        }
    }

    private func createPanel(for screen: NSScreen, config: PersistedDspConfig, frame: VisualizerFrame) {
        let panel = NSPanel(
            contentRect: screen.frame,
            styleMask: [.borderless, .nonactivatingPanel],
            backing: .buffered,
            defer: false
        )
        panel.isOpaque = false
        panel.backgroundColor = .clear
        panel.hasShadow = false
        panel.isMovable = false
        panel.hidesOnDeactivate = false
        panel.ignoresMouseEvents = true
        panel.level = .statusBar
        panel.collectionBehavior = [.canJoinAllSpaces, .fullScreenAuxiliary, .stationary, .ignoresCycle]

        let state = BezelOverlayState(config: config, frame: frame)
        let host = NSHostingView(rootView: BezelOverlayContentView(state: state))
        host.wantsLayer = true
        host.layer?.backgroundColor = NSColor.clear.cgColor
        host.frame = CGRect(origin: .zero, size: screen.frame.size)
        host.autoresizingMask = [.width, .height]
        panel.contentView = host
        panel.orderFrontRegardless()

        self.overlayPanel = panel
        self.overlayState = state
    }

    public func detach() {
        guard let panel = overlayPanel else { return }
        panel.orderOut(nil)
        panel.close()
        overlayPanel = nil
        overlayState = nil
    }
}
