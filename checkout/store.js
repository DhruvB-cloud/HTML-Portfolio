// Shared on-device storage for the Checkout app and the To-Do app.
// Both pages live on the same origin, so they share localStorage.
const K = { settings: "co.settings", wardrobe: "co.wardrobe", todos: "co.todos", history: "co.history" };

function read(key, fallback) {
  try { const v = JSON.parse(localStorage.getItem(key)); return v ?? fallback; } catch { return fallback; }
}
function write(key, value) { localStorage.setItem(key, JSON.stringify(value)); }

export const uid = () => Date.now().toString(36) + Math.random().toString(36).slice(2, 7);
export const esc = (s) => String(s ?? "").replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));

export const settings = {
  get() {
    return { apiKey: "", lang: "en-IN", voice: true, handsFree: true, city: "", camera: "user", effort: "medium", ...read(K.settings, {}) };
  },
  set(patch) { write(K.settings, { ...settings.get(), ...patch }); },
};

export const wardrobe = {
  all() { return read(K.wardrobe, []); },
  get(id) { return wardrobe.all().find((i) => i.id === id); },
  add(item) { const it = { id: uid(), added: Date.now(), ...item }; write(K.wardrobe, [it, ...wardrobe.all()]); return it; },
  update(id, patch) { write(K.wardrobe, wardrobe.all().map((i) => (i.id === id ? { ...i, ...patch } : i))); },
  remove(id) { write(K.wardrobe, wardrobe.all().filter((i) => i.id !== id)); },
};

export const todos = {
  all() { return read(K.todos, []); },
  add({ title, notes = "", list = "shopping", source = "manual" }) {
    const t = { id: uid(), title, notes, list, source, done: false, created: Date.now() };
    write(K.todos, [t, ...todos.all()]);
    return t;
  },
  toggle(id) { write(K.todos, todos.all().map((t) => (t.id === id ? { ...t, done: !t.done } : t))); },
  remove(id) { write(K.todos, todos.all().filter((t) => t.id !== id)); },
  clearDone(list) { write(K.todos, todos.all().filter((t) => !(t.done && t.list === list))); },
};

export const history = {
  all() { return read(K.history, []); },
  add(entry) { write(K.history, [{ id: uid(), at: Date.now(), ...entry }, ...history.all()].slice(0, 30)); },
};

export function registerSW() {
  if ("serviceWorker" in navigator) navigator.serviceWorker.register("./sw.js").catch(() => {});
}
