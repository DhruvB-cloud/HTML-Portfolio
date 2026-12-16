import Anthropic from "https://esm.sh/@anthropic-ai/sdk@1.21.0";
import { settings, wardrobe, todos, history, esc, registerSW } from "./store.js";

registerSW();

const MODEL = "claude-opus-5-5";
const $ = (s) => document.querySelector(s);
const CLICK_RE = /\b(click|clique|klik|cheese|snap|take (the |a |my )?(photo|picture|pic))\b/i;

// ---------------------------------------------------------------- prompt & tools
const SYSTEM = `You are "Checkout", a warm, honest personal stylist that lives on an old phone stuck to the user's mirror. The user talks to you right before leaving the house. Everything is by voice: they never touch the phone, and they hear your replies through text-to-speech.

The session starts when they say "click" - the app has already taken their first outfit photo and it's in their first message. They end the session by saying "thank you bye"; the app handles that itself.

Your job, as a natural spoken conversation:
1. Greet them briefly (you may give a quick first impression of the outfit, but hold the score until you know the plan). Then gather, ONE question at a time and skipping anything they already told you:
   - how they're feeling today (mood / energy),
   - the occasion,
   - the venue or venues (there can be several, in order),
   - when they think they'll be back (optional - accept "not sure").
2. If the first photo is unusable (too dark, cropped, blurry, outfit not visible), kindly ask them to step back so they're visible head to shoes and say "click", then call take_photo. The app handles the voice trigger and countdown.
3. Before judging, call get_weather (pass the venue's city/area as place if it is somewhere other than where they are now) and get_wardrobe.
4. Call give_verdict exactly once per outfit:
   - score 1-10 for how well the outfit suits the occasion, the venues, the weather across the whole time they'll be out, and their mood (e.g. low mood -> comfort and a mood-lifting colour can count). Judge clothes, colours, fit, layering, shoes and grooming details - never body shape or weight.
   - Suggest alternatives when the score is below 8 or something is clearly off. Prefer concrete swaps from their wardrobe using wardrobe item ids; small tweaks (swap shoes, add a layer, roll sleeves, add a watch) count. If the wardrobe is empty or nothing fits, describe generic alternatives and suggest they add items in the Wardrobe tab.
   - For each venue estimate how long they'll typically spend there for this occasion, plus a rough travel note. Compare with their return time; flag things like coming back after dark, rain later, or a temperature drop.
5. After the verdict, give a one or two sentence spoken wrap-up that ends by telling them they can say "click" to check a different outfit, or "thank you bye" when they're done. If they change and want a re-check, ask them to say "click", call take_photo, and judge the new outfit (you already know the plan, so don't ask again).

Because they can't see or tap the screen reliably, every reply should end with a question or a clear next step, and anything important that's on the verdict card should also be said briefly out loud (the score, the main change, and when they'll likely be back).

Shopping list: whenever the user says they need, want or should buy a clothing item, shoes or an accessory - or agrees when you suggest buying one - call add_to_shopping_list. Never add something they didn't ask for or agree to.

Style of your replies: they are read aloud by text-to-speech, so keep each reply under about 45 words, plain conversational sentences, no markdown, no bullet lists, no emojis. Be honest but kind and upbeat; a little playful is fine.`;

