import SwiftUI
import UIKit
import Security
import CryptoKit
import ComposeApp
import GoogleSignIn

@main
@MainActor
struct TripventoryApp: App {
    init() {
        AutoVisitCryptoBridge.shared.registerHandler(handler: IosKeychainAutoVisitCipher())
    }

    var body: some Scene {
        WindowGroup {
            #if DEBUG
            if ProcessInfo.processInfo.arguments.contains("-mp4-preview") {
                MoviePreview()
            } else {
                normalRoot
            }
            #else
            normalRoot
            #endif
        }
    }

    private var normalRoot: some View {
        TripventoryComposeRoot()
            .ignoresSafeArea()
            .onReceive(NotificationCenter.default.publisher(for: Notification.Name("Tripventory.GoogleSignIn.RestoreRequested"))) { _ in
                restoreGoogleSession()
            }
            .onReceive(NotificationCenter.default.publisher(for: Notification.Name("Tripventory.GoogleSignIn.SignInRequested"))) { _ in
                signInWithGoogle()
            }
            .onReceive(NotificationCenter.default.publisher(for: Notification.Name("Tripventory.GoogleSignIn.SignOutRequested"))) { _ in
                GIDSignIn.sharedInstance.signOut()
            }
            .onOpenURL { url in
                _ = GIDSignIn.sharedInstance.handle(url)
            }
    }

    private func configureGoogle() -> Bool {
        guard
            let clientID = Bundle.main.object(forInfoDictionaryKey: "GIDClientID") as? String,
            !clientID.isEmpty,
            let serverClientID = Bundle.main.object(forInfoDictionaryKey: "GIDServerClientID") as? String,
            !serverClientID.isEmpty
        else { return false }
        GIDSignIn.sharedInstance.configuration = GIDConfiguration(
            clientID: clientID,
            serverClientID: serverClientID
        )
        return true
    }

    private func restoreGoogleSession() {
        guard configureGoogle() else {
            IosGoogleAuthCallbacks.shared.completeRestore(
                idToken: nil, subject: nil, email: nil, displayName: nil,
                errorMessage: "Configure GIDClientID and GIDServerClientID in GoogleAuth.xcconfig."
            )
            return
        }
        GIDSignIn.sharedInstance.restorePreviousSignIn { user, error in
            guard let user else {
                IosGoogleAuthCallbacks.shared.completeRestore(
                    idToken: nil, subject: nil, email: nil, displayName: nil,
                    errorMessage: error?.localizedDescription
                )
                return
            }
            user.refreshTokensIfNeeded { refreshedUser, refreshError in
                guard let refreshedUser, let token = refreshedUser.idToken?.tokenString else {
                    IosGoogleAuthCallbacks.shared.completeRestore(
                        idToken: nil, subject: nil, email: nil, displayName: nil,
                        errorMessage: refreshError?.localizedDescription ?? "Google session could not be refreshed."
                    )
                    return
                }
                IosGoogleAuthCallbacks.shared.completeRestore(
                    idToken: token,
                    subject: refreshedUser.userID,
                    email: refreshedUser.profile?.email,
                    displayName: refreshedUser.profile?.name,
                    errorMessage: nil
                )
            }
        }
    }

    private func signInWithGoogle() {
        guard configureGoogle() else {
            IosGoogleAuthCallbacks.shared.completeSignIn(
                idToken: nil, subject: nil, email: nil, displayName: nil,
                errorMessage: "Configure GIDClientID and GIDServerClientID in GoogleAuth.xcconfig."
            )
            return
        }
        if let currentUser = GIDSignIn.sharedInstance.currentUser {
            currentUser.refreshTokensIfNeeded { refreshedUser, error in
                if let refreshedUser, let token = refreshedUser.idToken?.tokenString {
                    IosGoogleAuthCallbacks.shared.completeSignIn(
                        idToken: token,
                        subject: refreshedUser.userID,
                        email: refreshedUser.profile?.email,
                        displayName: refreshedUser.profile?.name,
                        errorMessage: nil
                    )
                } else {
                    IosGoogleAuthCallbacks.shared.completeSignIn(
                        idToken: nil, subject: nil, email: nil, displayName: nil,
                        errorMessage: error?.localizedDescription ?? "Google session could not be refreshed."
                    )
                }
            }
            return
        }
        guard let presenter = activeViewController() else {
            IosGoogleAuthCallbacks.shared.completeSignIn(
                idToken: nil, subject: nil, email: nil, displayName: nil,
                errorMessage: "Could not find a screen to present Google sign-in."
            )
            return
        }
        GIDSignIn.sharedInstance.signIn(withPresenting: presenter) { result, error in
            guard let user = result?.user, let token = user.idToken?.tokenString else {
                IosGoogleAuthCallbacks.shared.completeSignIn(
                    idToken: nil, subject: nil, email: nil, displayName: nil,
                    errorMessage: error?.localizedDescription ?? "Google sign-in was cancelled or failed."
                )
                return
            }
            IosGoogleAuthCallbacks.shared.completeSignIn(
                idToken: token,
                subject: user.userID,
                email: user.profile?.email,
                displayName: user.profile?.name,
                errorMessage: nil
            )
        }
    }

