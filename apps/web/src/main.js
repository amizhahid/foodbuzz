// FoodBuzz landing: live restaurant grid from the staging API (same data the app shows).
// Production: change API_BASE to the production Worker URL when launched.
const API_BASE = "https://foodbuzz-api-staging.amiz.workers.dev";

const grid = document.getElementById("live-restaurants");
const searchInput = document.getElementById("hero-search-input");
const chips = document.querySelectorAll("#category-chips .chip");

const ICONS = {
  bowl: '<svg width="64" height="64" viewBox="0 0 24 24" fill="none" stroke="#F4D58D" stroke-width="1.8" stroke-linecap="round"><path d="M3.5 12h17a8.5 8.5 0 0 1-17 0Z"/><path d="M9 8.5c0-2 2-2.2 2-4.5M13.5 8.5c0-2 2-2.2 2-4.5"/></svg>',
  burger: '<svg width="64" height="64" viewBox="0 0 24 24"><path d="M4 10.2C4 6.9 7.6 4.5 12 4.5S20 6.9 20 10.2H4Z" fill="#F4D58D"/><rect x="3" y="12" width="18" height="2.6" rx="1.3" fill="#C79A45"/><path d="M4 16.6h16c0 3.1-3.6 4.9-8 4.9s-8-1.8-8-4.9Z" fill="#F4D58D"/></svg>',
  plate: '<svg width="64" height="64" viewBox="0 0 24 24" fill="none" stroke="#F4D58D" stroke-width="1.8"><circle cx="12" cy="12" r="8"/><circle cx="12" cy="12" r="4"/></svg>',
};
function emojiFor(restaurant) {
  const text = `${restaurant.name} ${restaurant.description || ""}`.toLowerCase();
  if (text.includes("biryani") || text.includes("kacchi") || text.includes("rice")) return ICONS.bowl;
  if (text.includes("burger")) return ICONS.burger;
  return ICONS.plate;
}

function taka(poisha) {
  return poisha % 100 === 0 ? `Tk ${poisha / 100}` : `Tk ${(poisha / 100).toFixed(2)}`;
}

function deliveryLabel(mode) {
  if (mode === "platform") return "FoodBuzz delivery";
  if (mode === "restaurant") return "Restaurant delivery";
  return "FoodBuzz delivery";
}

function render(items) {
  if (!items.length) {
    grid.innerHTML = `<p class="muted">No restaurants match right now — try another search.</p>`;
    return;
  }
  grid.innerHTML = items
    .map(
      (r) => `
      <article class="rest-card">
        <div class="rest-banner">${
          r.imageUrl
            ? `<img src="${r.imageUrl}" alt="${r.name}" loading="lazy" />`
            : emojiFor(r)
        }</div>
        <div class="rest-body">
          <div class="rest-name"><span>${r.name}</span><span class="rest-rating">★ ${r.ratingAvg ?? 0}</span></div>
          ${r.description ? `<p class="rest-desc">${r.description}</p>` : ""}
          <p class="rest-meta">Min ${taka(r.minOrderPoisha || 0)} • ${deliveryLabel(r.deliveryMode)}${r.ratingCount ? ` • ${r.ratingCount} ratings` : ""}</p>
          <p class="rest-offer">Use code WELCOME10 in the app for 10% off first orders</p>
        </div>
      </article>`,
    )
    .join("");
}

async function loadRestaurants(query = "") {
  grid.innerHTML = `<p class="muted">Loading restaurants…</p>`;
  try {
    const url = query ? `${API_BASE}/v1/restaurants?q=${encodeURIComponent(query)}` : `${API_BASE}/v1/restaurants`;
    const res = await fetch(url);
    if (!res.ok) throw new Error(`HTTP ${res.status}`);
    const data = await res.json();
    render(data.items ?? []);
  } catch (err) {
    grid.innerHTML = `<p class="muted">Live restaurants are unavailable right now — please check back shortly, or open the app to browse.</p>`;
  }
}

chips.forEach((chip) => {
  chip.addEventListener("click", () => {
    chips.forEach((c) => c.classList.remove("is-active"));
    chip.classList.add("is-active");
    const q = chip.dataset.q || "";
    if (searchInput) searchInput.value = q;
    loadRestaurants(q);
    document.getElementById("restaurants")?.scrollIntoView({ behavior: "smooth" });
  });
});

document.getElementById("hero-search")?.addEventListener("submit", (event) => {
  event.preventDefault();
  chips.forEach((c) => c.classList.remove("is-active"));
  loadRestaurants(searchInput?.value.trim() || "");
  document.getElementById("restaurants")?.scrollIntoView({ behavior: "smooth" });
});

loadRestaurants();
