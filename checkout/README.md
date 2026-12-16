# Checkout – outfit check before you leave

A small web app for an old Android phone stuck to your mirror. It works entirely by voice: say **"click"** and it wakes up and takes a photo of your outfit. It then talks you through the day, checks the weather and your wardrobe, and gives the outfit a score from 1 to 10. Say **"thank you bye"** and it goes back to standby.

## Mirror mode (hands-free)
1. **Switch on (one tap, once):** Chrome only lets a page use the mic and speak after a tap. After that tap, nothing needs touching for as long as the page stays open.
2. **Standby:** a dim black screen with a clock that only listens for "click". Anything else you say is ignored and sent nowhere.
3. **"click":** it counts down 3‑2‑1, takes your photo, greets you and asks about your mood, occasion, venues and when you'll be back. All replies are spoken.
4. **Verdict:** a score is shown and the key points are said out loud. Say "click" again to check a different outfit.
5. **"thank you bye":** it says goodbye and goes back to standby. After 4 minutes of silence it also goes back to standby on its own.

## What it does
- **Conversation (voice or text):** asks your mood, the occasion, the venue(s) and when you'll be back (optional), one question at a time, and reads its replies aloud.
- **"click" → photo:** opens the camera, counts down 3‑2‑1 and takes a full-length photo.
- **Weather:** your GPS location (or the home city in Settings), or a venue's city, from Open-Meteo. No key needed.
- **Verdict card:** a score, what works, what to change, swaps from your saved wardrobe, a weather note, an estimated time at each venue and an estimated time you'll be back.
- **Shopping list:** say "I need new white sneakers" and it's added to the **To-Do** app (`todo.html`, Shopping and Tasks lists).
- **Wardrobe:** photograph your clothes and shoes. The AI writes a short description of each so it can suggest real alternatives.

## Phone setup (Samsung, Chrome)
1. Host the folder over **HTTPS**. Camera and microphone don't work on plain http. GitHub Pages works: repo **Settings → Pages → Deploy from branch**, then open `https://<you>.github.io/HTML-Portfolio/checkout/`.
2. In Chrome: **⋮ → Add to Home screen**. It then opens full-screen like an app.
3. Open **Settings** in the app and paste an Anthropic API key (console.anthropic.com → API keys). Set a monthly spend limit on the key.
4. Allow camera, microphone and location when Chrome asks.
5. Stick the phone to the mirror at about chest height, front camera facing you, and leave it plugged in. The app keeps the screen on. For extra safety, turn on **Developer options → Stay awake** (screen stays on while charging).
6. Optional: if the phone restarts or Chrome reloads the page, it needs one tap again. To avoid that, a kiosk browser such as *Fully Kiosk Browser* can open the page at boot and allow mic and audio without a tap.

## Notes
- The model is Claude Opus 5.5, called straight from the phone. The key is stored only in this phone's browser storage. Anyone with the phone could read it, so use a key with a low limit.
- Voice input uses Chrome's speech recognition, which needs internet. Typing always works.
- All data (wardrobe, to-dos, past check-outs) stays on the phone in `localStorage`.