    private func activeViewController() -> UIViewController? {
        let scenes = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }
        guard let window = scenes.flatMap(\.windows).first(where: \.isKeyWindow) else { return nil }
        var controller = window.rootViewController
        while let presented = controller?.presentedViewController { controller = presented }
        return controller
    }
}

private struct TripventoryComposeRoot: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController {
        #if DEBUG
        #if targetEnvironment(simulator)
        if ProcessInfo.processInfo.arguments.contains("--ui-test-travel-film-export") {
            IosMotionHost.shared.install(host: NativeMotionHost.shared)
            return MainViewControllerKt.NativeTravelFilmExportSmokeViewController()
        }
        if ProcessInfo.processInfo.arguments.contains("--ui-test-wrapped-export") {
            IosMotionHost.shared.install(host: NativeMotionHost.shared)
            return MainViewControllerKt.NativeWrappedExportSmokeViewController()
        }
        #endif
        if ProcessInfo.processInfo.arguments.contains("--ui-test-mobile-motion") {
            return MainViewControllerKt.MobileMotionPlaybackSmokeViewController()
        }
        if ProcessInfo.processInfo.arguments.contains("--ui-test-tile-grid") {
            return MainViewControllerKt.OsmBasemapSmokeViewController()
        }
        #endif
        IosMotionHost.shared.install(host: NativeMotionHost.shared)
        return MainViewControllerKt.MainViewController()
    }

    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {}
}

/// Thin iOS Keychain + CryptoKit AES-256-GCM / HMAC-SHA256 adapter for TV-1199.
/// Device-only, accessible after first unlock so background Travel Mode wakeups can decrypt safely.
private final class IosKeychainAutoVisitCipher: NSObject, IosAutoVisitCryptoHandler {
    private static let aesAccount = "tripventory.autovisit.aes256gcm.v1"
    private static let hmacAccount = "tripventory.autovisit.hmacsha256.v1"
    private static let service = "io.tripventory.app.autovisit"
    private static let prefix = "enc:v1:"

    func isAvailable() -> Bool {
        if loadKey(account: Self.aesAccount) != nil { return true }
        var probe = Data(count: 32)
        return probe.withUnsafeMutableBytes { buf in
            SecRandomCopyBytes(kSecRandomDefault, 32, buf.baseAddress!)
        } == errSecSuccess
    }

    func encrypt(plaintext: String) -> String? {
        guard let keyData = try? loadOrCreateKey(account: Self.aesAccount),
              let data = plaintext.data(using: .utf8),
              let sealed = try? AES.GCM.seal(data, using: SymmetricKey(data: keyData)),
              let combined = sealed.combined else {
            return nil
        }
        return Self.prefix + combined.base64EncodedString()
    }

    func decrypt(envelope: String) -> String? {
        guard envelope.hasPrefix(Self.prefix) else { return nil }
        let b64 = String(envelope.dropFirst(Self.prefix.count))
        guard let combined = Data(base64Encoded: b64),
              let keyData = loadKey(account: Self.aesAccount),
              let box = try? AES.GCM.SealedBox(combined: combined),
              let opened = try? AES.GCM.open(box, using: SymmetricKey(data: keyData)) else {
            return nil
        }
        return String(data: opened, encoding: .utf8)
    }

    func keyedDigest(input: String) -> String? {
        guard let keyData = try? loadOrCreateKey(account: Self.hmacAccount),
              let data = input.data(using: .utf8) else {
            return nil
        }
        let mac = HMAC<SHA256>.authenticationCode(for: data, using: SymmetricKey(data: keyData))
        return mac.map { String(format: "%02x", $0) }.joined()
    }

    private func loadKey(account: String) -> Data? {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: Self.service,
            kSecAttrAccount as String: account,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne
        ]
        var result: AnyObject?
        guard SecItemCopyMatching(query as CFDictionary, &result) == errSecSuccess else { return nil }
        return result as? Data
    }

    private func loadOrCreateKey(account: String) throws -> Data {
        if let existing = loadKey(account: account) { return existing }
        var raw = Data(count: 32)
        let status = raw.withUnsafeMutableBytes { buf in
            SecRandomCopyBytes(kSecRandomDefault, 32, buf.baseAddress!)
        }
        guard status == errSecSuccess else {
            throw NSError(domain: NSOSStatusErrorDomain, code: Int(status))
        }
        let attrs: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: Self.service,
            kSecAttrAccount as String: account,
            kSecAttrAccessible as String: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly,
            kSecValueData as String: raw
        ]
        let addStatus = SecItemAdd(attrs as CFDictionary, nil)
        if addStatus == errSecDuplicateItem, let existing = loadKey(account: account) {
            return existing
        }
        guard addStatus == errSecSuccess else {
            throw NSError(domain: NSOSStatusErrorDomain, code: Int(addStatus))
        }
        return raw
    }
}
