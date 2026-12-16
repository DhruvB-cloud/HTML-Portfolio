# Checkout – Android app (mirror mode)

A native Android app for an old phone stuck to your mirror. It runs in the background like "OK Google":

1. **Say "click"** (screen off, locked or in another app). An offline listener hears it, turns the screen on, opens the outfit check and takes your photo after a 3‑2‑1 countdown.
2. **Talk.** It asks about your mood, the occasion, where you're going and when you'll be back, one question at a time. Everything is spoken; you never touch the phone.
3. **Verdict.** A score from 1 to 10, what works, what to change, swaps from your saved wardrobe, the weather, how long you'll spend at each place and when you'll likely be back. The key points are read out loud. Say "click" again to check another outfit.
4. **Say "thank you bye"** and the check closes. The phone goes back to listening for "click". It also closes by itself after 4 minutes of silence.

Say "I need new white sneakers" during a check and they're added to the **To-Do** app's shopping list. To-Do has its own home-screen icon and a Tasks list too.

## Install (sideload)
1. Copy `Checkout.apk` to the phone and open it. Allow "Install unknown apps" for your file manager or browser when asked.
2. Open **Checkout** › **Settings**, paste your Anthropic API key (console.anthropic.com › API keys; set a low monthly limit) and tap Save.
3. On the **Mirror** tab, tap each ⚠️ row:
   - **Microphone, camera, location, notifications**: allow all.
   - **Display over other apps**: lets "click" open the check from anywhere.
   - **Battery saving**: choose "Allow" so Android doesn't stop it.
4. Turn on **Mirror mode**. A small "Mirror mode is on" notification stays visible while it listens.
5. Samsung only: Settings › Battery › Background usage limits › **Never sleeping apps** › add Checkout.
6. Stick the phone at about chest height with the front camera facing you, and keep it plugged in.

Needs Android 8.0 or newer, internet, and the Google app (for speech recognition during the conversation).

## How it works
- **Wake word**: [Vosk](https://alphacephei.com/vosk/) runs fully on the phone and listens only for "click". No audio leaves the phone until you say it.
- **Conversation**: Android speech recognition and text-to-speech; Claude Opus 5.5 via the Anthropic Java SDK (`core/`), with server-side fallback if a request is declined.
- **Weather**: Open-Meteo (free, no key).
- **Storage**: everything (wardrobe photos, lists, history, API key) stays in the app's private storage on the phone.

## Build it yourself
Needs JDK 17+ and the Android SDK (platform 35).
```
./gradlew :core:test            # conversation engine tests
./gradlew :app:assembleRelease  # APK in app/build/outputs/apk/release/
```
The first build downloads the 40 MB offline English voice model into `app/src/main/assets/model-en-us/`.
The release build is signed with the debug key so it can be sideloaded; use your own key before publishing anywhere.
