import SwiftUI
import Security
import CrackKit

final class DeviceStore: NSObject, CredentialStore {
    private var query: [String: Any] {
        [kSecClass as String: kSecClassGenericPassword,
         kSecAttrService as String: Bundle.main.bundleIdentifier! + ".session",
         kSecAttrAccount as String: "device"]
    }

    func read() -> String? {
        var request = query
        request[kSecReturnData as String] = true
        request[kSecMatchLimit as String] = kSecMatchLimitOne
        var result: CFTypeRef?
        guard SecItemCopyMatching(request as CFDictionary, &result) == errSecSuccess,
              let bytes = result as? Data else { return nil }
        return String(data: bytes, encoding: .utf8)
    }

    func write(value: String?) -> Bool {
        guard let value else {
            let result = SecItemDelete(query as CFDictionary)
            return result == errSecSuccess || result == errSecItemNotFound
        }
        let attributes: [String: Any] = [
            kSecValueData as String: Data(value.utf8),
            kSecAttrAccessible as String: kSecAttrAccessibleWhenUnlockedThisDeviceOnly
        ]
        let status = SecItemUpdate(query as CFDictionary, attributes as CFDictionary)
        if status != errSecItemNotFound { return status == errSecSuccess }
        let item = query.merging(attributes) { _, new in new }
        return SecItemAdd(item as CFDictionary, nil) == errSecSuccess
    }
}

struct Root: UIViewControllerRepresentable {
    let active: Bool
    func makeCoordinator() -> AppVisibility { AppVisibility() }
    func makeUIViewController(context: Context) -> UIViewController {
        let origin = Bundle.main.object(forInfoDictionaryKey: "CrackOrigin") as! String
        let environment = Bundle.main.object(forInfoDictionaryKey: "CrackEnvironment") as? String
        return MainViewControllerKt.mainViewController(origin: origin, store: DeviceStore(),
                                                        visibility: context.coordinator, environment: environment)
    }
    func updateUIViewController(_ controller: UIViewController, context: Context) {
        context.coordinator.foreground = active
    }
}

@main
struct CrackApp: App {
    @Environment(\.scenePhase) var phase
    var body: some Scene {
        WindowGroup { Root(active: phase == .active).ignoresSafeArea(.all) }
    }
}
