# Android identity client

The WebView loads the PC's React client and permits local Keycloak navigation. Start the PC stack and run **.\android-connect.ps1** from the root with a single USB debugging device. Use **npm.cmd ci** in mobile and **.\build-android.ps1** from the root to build the local ARM64 test APK. Rebuild before installation to avoid using a previous branch's APK. Keep USB connected for local testing.
