# Checkout – outfit check before you leave

A small web app for an old Android phone propped up by the front door. It talks to you, takes a photo when you say **"click"**, checks the weather and your wardrobe, and gives your outfit a score from 1 to 10.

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
5. Mount the phone at about chest height, facing where you stand. Leave it plugged in. The screen stays awake during a check.

## Notes
- The model is Claude Opus 5.5, called straight from the phone. The key is stored only in this phone's browser storage. Anyone with the phone could read it, so use a key with a low limit.
- Voice input uses Chrome's speech recognition, which needs internet. Typing always works.
- All data (wardrobe, to-dos, past check-outs) stays on the phone in `localStorage`.
