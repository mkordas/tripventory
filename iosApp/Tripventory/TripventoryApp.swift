import SwiftUI
import UIKit
import ComposeApp
import GoogleSignIn
import UserNotifications

@main
@MainActor
struct TripventoryApp: App {
    @UIApplicationDelegateAdaptor(PulseDelegate.self) private var pulseDelegate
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
                if url.scheme == "tripventory-pulse" {
                    PulseCards.open()
                    return
                }
                if url.path.contains("/f/") {
                    FlightDeepLinkBridge.shared.handleIncomingUrl(url: url.absoluteString)
                    return
                }
                _ = GIDSignIn.sharedInstance.handle(url)
            }
            .onContinueUserActivity(NSUserActivityTypeBrowsingWeb) { activity in
                if let url = activity.webpageURL, url.path.contains("/f/") {
                    FlightDeepLinkBridge.shared.handleIncomingUrl(url: url.absoluteString)
                }
            }
            .onReceive(NotificationCenter.default.publisher(for: UIApplication.didEnterBackgroundNotification)) { _ in
                FlightNearbyBridgeKt.stopFlightNearbyAdvertising()
                FlightNearbyBridgeKt.stopFlightNearbyScanning()
                FlightQrScannerBridgeKt.setFlightQrBrightnessBoost(enabled: false)
                FlightNearbyLifecycleBridge.shared.onBackgrounded()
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
        if ProcessInfo.processInfo.arguments.contains("--ui-test-mappa") {
            return MainViewControllerKt.MappaNativeSmokeViewController()
        }
        if ProcessInfo.processInfo.arguments.contains("--ui-test-mobile-motion") {
            return MainViewControllerKt.MobileMotionPlaybackSmokeViewController()
        }
        if ProcessInfo.processInfo.arguments.contains("--ui-test-flight-radar") {
            return MainViewControllerKt.FlightRadarSmokeViewController()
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

final class PulseDelegate: NSObject, UIApplicationDelegate, UNUserNotificationCenterDelegate {
    func application(_ application: UIApplication,
                     didFinishLaunchingWithOptions options: [UIApplication.LaunchOptionsKey: Any]? = nil) -> Bool {
        UNUserNotificationCenter.current().delegate = self
        NativePulsePlans.shared.install(apply: { json in
            Task { @MainActor in PulseCards.apply(json) }
        }, request: {
            UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound]) { granted, _ in
                DispatchQueue.main.async { NativePulsePlans.shared.complete(granted: granted) }
            }
        })
        guard Bundle.main.object(forInfoDictionaryKey: "PulseAPNsEnabled") as? Bool == true else { return true }
        FlightPulseDevice.shared.install {
            UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound]) { granted, _ in
                DispatchQueue.main.async {
                    if granted {
                        UIApplication.shared.registerForRemoteNotifications()
                    } else {
                        FlightPulseDevice.shared.complete(id: "", platform: "IOS", token: "")
                    }
                }
            }
        }
        return true
    }

    func application(_ application: UIApplication, didRegisterForRemoteNotificationsWithDeviceToken token: Data) {
        let defaults = UserDefaults.standard
        let id = defaults.string(forKey: "pulse-device") ?? UUID().uuidString.lowercased()
        defaults.set(id, forKey: "pulse-device")
        FlightPulseDevice.shared.complete(id: id, platform: "IOS",
            token: token.map { String(format: "%02x", $0) }.joined())
    }

    func application(_ application: UIApplication, didFailToRegisterForRemoteNotificationsWithError error: Error) {
        FlightPulseDevice.shared.complete(id: "", platform: "IOS", token: "")
    }

    func application(_ application: UIApplication, didReceiveRemoteNotification info: [AnyHashable: Any],
                     fetchCompletionHandler completion: @escaping (UIBackgroundFetchResult) -> Void) {
        guard let data = info["pulse"] as? [String: String], data["end"] == "true",
              let id = data["flight"], data["device"] == UserDefaults.standard.string(forKey: "pulse-device"),
              let expires = Double(data["expires"] ?? ""), expires > Date().timeIntervalSince1970 * 1000 else {
            completion(.noData)
            return
        }
        let keys = [24,12,1].map { "pulse.\(id).\($0)" }
        UNUserNotificationCenter.current().removePendingNotificationRequests(withIdentifiers: keys)
        UNUserNotificationCenter.current().removeDeliveredNotifications(withIdentifiers: keys)
        completion(.newData)
    }

    func userNotificationCenter(_ center: UNUserNotificationCenter, didReceive response: UNNotificationResponse,
                                withCompletionHandler completion: @escaping () -> Void) {
        let info = response.notification.request.content.userInfo
        let pulse = info["pulse"] as? [String: String]
        DispatchQueue.main.async {
            defer { completion() }
            if let id = info["pulseLocal"] as? String, let expiry = info["expiry"] as? Double,
               expiry > Date().timeIntervalSince1970 * 1000 {
                FlightPulseDevice.shared.open(id: id)
                return
            }
            guard let data = pulse, let id = data["flight"], let expiry = Double(data["expires"] ?? ""),
                  expiry > Date().timeIntervalSince1970 * 1000,
                  data["device"] == UserDefaults.standard.string(forKey: "pulse-device") else { return }
            FlightPulseDevice.shared.open(id: id)
        }
    }
}