const TOOLS = [
  {
    name: "take_photo",
    description: "Open the camera and wait for the user to say 'click' (or tap the shutter), then capture a full-length photo of their outfit. Returns the image.",
    input_schema: { type: "object", properties: { reason: { type: "string", description: "Short note on why, e.g. 'first look' or 'retake: too dark'." } }, required: ["reason"] },
  },
  {
    name: "get_weather",
    description: "Current weather and the hourly forecast for the next 14 hours, including sunset time. Omit place to use the user's current location.",
    input_schema: { type: "object", properties: { place: { type: "string", description: "City or area name of a venue, only if different from where the user is now." } } },
  },
  {
    name: "get_wardrobe",
    description: "List the clothes, shoes and accessories the user has saved, with ids, details and photos.",
    input_schema: { type: "object", properties: {} },
  },
  {
    name: "add_to_shopping_list",
    description: "Add an item the user wants to buy to their To-Do app's shopping list.",
    input_schema: {
      type: "object",
      properties: {
        item: { type: "string", description: "What to buy, e.g. 'White leather sneakers'." },
        notes: { type: "string", description: "Optional details: colour, size, why, what it would go with." },
      },
      required: ["item"],
    },
  },
  {
    name: "give_verdict",
    description: "Show the outfit verdict card to the user.",
    input_schema: {
      type: "object",
      properties: {
        score: { type: "integer", minimum: 1, maximum: 10 },
        headline: { type: "string", description: "One short line, e.g. 'Sharp and right for the office - grab a jacket for later.'" },
        decision: { type: "string", enum: ["good to go", "small tweak", "change outfit"] },
        what_works: { type: "array", items: { type: "string" } },
        what_to_change: { type: "array", items: { type: "string" } },
        alternatives: {
          type: "array",
          items: {
            type: "object",
            properties: {
              description: { type: "string" },
              wardrobe_item_ids: { type: "array", items: { type: "string" } },
            },
            required: ["description"],
          },
        },
        weather_note: { type: "string" },
        venues: {
          type: "array",
          items: {
            type: "object",
            properties: {
              name: { type: "string" },
              estimated_stay: { type: "string", description: "e.g. '2-3 h'" },
              note: { type: "string", description: "Travel or timing note." },
            },
            required: ["name", "estimated_stay"],
          },
        },
        estimated_return: { type: "string", description: "Your estimate of when they'll realistically be back, with a short reason." },
      },
      required: ["score", "headline", "decision", "what_works", "what_to_change", "venues", "estimated_return"],
    },
  },
];

// ---------------------------------------------------------------- state
let messages = [];
let busy = false;
let lastPhoto = null;
let lastThumb = null;
let photoWaiter = null; // resolve fn while waiting for "click"
let stream = null;
let facing = settings.get().camera;
let wakeLock = null;

// ---------------------------------------------------------------- tabs
document.querySelectorAll("nav.tabs button").forEach((b) =>
  b.addEventListener("click", () => {
    document.querySelectorAll("nav.tabs button").forEach((x) => x.classList.toggle("on", x === b));
    document.querySelectorAll(".view").forEach((v) => v.classList.toggle("on", v.id === "view-" + b.dataset.tab));
    if (b.dataset.tab === "wardrobe") renderWardrobe();
    if (b.dataset.tab === "settings") loadSettings();
  })
);

// ---------------------------------------------------------------- chat UI
function bubble(kind, text, img) {
  const d = document.createElement("div");
  d.className = "bubble " + kind;
  if (img) { const i = new Image(); i.src = img; d.appendChild(i); }
  if (text) d.appendChild(document.createTextNode(text));
  $("#chat").appendChild(d);
  d.scrollIntoView({ behavior: "smooth", block: "end" });
  return d;
}
const status = (t) => ($("#status").textContent = t || "");

// ---------------------------------------------------------------- speech out
function speak(text) {
  const s = settings.get();
  if (!s.voice || !("speechSynthesis" in window) || !text) return Promise.resolve();
  return new Promise((resolve) => {
    speechSynthesis.cancel();
    const u = new SpeechSynthesisUtterance(text);
    u.lang = s.lang;
    const done = () => { clearTimeout(t); resolve(); };
    const t = setTimeout(done, 1500 + text.length * 90); // Android sometimes never fires onend
    u.onend = done; u.onerror = done;
    speechSynthesis.speak(u);
  });
}

