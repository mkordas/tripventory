# iOS host shell

Open `Tripventory.xcodeproj` in Xcode 27 (Kotlin 2.5.0's supported Xcode baseline). The product UI, state, validation and API client are Kotlin Multiplatform code in `:composeApp` and `:shared`.

The SwiftUI app file only hosts `MainViewController()` from the static `ComposeApp.framework`. The Xcode `Compile Kotlin Framework` phase runs `:composeApp:embedAndSignAppleFrameworkForXcode` before Swift compilation. Framework search paths point to the Gradle-generated configuration/SDK-specific output.

`TripventoryUITests` is a small native launch smoke test; it contains no product behavior. Run it through Gradle on a macOS host with Xcode 27:

```bash
./gradlew verifyIosXcode
```

The runner selects an installed iPhone Simulator. Set `TRIPVENTORY_IOS_SIMULATOR_ID` to pin a specific simulator UDID. The `.xcresult` bundle is written under `iosApp/build/Tripventory.xcresult`.

The iOS API base URL currently points to the simulator loopback (`127.0.0.1:8081`). For a physical device, provide a reachable development API base URL before testing network flows. Only the Debug configuration uses `Info-Debug.plist` with a local-network ATS allowance. Release uses `Info.plist` with default ATS enforcement; production API traffic must use HTTPS.

For the local diagnostic video exporter, select the **Tripventory MP4** Debug scheme and follow the [iPhone test procedure](../docs/testing/MOTION_NATIVE_EXPORT.md#tv-551--iphone-preview). This uses the regular app target and bundle identifier.
