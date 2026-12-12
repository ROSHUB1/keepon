# KEEPON

Protection that keeps going. Android-first anti-theft and device protection app (Flutter + Kotlin).

## What is implemented
- Design system (light/dark, glass surfaces, floating navigation) and 5 screens: Home, Protection, Activity, Recovery, Settings.
- Local storage: settings, protection configuration, event history, last saved location.
- Native Android engine (Kotlin): foreground monitoring service, motion (accelerometer), charger, headphones (wired/USB/Bluetooth), SIM state, alarm with volume/vibration/auto-stop, boot restart, real location on demand, permission requests.

## Anti-theft core
- Detection: charger (2 s confirmation), sustained motion, headphones, SIM. Owner-present filter and an entry delay the owner cancels by unlocking.
- Protection session: saved to device-protected storage; survives process death and reboot (Direct Boot). Optional screen lock through Android device admin.
- Alarm: synthesized security siren (AudioTrack), audio focus, speaker routing, watchdog with fallback to the system alarm sound.
- Location: recorded during an alarm session (current vs last known, online/offline), encrypted with a Keystore key, kept on the phone only. No server exists yet, so nothing is transmitted.
- Reboot: LOCKED_BOOT_COMPLETED / BOOT_COMPLETED restart the single service; the alarm only resumes if a session was active.

## v0.10: security hardening and UX
- Device admin now declares `watch-login`, so the 3-wrong-code alarm actually fires (it never did before). The failed-attempt count comes from `DevicePolicyManager`.
- Switching device admin off while protection is on sounds the alarm; Android shows a warning first. The owner removing it from KEEPON (after unlock) does not.
- The siren timer only silences the siren. The protection session and location tracking continue until the owner unlocks and stops it. A new trigger sounds the siren again.
- The watchdog restarts a dead service quietly and logs it; it no longer sounds a false "tamper" alarm.
- Alarm volume is re-enforced every 1.5 s, so volume keys cannot quiet the siren.
- Native `stopService` / `stopAlarm` / `removeAdmin` refuse to run without a fresh Android unlock check (60 s) while an alarm session is active.
- Lock-screen "Stop alarm" button only exists on Android 12+ and always demands the PIN; older phones open the app instead.
- The Network module reports once per outage, and no longer stops after the first alarm ends.
- Foreground service type no longer falls back to the manifest (arming without location permission on Android 10-13).
- Manifest: `allowBackup=false`, `USE_EXACT_ALARM` removed (Play policy), boot receiver not exported.
- UI: Home has a single status hero with one button; arming is one tap (only turning off asks); setup checklist adds Device admin and background location; alarm screen pulses.

## v0.12: thief screen
- While the alarm rings, a native full-screen "thief screen" opens over the lock screen (full-screen notification). Back and the volume keys do nothing, the siren volume is re-applied on every key, and Home brings it back (best effort; the notification re-posts every 6 s).
- With "Take a photo during an alarm" on (Settings, needs camera permission), the front camera (CameraX) takes photos and ML Kit keeps one only if a face is found. The photo is shown with the text over it and saved encrypted (Keystore) in the vault; Recovery > Photos from alarms shows them. Nothing is uploaded.
- Owner exit: tap the status line 3 times, then confirm the phone's PIN/pattern.
- Real screen pinning (Home/Recents blocked) needs Device Owner (lock-task) mode. A normal app cannot get it, so without it the screen only hides the system bars.
- CI appends the camera/ML Kit dependencies to the generated `android/app/build.gradle(.kts)` (see `ci/`).

## Limits (Android does not allow more)
- A force-stop or a power-off cannot be detected by the app. Device admin plus Find Hub cover those cases.
- With no screen lock set, there is nothing to ask for, so anyone can stop the alarm.

## Not implemented yet
- Server-side remote lock. Recovery uses Google Find Hub.
- Custom Inter font, app icon, splash screen, release signing.

## Not tested on a device yet
Everything here was written without running it. Test on a real phone and report what breaks.

## Build
Pushing to `main` runs GitHub Actions and builds a debug APK (Actions tab -> run -> Artifacts).
Never commit signing keys, `key.properties`, `.env` or API keys. See `.gitignore`.
