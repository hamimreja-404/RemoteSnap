# RemoteSnap

RemoteSnap turns a second phone's browser into a remote for the stock Samsung Camera. The tripod phone hosts the browser and session on its own hotspot or on shared Wi-Fi.

## Build the standalone test APK

Set `JAVA_HOME` to your JDK and `ANDROID_HOME` to your Android SDK. The Gradle project specifies the required SDK and NDK versions.

```powershell
npm ci
cd apps/mobile
npm ci
npm run typecheck
npm run lint
npm test -- --runInBand
cd android
.\gradlew.bat :app:assembleShutterTest
```

Find the APK at `apps/mobile/android/app/build/outputs/apk/shutterTest/app-shutterTest.apk`. Gradle builds the React browser remote and packages it alongside the React Native bundle. The internal APK uses the development signing key.

## Test on a Galaxy

1. Install the APK and open **RemoteSnap**.
2. Tap **Open Accessibility settings**, enable **RemoteSnap shutter**, and return to the app. If Android marks the setting as restricted, check the app's info screen for **Allow restricted settings**. Only enable it for an APK you trust.
3. Start with the stock Camera in **Photo** mode with the rear lens, portrait orientation, and the Camera timer off. If needed, set that up manually and return to RemoteSnap.
4. Tap **Open shutter test**, then **Run shutter test**. Keep Samsung Camera open and check **Gallery** for a new photo. Repeat ten times on the target build.
5. For a negative check, switch to Video mode or exit Camera during the four-second window. Confirm that no picture or recording starts.

The test uses English shutter labels and known view IDs from the Samsung Camera profile. You can see which branch ran by connecting the phone with USB debugging and running `adb logcat -s CameraRemote`. The app reports the Android shutter action result. Check Gallery separately to confirm the photo saved.

First target build is One UI 9 and Android 17 with Samsung Camera `17.0.00.76`.

## Source layout

- `apps/mobile/src/features/shutter-test` contains the test screen and native status handling.
- `apps/mobile/src/native` declares the typed React Native module.
- `apps/mobile/android/app/src/main/java/com/cameraremote/accessibility` owns the Android service lifecycle.
- `apps/mobile/android/app/src/main/java/com/cameraremote/camera` opens Samsung Camera, identifies the still-photo shutter, and invokes it.
- `apps/mobile/android/app/src/main/java/com/cameraremote/shutter` schedules the one-shot test and reports its result.
- `apps/mobile/android/app/src/main/java/com/cameraremote/pairing` serves the browser and manages the local session.
- `apps/web` contains the embedded React browser.

## Pair a second phone

Install the updated APK on Phone A. Turn on A's hotspot and join it from Phone B, or join the same trusted Wi-Fi network on both phones.

1. On Phone A, open **RemoteSnap → Remote Shutter** and tap **Start session**. The app starts the local host and displays its QR code.
2. Scan the QR code with Phone B. For manual pairing, tap **Use pairing code** to see the browser address and six-digit code.
3. On A, tap **Share preview**. In Android's sharing prompt, choose **A single app** and select **Samsung Camera**. If Camera is missing from the picker, open it once and return to RemoteSnap. Keep Samsung Camera in **Photo** mode with its timer off. Choose **Shutter only** to skip preview.
4. On B, wait for **Ready to shoot** and tap **Take photo**. Turn on **3 s timer** before taking a photo to see a countdown in the browser. Check A's Gallery for the saved picture.

The host runs for up to ten minutes. After approval, disconnecting the browser, locking Phone A, or leaving Samsung Camera ends the session. Pair again to resume. For debugging, run `adb logcat -s CameraRemote` and look for `remoteShutter=` after the browser command.

This internal Wi-Fi build uses HTTP and WebSocket on the local network. Use it on a trusted private network. Phone A's camera compatibility should be verified first using the local test above.

The local server carries WebRTC setup messages and shutter commands. Preview video goes directly from A to B over the local network, without audio. Leaving Camera, locking A, ending the pairing session, or using Android's sharing controls stops the preview.

The Node relay in `apps/server` is available for browser development with `npm run build:remote` and `npm run remote`. Phone A hosts its own sessions in the updated APK.
