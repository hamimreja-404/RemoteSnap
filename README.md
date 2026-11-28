# RemoteSnap

The first milestone is a local Android test for the shutter in the stock Samsung Camera. The React Native screen starts a single Kotlin test, which opens Samsung Camera and attempts the shutter after four seconds.

## Build the standalone test APK

Set `JAVA_HOME` to your JDK and `ANDROID_HOME` to your Android SDK. The Gradle project specifies the required SDK and NDK versions.

```powershell
cd apps/mobile
npm ci
npm run typecheck
npm run lint
npm test -- --runInBand
cd android
.\gradlew.bat :app:assembleShutterTest
```

Find the APK at `apps/mobile/android/app/build/outputs/apk/shutterTest/app-shutterTest.apk`. The standalone internal build includes the JavaScript bundle and uses the development signing key.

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

## Test from a second phone

Install the updated standalone APK on Phone A with `adb install -r`. Put the Windows PC and both phones on the same trusted Wi-Fi network.

```powershell
npm ci
npm test
npm run build:remote
npm run remote
```

Run these commands from the repository root. Keep the relay running on the PC while testing. If Windows asks about Node.js network access, allow it on the private network. The PC advertises the relay over UDP port 8788 and serves the browser on TCP port 8787 by default.

1. On Phone A, open **RemoteSnap → Remote Shutter** and tap **Start session**. The app checks its last working relay and discovers the current one on the local network if needed.
2. Scan the QR code with Phone B. For manual pairing, tap **Use pairing code** to see the browser address and six-digit code.
3. On A, tap **Share preview**. In Android's sharing prompt, choose **A single app** and select **Samsung Camera**. If Camera is missing from the picker, open it once and return to RemoteSnap. Keep Samsung Camera in **Photo** mode with its timer off. Choose **Shutter only** to skip preview.
4. On B, wait for **Ready to shoot** and tap **Take photo**. Turn on **3 s timer** before taking a photo to see a countdown in the browser. Check A's Gallery for the saved picture.

The relay holds sessions in memory for up to ten minutes. A disconnect, a lock on Phone A, or leaving Samsung Camera ends the session. Pair again to resume. For debugging, run `adb logcat -s CameraRemote` and look for `remoteShutter=` after the browser command.

This internal Wi-Fi build uses HTTP and WebSocket on the local network. Use it on a trusted private network. Phone A's camera compatibility should be verified first using the local test above.

The relay carries WebRTC setup messages and shutter commands. Preview video goes directly from A to B over the local network, without audio. Leaving Camera, locking A, ending the pairing session, or using Android's sharing controls stops the preview. The stock Camera's preview still needs verification on the target device. Some Camera configurations may show a blank capture.
