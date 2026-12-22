# Android identity and location client

The React Native WebView loads the same member UI from the PC. Start the live project, connect one authorized Android device over USB and run the following from the project root with Android Studio and its SDK installed.

```powershell
.\android-connect.ps1
.\build-android.ps1
& "$env:LOCALAPPDATA/Android/Sdk/platform-tools/adb.exe" install -r ./CircleUp-local.apk
```

Rebuild from this branch before using native background location. An older APK may still call the old endpoint or use an incompatible native bridge. The local ARM64 build uses a development signing key. An existing install must use the same key for an in-place upgrade. Keep the USB connection active. The script forwards ports 5173, 8180 and 8081. Browser-only testing also works in Chrome at http://localhost:5173.

Live sharing requires location consent. Background updates require separate permission and a valid short-lived access token. The task cannot resume after process death. Use Stop GPS to stop the native task.
