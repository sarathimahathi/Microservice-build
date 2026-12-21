# Hybrid mobile client

The built APK is [CircleUp-local.apk](../CircleUp-local.apk). It targets ARM64 phones on Android 7.0 and later. The APK passed v2 signature verification with the local test key. It was installed on the Xiaomi phone. After reconnecting the USB cable, run only the forwarding script unless the APK needs an update.

Run these commands from the project root after starting CircleUp and authorizing one Android phone over USB. The install command installs the local test app and preserves its data on an upgrade signed with the same key.

```powershell
./android-connect.ps1
& "$env:LOCALAPPDATA/Android/Sdk/platform-tools/adb.exe" install -r ./CircleUp-local.apk
```

Leave USB connected. Open CircleUp as Ravi and use the browser on the PC as Asha. Connect to the same group and test a message first. The app relies on the local web and API servers. When finished, disconnect USB and turn off USB debugging if you no longer need it.

The native shell uses React Native and TypeScript. WebView loads the same local React app. This keeps membership and ledger code in one place. It needs the live web server running. It is not an independent native chat renderer.

On this Windows PC the project root contains `build-android.ps1` for an ARM64 APK with an embedded JavaScript bundle. It uses the local Expo development signing key. Do not distribute it through an app store. The manifest allows plain HTTP only for loopback connections so the test realm can be reached over USB. The Android native directory is already generated. Regenerating it may overwrite the local network policy.

With the web app running, connect your phone over USB and authorize debugging. Run `./android-connect.ps1` from the project root. This forwards the required ports only. It does not install an app. Open http://localhost:5173 in Chrome on the phone to test the web version. Use the APK to test the native shell. To use Metro for development, run the manual commands below.

Use a development build for background tasks. With Android SDK, Android Studio, an emulator or your own USB debugging device, run these commands from mobile.

```powershell
adb reverse tcp:5173 tcp:5173
adb reverse tcp:8180 tcp:8180
adb reverse tcp:7880 tcp:7880
adb reverse tcp:7881 tcp:7881
npm.cmd ci
npm.cmd run android
```

Local HTTP requires a debug build allowing loopback traffic. The forwarded TCP ports do not forward UDP. Test calls over TCP or configure a reachable TLS media host before device deployment. iOS simulator builds need macOS and Xcode. Use npm run ios there with localhost services on the same Mac.

Enable device features only if you want GPS, camera, microphone and alerts. Background location requires separate consent and a development build. The native task holds a short-lived token in memory, stops on unauthorized responses and cannot resume after process death. Redis expires coordinates at the selected end time. Local alerts depend on an active WebView. No FCM or APNs credentials are bundled.