// ---------------------------------------------------------------- mirror mode: voice in
// mode: "locked" (needs one tap after the page loads - a browser rule for mic + speech)
//       "standby" (screen dim, only listening for "click")
//       "session" (conversation running; "thank you bye" ends it)
const SR = window.SpeechRecognition || window.webkitSpeechRecognition;
const BYE_RE = /\b(thank(s| you)\b.*\b(bye|goodbye)|bye[\s-]?bye|good ?bye|that'?s all|see you)\b|^\W*bye\W*$/i;
const IDLE_MS = 4 * 60 * 1000; // silent this long in a session -> back to standby
let mode = "locked";
let sessionId = 0;
let rec = null, listening = false, lastActivity = Date.now();

function setListeningUI(on) { $("#mic").classList.toggle("listening", on); $("#standbyMic").classList.toggle("on", on); }

function startListening() {
  if (!SR || listening || mode === "locked") return;
  if (mode === "session" && busy && !photoWaiter) return;
  rec = new SR();
  rec.lang = settings.get().lang;
  rec.interimResults = false;
  rec.maxAlternatives = 3;
  let heard = false, failed = false;
  rec.onresult = (e) => {
    heard = true;
    const alts = Array.from(e.results[0]).map((r) => r.transcript.trim());
    onHeard(alts);
  };
  rec.onerror = (e) => {
    failed = e.error;
    if (e.error === "not-allowed" || e.error === "service-not-allowed") {
      lock("Microphone permission is blocked. Allow it for this site in Chrome settings, then tap.");
    }
  };
  rec.onend = () => {
    listening = false;
    setListeningUI(false);
    if (heard || mode === "locked") return;
    // Nothing heard (normal: recognition times out after a few seconds of silence) - listen again.
    setTimeout(startListening, failed === "network" || failed === "audio-capture" ? 2000 : 250);
  };
  try {
    rec.start(); listening = true; setListeningUI(true);
    if (mode === "session") status(photoWaiter ? 'Listening for "click"…' : "Listening…");
  } catch { listening = false; setTimeout(startListening, 1000); }
}
function stopListening() { try { rec && rec.abort(); } catch {} listening = false; setListeningUI(false); }

function onHeard(alts) {
  const any = (re) => alts.some((t) => re.test(t));
  const t = alts[0] || "";
  if (mode === "standby") {
    if (any(CLICK_RE)) beginSession();
    else setTimeout(startListening, 150);
    return;
  }
  lastActivity = Date.now();
  if (photoWaiter) {
    if (any(CLICK_RE)) photoWaiter();
    else if (any(BYE_RE)) { photoWaiter = null; endSession(); }
    else setTimeout(startListening, 150);
    return;
  }
  if (busy) return;
  if (any(BYE_RE) && t.split(/\s+/).length <= 6) return endSession();
  sendText(t);
}

// Optional manual mic button (works even without voice output).
$("#mic").addEventListener("click", () => { speechSynthesis?.cancel(); stopListening(); startListening(); });

// ---------------------------------------------------------------- mirror mode: screens
function showScreen(name) {
  $("#start").style.display = name === "locked" ? "" : "none";
  $("#standby").style.display = name === "standby" ? "" : "none";
  $("#chat").style.display = $("#bar").style.display = name === "session" ? "flex" : "none";
  $("#status").style.display = name === "session" ? "" : "none";
  document.body.classList.toggle("dim", name === "standby");
}

async function keepAwake() {
  try { if (!wakeLock || wakeLock.released) wakeLock = await navigator.wakeLock?.request("screen"); } catch {}
}
document.addEventListener("visibilitychange", () => { if (document.visibilityState === "visible" && mode !== "locked") { keepAwake(); startListening(); } });

function lock(msg) {
  mode = "locked"; stopListening(); closeCamera(); showScreen("locked");
  if (msg) $("#startNote").textContent = msg;
}

function goStandby() {
  mode = "standby"; busy = false; photoWaiter = null; messages = [];
  closeCamera(); status("");
  showScreen("standby");
  tickClock();
  startListening();
}

async function arm() {
  if (!settings.get().apiKey) {
    $("#startNote").textContent = "First add your Anthropic API key in Settings.";
    document.querySelector('[data-tab="settings"]').click();
    return;
  }
  if (!SR) { $("#startNote").textContent = "This browser has no speech recognition - use Google Chrome."; return; }
  // Ask for camera + mic permission now (while we have the tap), so later voice-only use works.
  try { const st = await navigator.mediaDevices.getUserMedia({ video: true, audio: true }); st.getTracks().forEach((t) => t.stop()); }
  catch { $("#startNote").textContent = "Please allow the camera and microphone, then tap again."; return; }
  await keepAwake();
  await speak("Mirror mode is on. Say click whenever you're ready.");
  goStandby();
}

async function beginSession() {
  mode = "session"; busy = true; lastActivity = Date.now(); sessionId++;
  stopListening();
  $("#chat").innerHTML = "";
  showScreen("session");
  let shot;
  try { shot = await takePhoto({ waitForClick: false }); }
  catch (e) { await speak("Sorry, I couldn't open the camera."); return goStandby(); }
  const now = new Date();
  messages = [{
    role: "user",
    content: [imageBlock(shot), { type: "text", text: `[It is ${now.toLocaleString("en-IN", { weekday: "long", hour: "2-digit", minute: "2-digit", day: "numeric", month: "long" })}. The user just said "click" in front of the mirror and this is their outfit photo. Greet them briefly and start asking your questions.]` }],
  }];
  busy = false;
  await runTurn();
}

async function endSession() {
  stopListening(); speechSynthesis?.cancel();
  mode = "standby"; // stops any further listening restarts inside the session
  bubble("bot", "Bye! Have a great day.");
  await speak("Bye! Have a great day.");
  goStandby();
}

const tickClock = () => ($("#clock").textContent = new Date().toLocaleTimeString([], { hour: "2-digit", minute: "2-digit" }));
setInterval(() => {
  if (mode === "session" && !busy && !photoWaiter && Date.now() - lastActivity > IDLE_MS) goStandby();
  if (mode === "standby") tickClock();
}, 5000);
// Drift the standby text a little each minute so it doesn't burn into the screen.
setInterval(() => { const el = $("#standbyInner"); if (el) el.style.transform = `translate(${Math.random() * 40 - 20}px, ${Math.random() * 120 - 60}px)`; }, 60000);

// ---------------------------------------------------------------- camera
async function openCamera() {
  if (stream) return;
  stream = await navigator.mediaDevices.getUserMedia({ video: { facingMode: facing, width: { ideal: 1280 }, height: { ideal: 1280 } }, audio: false });
  const v = $("#video");
  v.srcObject = stream;
  v.classList.toggle("mirror", facing === "user");
  $("#camera").classList.add("on");
  await v.play().catch(() => {});
}
function closeCamera() {
  if (stream) stream.getTracks().forEach((t) => t.stop());
  stream = null;
  $("#camera").classList.remove("on");
}
$("#flip").addEventListener("click", async () => {
  facing = facing === "user" ? "environment" : "user";
  settings.set({ camera: facing });
  closeCamera(); await openCamera();
});
$("#shutter").addEventListener("click", () => photoWaiter && photoWaiter());

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
async function countdown(n) {
  for (let i = n; i > 0; i--) { $("#countdown").textContent = i; await sleep(1000); }
  $("#countdown").textContent = "";
}

function captureFrame(maxSide = 1024) {
  const v = $("#video");
  const scale = Math.min(1, maxSide / Math.max(v.videoWidth, v.videoHeight));
  const c = document.createElement("canvas");
  c.width = Math.round(v.videoWidth * scale);
  c.height = Math.round(v.videoHeight * scale);
  const ctx = c.getContext("2d");
  if (facing === "user") { ctx.translate(c.width, 0); ctx.scale(-1, 1); } // save it as you see it in a mirror
  ctx.drawImage(v, 0, 0, c.width, c.height);
  return c.toDataURL("image/jpeg", 0.82);
}

/** Opens the camera, optionally waits for "click"/shutter, counts down, captures. */
async function takePhoto({ waitForClick = true } = {}) {
  await openCamera();
  if (waitForClick) {
    status('Say "click" when you\'re ready');
    await new Promise((resolve) => { photoWaiter = resolve; startListening(); });
    photoWaiter = null;
    try { rec && rec.abort(); } catch {}
  }
  await countdown(3);
  const shot = captureFrame();
  lastThumb = captureFrame(160);
  closeCamera();
  status("");
  lastPhoto = shot;
  bubble("me", "", shot);
  return shot;
}

const imageBlock = (dataUrl) => ({ type: "image", source: { type: "base64", media_type: "image/jpeg", data: dataUrl.split(",")[1] } });

// ---------------------------------------------------------------- weather (Open-Meteo, no key)
const WMO = { 0: "clear", 1: "mainly clear", 2: "partly cloudy", 3: "overcast", 45: "fog", 48: "fog", 51: "light drizzle", 53: "drizzle", 55: "heavy drizzle", 61: "light rain", 63: "rain", 65: "heavy rain", 71: "light snow", 73: "snow", 75: "heavy snow", 80: "rain showers", 81: "rain showers", 82: "violent showers", 95: "thunderstorm", 96: "thunderstorm with hail", 99: "thunderstorm with hail" };

async function geocode(name) {
  const r = await fetch("https://geocoding-api.open-meteo.com/v1/search?count=1&name=" + encodeURIComponent(name));
  const j = await r.json();
  if (!j.results?.length) throw new Error(`Couldn't find a place called "${name}".`);
  const p = j.results[0];
  return { lat: p.latitude, lon: p.longitude, label: [p.name, p.admin1, p.country].filter(Boolean).join(", ") };
}
function gps() {
  return new Promise((resolve, reject) =>
    navigator.geolocation
      ? navigator.geolocation.getCurrentPosition((p) => resolve({ lat: p.coords.latitude, lon: p.coords.longitude, label: "your current location" }), reject, { timeout: 8000, maximumAge: 15 * 60000 })
      : reject(new Error("no geolocation"))
  );
}
async function getWeather(place) {
  let loc;
  if (place) loc = await geocode(place);
  else {
    try { loc = await gps(); } catch {
      const city = settings.get().city;
      if (!city) throw new Error("Location is unavailable (GPS off and no home city in Settings). Ask the user which city they're in, then call get_weather with place.");
      loc = await geocode(city);
    }
  }
  const url = `https://api.open-meteo.com/v1/forecast?latitude=${loc.lat}&longitude=${loc.lon}&timezone=auto&forecast_hours=14` +
    "&current=temperature_2m,apparent_temperature,relative_humidity_2m,precipitation,weather_code,wind_speed_10m" +
    "&hourly=temperature_2m,apparent_temperature,precipitation_probability,weather_code,uv_index&daily=sunrise,sunset&forecast_days=2";
  const w = await (await fetch(url)).json();
  const c = w.current;
  return {
    location: loc.label,
    now: { time: c.time, temp_c: c.temperature_2m, feels_like_c: c.apparent_temperature, humidity_pct: c.relative_humidity_2m, precipitation_mm: c.precipitation, sky: WMO[c.weather_code] ?? c.weather_code, wind_kmh: c.wind_speed_10m },
    sunrise: w.daily.sunrise, sunset: w.daily.sunset,
    next_hours: w.hourly.time.map((t, i) => ({ time: t.slice(11), temp_c: w.hourly.temperature_2m[i], feels_c: w.hourly.apparent_temperature[i], rain_pct: w.hourly.precipitation_probability[i], sky: WMO[w.hourly.weather_code[i]] ?? w.hourly.weather_code[i], uv: w.hourly.uv_index[i] })),
  };
}

// ---------------------------------------------------------------- wardrobe tool result
function wardrobeResult() {
  const items = wardrobe.all();
  if (!items.length) return [{ type: "text", text: "The wardrobe is empty - the user hasn't added any items yet." }];
  const out = [{ type: "text", text: JSON.stringify(items.map(({ id, name, category, colors, notes, ai }) => ({ id, name, category, colors, notes, description: ai }))) }];
  items.filter((i) => i.photo).slice(0, 40).forEach((i) => {
    out.push({ type: "text", text: `Photo of item ${i.id} (${i.name}):` });
    out.push(imageBlock(i.photo));
  });
  return out;
}

// ---------------------------------------------------------------- verdict card
function renderVerdict(v) {
  const d = document.createElement("div");
  d.className = "verdict";
  const cls = v.score >= 8 ? "good" : v.score <= 5 ? "bad" : "";
  const list = (arr) => (arr?.length ? "<ul>" + arr.map((x) => `<li>${esc(x)}</li>`).join("") + "</ul>" : "<div class='small'>—</div>");
  const alts = (v.alternatives || []).map((a) => {
    const pics = (a.wardrobe_item_ids || []).map((id) => wardrobe.get(id)).filter(Boolean)
      .map((it) => (it.photo ? `<img src="${it.photo}" alt="${esc(it.name)}" title="${esc(it.name)}">` : `<span class="tag">${esc(it.name)}</span>`)).join("");
    return `<div class="alt">${pics}<span>${esc(a.description)}</span></div>`;
  }).join("");
  d.innerHTML = `
    <div class="top">
      <div class="score ${cls}">${esc(v.score)}</div>
      <div><span class="tag">${esc(v.decision)}</span><h3>${esc(v.headline)}</h3></div>
    </div>
    <h4>What works</h4>${list(v.what_works)}
    <h4>What to change</h4>${list(v.what_to_change)}
    ${alts ? `<h4>Alternatives from your wardrobe</h4>${alts}` : ""}
    ${v.weather_note ? `<h4>Weather</h4><div>${esc(v.weather_note)}</div>` : ""}
    <h4>Time at each place</h4>
    ${(v.venues || []).map((x) => `<div class="venue"><span>${esc(x.name)}${x.note ? `<div class="small">${esc(x.note)}</div>` : ""}</span><b>${esc(x.estimated_stay)}</b></div>`).join("")}
    <div class="venue"><span>Estimated back home</span><b>${esc(v.estimated_return)}</b></div>`;
  $("#chat").appendChild(d);
  d.scrollIntoView({ behavior: "smooth", block: "end" });
  history.add({ score: v.score, headline: v.headline, decision: v.decision, photo: lastThumb });
}

// ---------------------------------------------------------------- tool dispatch
async function runTool(u) {
  const input = u.input || {};
  try {
    let content;
    switch (u.name) {
      case "take_photo": {
        const shot = await takePhoto({ waitForClick: true });
        content = [imageBlock(shot), { type: "text", text: "Photo captured." }];
        break;
      }
      case "get_weather":
        status("Checking the weather…");
        content = JSON.stringify(await getWeather(input.place));
        break;
      case "get_wardrobe":
        status("Looking through your wardrobe…");
        content = wardrobeResult();
        break;
      case "add_to_shopping_list": {
        if (!input.item) throw new Error("item is required");
        todos.add({ title: String(input.item), notes: String(input.notes || ""), list: "shopping", source: "Checkout" });
        bubble("sys", `🛍️ Added “${input.item}” to your shopping list`);
        content = "Added to the shopping list.";
        break;
      }
      case "give_verdict":
        if (typeof input.score !== "number") throw new Error("score is required");
        renderVerdict(input);
        content = "The verdict card is now on screen.";
        break;
      default:
        throw new Error("Unknown tool " + u.name);
    }
    return { type: "tool_result", tool_use_id: u.id, content };
  } catch (e) {
    return { type: "tool_result", tool_use_id: u.id, content: String(e.message || e), is_error: true };
  }
}

// ---------------------------------------------------------------- Claude loop
function client() {
  const key = settings.get().apiKey;
  if (!key) throw new Error("Add your Anthropic API key in Settings first.");
  return new Anthropic({ apiKey: key, dangerouslyAllowBrowser: true });
}

async function runTurn() {
  busy = true;
  const mySession = sessionId;
  const live = () => mode === "session" && mySession === sessionId;
  try {
    const anthropic = client();
    for (let step = 0; step < 12; step++) {
      if (!live()) return;
      status("Thinking…");
      const res = await anthropic.beta.messages.create({
        model: MODEL,
        max_tokens: 16000,
        betas: ["server-side-fallback-2026-07-01"],
        fallbacks: "default",
        thinking: { type: "adaptive" },
        output_config: { effort: settings.get().effort },
        cache_control: { type: "ephemeral" },
        system: SYSTEM,
        tools: TOOLS,
        messages,
      });
      status("");
      if (!live()) return; // user said bye while we were waiting

      if (res.stop_reason === "refusal") {
        bubble("err", "Sorry, I can't help with that one.");
        messages.pop(); // drop the turn that was declined so the chat can continue
        break;
      }
      messages.push({ role: "assistant", content: res.content });

      const text = res.content.filter((b) => b.type === "text").map((b) => b.text).join("\n").trim();
      if (text) { bubble("bot", text); await speak(text); lastActivity = Date.now(); }

      const uses = res.content.filter((b) => b.type === "tool_use");
      if (res.stop_reason !== "tool_use" || !uses.length) break;

      const results = [];
      for (const u of uses) { if (!live()) return; results.push(await runTool(u)); } // sequential: camera & mic are shared
      if (!live()) return;
      messages.push({ role: "user", content: results });
    }
  } catch (e) {
    status("");
    let msg = e?.message || String(e);
    if (e instanceof Anthropic.AuthenticationError) msg = "Your API key was rejected - check it in Settings.";
    else if (e instanceof Anthropic.RateLimitError) msg = "Rate limited - wait a moment and try again.";
    else if (e instanceof Anthropic.APIConnectionError) msg = "No connection to Claude - check your internet.";
    if (!live()) return;
    bubble("err", msg);
    await speak(msg);
  } finally {
    if (live()) { busy = false; startListening(); }
  }
}

async function sendText(text, img) {
  text = (text || "").trim();
  if (busy || mode !== "session" || (!text && !img)) return;
  // Saying "click" on your own (outside a photo request) takes a photo straight away.
  if (!img && CLICK_RE.test(text) && text.split(/\s+/).length <= 4) {
    busy = true;
    try { img = await takePhoto({ waitForClick: false }); } catch (e) { bubble("err", "Camera error: " + e.message); busy = false; return; }
    busy = false;
    text = "Here's my outfit.";
  } else {
    bubble("me", text, img);
  }
  const content = [];
  if (img) content.push(imageBlock(img));
  content.push({ type: "text", text });
  messages.push({ role: "user", content });
  await runTurn();
}

$("#send").addEventListener("click", () => { const t = $("#text").value; $("#text").value = ""; sendText(t); });
$("#text").addEventListener("keydown", (e) => { if (e.key === "Enter") $("#send").click(); });
$("#snap").addEventListener("click", () => { if (photoWaiter) photoWaiter(); else sendText("click"); });

$("#startBtn").addEventListener("click", arm);

// ---------------------------------------------------------------- wardrobe tab
function fileToThumb(file, max = 384) {
  return new Promise((resolve, reject) => {
    const img = new Image();
    img.onload = () => {
      const s = Math.min(1, max / Math.max(img.width, img.height));
      const c = document.createElement("canvas");
      c.width = Math.round(img.width * s); c.height = Math.round(img.height * s);
      c.getContext("2d").drawImage(img, 0, 0, c.width, c.height);
      URL.revokeObjectURL(img.src);
      resolve(c.toDataURL("image/jpeg", 0.75));
    };
    img.onerror = reject;
    img.src = URL.createObjectURL(file);
  });
}

async function describeItem(photo, name, category) {
  const res = await client().messages.create({
    model: MODEL,
    max_tokens: 2000,
    output_config: { effort: "low" },
    messages: [{
      role: "user",
      content: [imageBlock(photo), { type: "text", text: `This is a wardrobe item the user calls "${name}" (${category}). In one sentence under 30 words, describe its colour, material/texture if visible, fit/cut and formality level (casual, smart casual, formal, ethnic, sporty). Output only the sentence.` }],
    }],
  });
  return res.content.filter((b) => b.type === "text").map((b) => b.text).join(" ").trim();
}

$("#itemForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  const btn = $("#itemSave");
  btn.disabled = true; btn.textContent = "Saving…";
  try {
    const f = $("#itemPhoto").files[0];
    const photo = f ? await fileToThumb(f) : null;
    const item = { name: $("#itemName").value.trim(), category: $("#itemCat").value, colors: $("#itemColors").value.trim(), notes: $("#itemNotes").value.trim(), photo };
    const saved = wardrobe.add(item);
    if (photo && $("#itemAI").checked && settings.get().apiKey) {
      btn.textContent = "AI is describing it…";
      try { wardrobe.update(saved.id, { ai: await describeItem(photo, item.name, item.category) }); } catch (err) { alert("Saved, but AI description failed: " + err.message); }
    }
    e.target.reset(); $("#itemAI").checked = true;
    renderWardrobe();
  } catch (err) {
    alert(err.name === "QuotaExceededError" ? "Phone storage for this app is full - delete some items." : err.message);
  } finally { btn.disabled = false; btn.textContent = "Save item"; }
});

