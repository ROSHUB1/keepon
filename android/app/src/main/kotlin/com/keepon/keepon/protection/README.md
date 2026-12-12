# protection/ - KEEPON's anti-theft engine (Kotlin)

All files keep `package com.keepon.keepon`, so nothing else had to change. Only the folder is new.
`MainActivity.kt` stays one level up: it is the bridge between the Flutter screens and this engine.

| File | Job |
|---|---|
| ProtectionService.kt | The brain. Detections (motion, charger, headphones, SIM, network), `trigger()` decides, `fire()` acts |
| AlarmPlayer.kt, SirenSynth.kt | Siren sound, vibration, volume lock, audio focus |
| KeepOnAdminReceiver.kt | Device admin: wrong-PIN counter, alarm if admin is switched off |
| WatchdogAlarmReceiver.kt | Restarts the service if it dies |
| BootReceiver.kt | Restores protection after a restart |
| Session.kt | Remembers an alarm session across restarts |
| LocationTracker.kt, LocationLog.kt | Records location during an alarm (encrypted) |
| ConnectivityMonitor.kt | Network-drop and airplane-mode detection |
| Store.kt, SecureStore.kt, EventStore.kt | Storage (Direct Boot safe), Keystore encryption, event queue |
| ThiefScreenActivity.kt | Full-screen alarm over the lock screen: face photo with text, key guards, owner exit (3 taps + PIN) |
| FaceCapture.kt | Front camera (CameraX) + ML Kit face detection, retries, crops around the face |
| VaultStore.kt | Encrypted photo vault (Keystore), newest first, max 40 |
