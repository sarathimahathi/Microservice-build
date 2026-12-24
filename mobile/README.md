# Android group and location client

The React Native WebView loads the same member UI from the PC. Start the live project, connect one authorized Android device over USB and run the following from the project root with Android Studio and its SDK installed.

```powershell
.\android-connect.ps1
.\build-android.ps1
& "$env:LOCALAPPDATA/Android/Sdk/platform-tools/adb.exe" install -r ./CircleUp-local.apk
```

Rebuild from this branch before using native background location. An older APK may still call the old endpoint. The local ARM64 build uses a development signing key. An existing install must use the same key for an in-place upgrade. Keep the USB connection active. The script forwards ports 5173, 8180 and 8081. Browser-only testing also works in Chrome at http://localhost:5173.

Live sharing requires location consent. Background updates require separate permission and a valid short-lived access token. The task cannot resume after process death. Use Stop GPS to stop the native task.

## Android chat delivery

After encrypted chat unlocks, tap **Chat backup** above a conversation or **End-to-end encrypted** in Chats. The dashboard shows this WebView profile's saved history keys, pending uploads, last upload, passkey registration and recent activity. Keep it open for incoming updates. **Back up now** checks accessible history against the server. Close the panel with × to return to chat. The native shortcut passes no keys, message contents or account identifiers. It requires the matching web frontend.

**Link device** appears after account sign-in when this WebView still needs the chat keys. The app enables Android Credential Manager through WebView's app-specific WebAuthn mode. Under **Chat backup → Verify passkey restore**, approve the provider prompt. The test fetches the protected identity from the server, unlocks it using the registered passkey and checks its fingerprint without clearing local storage. It does not verify every historical attachment. Use **Back up now** for history and open a media attachment before removing any original profile.

The local USB build has no verified Digital Asset Links association. Chrome on the phone can use the forwarded localhost address with a compatible synced passkey. Chrome and the app retain separate encrypted storage. For a linked production app follow the Android association instructions in docs/Deployment.md. Passkeys are tied to the original site, and this project also checks the full origin. Keep the original device and emergency recovery secret when changing origins.

The clock means the server has yet to confirm storage. A single gray check means stored on the server. Two gray checks mean all recipient accounts acknowledged delivery, and two blue checks mean they all acknowledged reading the message. A network connection alone does not count as a receipt.

Sign in while connected, then wait for the encrypted chat screen. If you send a message offline, wait for the clock beside the message. Android schedules a persisted JobScheduler job that requires connectivity. You can leave the app or close it from Recents. When connectivity returns, Android can start the job without displaying the app. The OS controls timing. Battery restrictions, force-stop, missing device keys and the 24-hour outbox authorization limit can delay delivery or require reopening the app. If the app displays a background sync warning, keep it open or return when connected.

The local APK needs USB forwarding to the running PC on ports 5173 and 8180. Reconnect forwarding after a USB disconnect. For independent use over mobile data, build with the production HTTPS origin and a release keystore. Deploy the matching web client, chat service and gateway route first.

The APK packages the same encryption and delivery code as the website. The job uses the app's WebView profile without opening an Activity. Only the account identifier is in the Android job extras. Messages and attachment keys stay in encrypted IndexedDB until server acceptance. No GPS or notification permission is required for chat delivery. The job checks membership and uses the same request ID across attempts.

## Repeatable offline test

Use a dedicated, signed-out Android emulator named CircleDelivery35 with the latest local APK installed. Never point the test at a physical phone. For an x86_64 emulator include x86_64 in the Gradle reactNativeArchitectures setting. Start the local stack and Vite, then run the following in frontend with ANDROID_HOME set, replacing the emulator serial if needed.

```powershell
$env:CIRCLE_TEST_AVD='emulator-5560'
.\node_modules\.bin\playwright.cmd test android-delivery.spec.js --workers=1
```

The test creates disposable local accounts. It disables emulator Wi-Fi and mobile data, queues a private message, checks the server has no copy, backgrounds and kills the app process, restores networking and checks the recipient sees exactly one message. It checks the server record is encrypted and the Android Activity stayed closed.

For the dashboard test set `$env:CIRCLE_TEST_DASHBOARD='1'` before running that command on the signed-out test emulator. This mode keeps networking on and verifies outgoing encryption, the native shortcut, automatic backup of an incoming message while the panel is open, and manual verification of both messages.