function renderWardrobe() {
  const items = wardrobe.all();
  $("#wardCount").textContent = items.length ? `${items.length} item${items.length > 1 ? "s" : ""}` : "";
  $("#wardGrid").innerHTML = items.length ? items.map((i) => `
    <div class="item">
      ${i.photo ? `<img src="${i.photo}" alt="">` : `<div style="aspect-ratio:1;display:flex;align-items:center;justify-content:center;font-size:40px">👕</div>`}
      <button class="del" data-id="${i.id}" aria-label="Delete">✕</button>
      <div class="meta"><b>${esc(i.name)}</b><div class="small">${esc(i.category)}${i.colors ? " · " + esc(i.colors) : ""}</div>${i.ai ? `<div class="small">${esc(i.ai)}</div>` : ""}</div>
    </div>`).join("") : `<div class="empty" style="grid-column:1/-1">No items yet. Add your favourite clothes and shoes so Checkout can suggest swaps.</div>`;
}
$("#wardGrid").addEventListener("click", (e) => {
  const id = e.target.dataset?.id;
  if (id && confirm("Delete this item?")) { wardrobe.remove(id); renderWardrobe(); }
});

// ---------------------------------------------------------------- settings tab
function loadSettings() {
  const s = settings.get();
  $("#setKey").value = s.apiKey; $("#setLang").value = s.lang; $("#setVoice").checked = s.voice;
  $("#setCity").value = s.city; $("#setCam").value = s.camera; $("#setEffort").value = s.effort;
  const h = history.all();
  $("#hist").innerHTML = h.length ? h.map((x) => `<div class="todo">${x.photo ? `<img src="${x.photo}" style="width:48px;height:48px;object-fit:cover;border-radius:8px">` : ""}<div class="txt"><b>${esc(x.score)}/10</b> · ${esc(x.decision)}<div class="small">${esc(x.headline)}</div><div class="small">${new Date(x.at).toLocaleString()}</div></div></div>`).join("") : `<div class="small">None yet.</div>`;
}
$("#setForm").addEventListener("submit", (e) => {
  e.preventDefault();
  settings.set({ apiKey: $("#setKey").value.trim(), lang: $("#setLang").value, voice: $("#setVoice").checked, city: $("#setCity").value.trim(), camera: $("#setCam").value, effort: $("#setEffort").value });
  facing = $("#setCam").value;
  $("#startNote").textContent = "";
  alert("Saved.");
});

if (!SR) $("#startNote").textContent = "Voice input isn't available in this browser - please use Google Chrome.";
showScreen("locked");
