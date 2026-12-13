import AppKit
import Darwin
import Security
import SwiftUI

#if !DEBUG
private enum BundleIntegrityVerifier {
    private typealias PtraceFn = @convention(c) (CInt, pid_t, UnsafeMutablePointer<Int8>?, CInt) -> CInt
    private static let rtldDefault = UnsafeMutableRawPointer(bitPattern: -2)
    private static let ptDenyAttach: CInt = 31

    static func enforce() {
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

@main
struct EquiliserMenuBarApp: App {
    @StateObject private var viewModel = MenuBarViewModel()

    init() {
        #if !DEBUG
        BundleIntegrityVerifier.enforce()
        #endif
        NSApplication.shared.setActivationPolicy(.accessory)
    }

    var body: some Scene {
        MenuBarExtra(
            "Equiliser Pro v1.0.1",
            systemImage: viewModel.isAutoCallActive
                ? "phone.wave.2.fill"
                : (viewModel.config.dspEnabled ? "slider.vertical.3" : "slider.horizontal.2.square")
        ) {
            MenuBarPopoverView(viewModel: viewModel)
        }
        .menuBarExtraStyle(.window)
    }
}
