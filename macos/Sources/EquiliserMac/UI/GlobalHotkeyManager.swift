import Carbon
import EquiliserCore
import Foundation

/// System-wide Carbon `RegisterEventHotKey` shortcut controller requiring no Accessibility prompt.
public final class GlobalHotkeyManager: @unchecked Sendable {

    public enum Action: UInt32, CaseIterable, Sendable {
        case toggleBypass = 1
        case toggleSurround = 2
        case toggleNightMode = 3
        case cyclePreset = 4
        case toggleHud = 5
    }

    private var hotKeyRefs: [EventHotKeyRef?] = []
    private var eventHandlerRef: EventHandlerRef?
    private var onTrigger: (@Sendable (Action) -> Void)?

    public init() {}

    deinit {
        unregisterAll()
    }

    public func register(bindings: GlobalHotkeyBindings, onTrigger: @escaping @Sendable (Action) -> Void) {
        unregisterAll()
        self.onTrigger = onTrigger
        guard bindings.enabled else { return }

        var eventType = EventTypeSpec(
            eventClass: OSType(kEventClassKeyboard),
            eventKind: UInt32(kEventHotKeyPressed)
        )
        let selfPtr = Unmanaged.passUnretained(self).toOpaque()
        InstallEventHandler(
            GetApplicationEventTarget(),
            { _, event, userData -> OSStatus in
                guard let userData = userData, let event = event else { return noErr }
                var hotKeyID = EventHotKeyID()
                let status = GetEventParameter(
                    event,
                    EventParamName(kEventParamDirectObject),
                    EventParamType(typeEventHotKeyID),
                    nil,
                    MemoryLayout<EventHotKeyID>.size,
                    nil,
                    &hotKeyID
                )
                if status == noErr, let action = Action(rawValue: hotKeyID.id) {
                    let mgr = Unmanaged<GlobalHotkeyManager>.fromOpaque(userData).takeUnretainedValue()
                    DispatchQueue.main.async {
                        mgr.onTrigger?(action)
                    }
                }
                return noErr
            },
            1,
            &eventType,
            selfPtr,
            &eventHandlerRef
        )

        registerSingle(shortcut: bindings.toggleBypass, action: .toggleBypass)
        registerSingle(shortcut: bindings.toggleSurround, action: .toggleSurround)
        registerSingle(shortcut: bindings.toggleNightMode, action: .toggleNightMode)
        registerSingle(shortcut: bindings.cyclePreset, action: .cyclePreset)
        registerSingle(shortcut: "cmd+opt+e", action: .toggleHud)
    }

    public func unregisterAll() {
        for ref in hotKeyRefs {
            if let ref = ref {
                UnregisterEventHotKey(ref)
            }
        }
        hotKeyRefs.removeAll()
        if let handler = eventHandlerRef {
            RemoveEventHandler(handler)
            eventHandlerRef = nil
        }
    }

    private func registerSingle(shortcut: String, action: Action) {
        guard let (keyCode, modifiers) = Self.parseShortcut(shortcut) else { return }
        let hotKeyID = EventHotKeyID(signature: OSType(0x45514C5A), id: action.rawValue) // 'EQLZ'
        var ref: EventHotKeyRef?
        let status = RegisterEventHotKey(
            keyCode,
            modifiers,
            hotKeyID,
            GetApplicationEventTarget(),
            0,
            &ref
        )
        if status == noErr {
            hotKeyRefs.append(ref)
        }
    }

    private static func parseShortcut(_ shortcut: String) -> (UInt32, UInt32)? {
        let parts = shortcut.split(separator: "+").map { $0.trimmingCharacters(in: .whitespaces).lowercased() }
        guard let keyPart = parts.last else { return nil }
        var modifiers: UInt32 = 0
        for mod in parts.dropLast() {
            switch mod {
            case "cmd", "command": modifiers |= UInt32(cmdKey)
            case "opt", "option", "alt": modifiers |= UInt32(optionKey)
            case "ctrl", "control": modifiers |= UInt32(controlKey)
            case "shift": modifiers |= UInt32(shiftKey)
            default: break
            }
        }
        if modifiers == 0 { modifiers = UInt32(cmdKey | optionKey) }
        guard let keyCode = keyCodeMap[keyPart] else { return nil }
        return (keyCode, modifiers)
    }

    private static let keyCodeMap: [String: UInt32] = [
        "a": UInt32(kVK_ANSI_A), "b": UInt32(kVK_ANSI_B), "c": UInt32(kVK_ANSI_C),
        "d": UInt32(kVK_ANSI_D), "e": UInt32(kVK_ANSI_E), "f": UInt32(kVK_ANSI_F),
        "g": UInt32(kVK_ANSI_G), "h": UInt32(kVK_ANSI_H), "i": UInt32(kVK_ANSI_I),
        "j": UInt32(kVK_ANSI_J), "k": UInt32(kVK_ANSI_K), "l": UInt32(kVK_ANSI_L),
        "m": UInt32(kVK_ANSI_M), "n": UInt32(kVK_ANSI_N), "o": UInt32(kVK_ANSI_O),
        "p": UInt32(kVK_ANSI_P), "q": UInt32(kVK_ANSI_Q), "r": UInt32(kVK_ANSI_R),
        "s": UInt32(kVK_ANSI_S), "t": UInt32(kVK_ANSI_T), "u": UInt32(kVK_ANSI_U),
        "v": UInt32(kVK_ANSI_V), "w": UInt32(kVK_ANSI_W), "x": UInt32(kVK_ANSI_X),
        "y": UInt32(kVK_ANSI_Y), "z": UInt32(kVK_ANSI_Z),
        "0": UInt32(kVK_ANSI_0), "1": UInt32(kVK_ANSI_1), "2": UInt32(kVK_ANSI_2),
        "3": UInt32(kVK_ANSI_3), "4": UInt32(kVK_ANSI_4), "5": UInt32(kVK_ANSI_5),
        "6": UInt32(kVK_ANSI_6), "7": UInt32(kVK_ANSI_7), "8": UInt32(kVK_ANSI_8),
        "9": UInt32(kVK_ANSI_9)
    ]
}
