import { todos, esc, registerSW } from "./store.js";

registerSW();
const $ = (s) => document.querySelector(s);
let list = new URLSearchParams(location.search).get("list") || "shopping";

function render() {
  document.querySelectorAll("nav.tabs button").forEach((b) => b.classList.toggle("on", b.dataset.list === list));
  $("#title").placeholder = list === "shopping" ? "Something to buy…" : "Something to do…";
  const items = todos.all().filter((t) => t.list === list).sort((a, b) => a.done - b.done || b.created - a.created);
  $("#list").innerHTML = items.length
    ? items.map((t) => `
      <div class="todo ${t.done ? "done" : ""}">
        <input type="checkbox" data-toggle="${t.id}" ${t.done ? "checked" : ""}>
        <div class="txt">
          <div class="title">${esc(t.title)}</div>
          ${t.notes ? `<div class="small">${esc(t.notes)}</div>` : ""}
          <div class="small">${t.source === "Checkout" ? "👗 added by Checkout · " : ""}${new Date(t.created).toLocaleDateString()}</div>
        </div>
        <button class="x" data-del="${t.id}" aria-label="Delete">✕</button>
      </div>`).join("")
    : `<div class="empty">${list === "shopping" ? "Nothing to buy. Tell Checkout “I need new sneakers” and it shows up here." : "No tasks."}</div>`;
}

document.querySelectorAll("nav.tabs button").forEach((b) => b.addEventListener("click", () => { list = b.dataset.list; render(); }));
$("#addForm").addEventListener("submit", (e) => {
  e.preventDefault();
  todos.add({ title: $("#title").value.trim(), notes: $("#notes").value.trim(), list });
  $("#title").value = ""; $("#notes").value = "";
  render();
});
$("#list").addEventListener("click", (e) => {
  const { toggle, del } = e.target.dataset;
  if (toggle) todos.toggle(toggle);
  if (del) todos.remove(del);
  if (toggle || del) render();
});
$("#clearDone").addEventListener("click", () => { todos.clearDone(list); render(); });
window.addEventListener("storage", render); // live-update when Checkout adds items in another tab
render();
