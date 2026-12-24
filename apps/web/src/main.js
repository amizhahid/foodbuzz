import { icon } from "./icons.js?v=pwa1";
import { shopping, cartText } from "./shopping.js?v=pwa1";

const api = "https://foodbuzz-api-staging.amiz.workers.dev";
const $ = selector => document.querySelector(selector);
const $$ = selector => document.querySelectorAll(selector);
const dialog = $("dialog"), panel = $("#panel"), input = $("#query");
const text = {
  account:["My account","আমার অ্যাকাউন্ট"],
  install:["Install app","অ্যাপ ইনস্টল করুন"], installHelp:["To install: tap Share, then \"Add to Home Screen\".","ইনস্টল করতে: শেয়ারে চাপ দিন, তারপর \"হোম স্ক্রিনে যোগ করুন\"।"],
  ...cartText,
  deliver:["Deliver to","পৌঁছে দিন"], choose:["Choose location","এলাকা বাছুন"], current:["Current location","বর্তমান অবস্থান"],
  location:["Delivery location","ডেলিভারির স্থান"], locate:["Use current location","বর্তমান অবস্থান ব্যবহার করুন"],
  area:["Area or neighbourhood","এলাকার নাম"], apply:["Apply","প্রয়োগ করুন"], clear:["Clear","মুছুন"],
  geoError:["Location unavailable. Enter your area instead.","অবস্থান পাওয়া যায়নি। এলাকা লিখুন।"],
  geoHelp:["We use your area to prioritise nearby restaurants. Delivery availability is checked in the app.","কাছের রেস্তোরাঁ আগে দেখাতে আপনার এলাকা ব্যবহার করা হয়। ডেলিভারি সুবিধা অ্যাপে যাচাই করুন।"],
  food:["Food","খাবার"], grocery:["Grocery","মুদিপণ্য"], app:["Get the app","অ্যাপ নিন"], partner:["Partner sign in","পার্টনার লগইন"],
  preview:["Staging preview · Test orders only","পরীক্ষামূলক সংস্করণ · শুধু টেস্ট অর্ডার"],
  about:["How it works","কীভাবে কাজ করে"], help:["Add items, open Cart and sign in at checkout. Review your delivery pin, fees and payment method before placing a test order. Never send real money on staging.","পণ্য যোগ করে কার্ট খুলুন। চেকআউটে লগইন করে ডেলিভারির পিন, ফি ও পেমেন্ট যাচাই করুন। পরীক্ষার সময় আসল টাকা পাঠাবেন না।"],
  prev:["Previous banner","আগের ব্যানার"], next:["Next banner","পরের ব্যানার"], close:["Close","বন্ধ করুন"],
  picks:["FoodBuzz picks","ফুডবাজের পছন্দ"], explore:["Explore restaurants","রেস্তোরাঁ দেখুন"], shops:["Grocery shops","মুদি দোকান"],
  headline:["Local favourites","স্থানীয় পছন্দ"], sub:["Discover your next meal from local kitchens.","স্থানীয় রেস্তোরাঁর পছন্দের খাবার খুঁজে নিন।"],
  fresh:["Fresh groceries","তাজা বাজার"], pantry:["Find fruit, vegetables and everyday essentials.","ফল, সবজি ও নিত্যপ্রয়োজনীয় পণ্য খুঁজুন।"],
  browse:["Explore now","এখনই দেখুন"], search:["Search","খুঁজুন"], foodHint:["Restaurants or dishes","রেস্তোরাঁ বা খাবার খুঁজুন"],
  groceryHint:["Shops or products","দোকান বা পণ্য খুঁজুন"], offers:["Offers","অফার"], filters:["Filters","ফিল্টার"],
  all:["All","সব"], saved:["Saved","পছন্দের"], save:["Save","সংরক্ষণ"], remove:["Remove","সরান"], sort:["Sort by","সাজান"],
  recommended:["Recommended","প্রস্তাবিত"], fastest:["Fastest delivery","দ্রুত ডেলিভারি"], price:["Lowest minimum","সর্বনিম্ন অর্ডার"],
  more:["Show more","আরও দেখুন"], open:["Open now","এখন খোলা"], discount:["Store offers only","শুধু দোকানের অফার"],
  loading:["Loading…","লোড হচ্ছে…"], retry:["Retry","আবার চেষ্টা করুন"], failed:["Couldn’t load this right now.","এখন লোড করা যায়নি।"],
  empty:["No matches. Try another search or clear your filters.","কিছু পাওয়া যায়নি। আবার খুঁজুন বা ফিল্টার মুছুন।"],
  nearby:["Nearby restaurants first","কাছের রেস্তোরাঁ আগে"], noNearby:["No nearby matches. Showing all results.","কাছাকাছি পাওয়া যায়নি। সব ফলাফল দেখানো হচ্ছে।"],
  local:["Choose the heart on a store to save it on this device.","এই ডিভাইসে রাখতে দোকানের হৃদয় চিহ্নে চাপুন।"],
  free:["Free delivery","ফ্রি ডেলিভারি"], off:["off","ছাড়"], min:["Min.","সর্বনিম্ন"], cap:["Up to","সর্বোচ্চ"], noMin:["No minimum","সর্বনিম্ন সীমা নেই"],
  minutes:["min","মিনিট"], km:["km","কিমি"], copy:["Copy","কপি"], copied:["Copied","কপি হয়েছে"], sold:["Unavailable","পাওয়া যাচ্ছে না"],
  noItems:["No items listed right now.","এই মুহূর্তে কোনো পণ্য নেই।"], noOffers:["No current offers.","এখন কোনো অফার নেই।"],
  results:["Search results","অনুসন্ধানের ফলাফল"], biryani:["Biryani","বিরিয়ানি"], "grill-kebab":["Grill & Kebab","গ্রিল ও কাবাব"],
  bengali:["Bengali","বাংলা খাবার"], "street-food":["Street Foods","স্ট্রিট ফুড"],
};

function read(key, fallback) {
  try { return JSON.parse(localStorage.getItem("foodbuzz:"+key)) ?? fallback; } catch { return fallback; }
}
function store(key,value) {
  try { localStorage.setItem("foodbuzz:"+key,JSON.stringify(value)); } catch { /* keep in memory */ }
}
let bn = read("bn",false), place = read("place",null), saved = read("saved",[]);
let mode = "restaurant", category = "", openOnly = false, offersOnly = false;
let banners = [], slide = 0, sections = [], items = [], foods = [], cuisines = [], total = 0;
let requestId = 0, discoveryId = 0, panelId = 0, debounce, toastTimer;
const t = key => text[key][bn ? 1 : 0];
const grocery = () => mode === "grocery";
const number = n => Number(n).toLocaleString(bn ? "bn-BD" : "en-BD");
const taka = n => "৳" + number(n / 100);
const section = key => sections.find(s => s.key === key)?.items ?? [];
const coupons = () => section("promotional_collections").filter(p => !p.endsAt || p.endsAt > Date.now());
const fallback = () => grocery() ? "brand/produce.webp" : "brand/buzz_curry.webp";
const appLink = () => {
  const link = node("a","gold",t("app"));
  link.href = $("footer a").href;
  return link;
};
function node(tag, className, ...children) {
  const el = document.createElement(tag);
  if (className) el.className = className;
  el.append(...children);
  return el;
}
function button(label, action, cls="outline") {
  const el = node("button",cls,label);
  el.type = "button";
  el.onclick = action;
  return el;
}
function photo(url, backup=fallback(), lazy=true) {
  const img = node("img");
  img.alt = "";
  if (lazy) img.loading = "lazy";
  img.referrerPolicy = "no-referrer";
  img.onerror = () => { img.onerror = null; img.src = backup; };
  img.src = url?.startsWith("/v1/") ? api + url : /^https:\/\/|^brand\//.test(url) ? url : backup;
  return img;
}
async function get(path, query={}) {
  const url = new URL("/v1/" + path, api);
  url.search = new URLSearchParams(query);
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(),12000);
  try {
    const response = await fetch(url,{signal:controller.signal,credentials:"omit"});
    if (!response.ok) throw new Error("load_failed");
    return await response.json();
  } finally { clearTimeout(timer); }
}
function toast(message) {
  clearTimeout(toastTimer);
  $("#toast").textContent = message;
  toastTimer = setTimeout(() => $("#toast").textContent = "",2300);
}
function show(title,...content) {
  panelId++;
  $("#dialog-title").textContent = title;
  panel.replaceChildren(...content);
  if (!dialog.open) dialog.showModal();
  dialog.scrollTop = 0;
}
$("#close").onclick = () => dialog.close();
dialog.addEventListener("close",() => panelId++);
dialog.onclick = event => {
  const rect = dialog.getBoundingClientRect();
  if (event.target === dialog && (event.clientY < rect.top || event.clientX < rect.left || event.clientX > rect.right || event.clientY > rect.bottom)) dialog.close();
};
function localize() {
  basket.update();
  document.documentElement.lang = bn ? "bn" : "en";
  $$("[data-text]").forEach(el => el.textContent = t(el.dataset.text));
  $$("[data-label]").forEach(el => el.setAttribute("aria-label", t(el.dataset.label)));
  $("#language span").textContent = bn ? "EN" : "বাংলা";
  input.placeholder = t(grocery() ? "groceryHint" : "foodHint");
  input.setAttribute("aria-label",input.placeholder);
  $("#area").textContent = place?.area || t(place ? "current" : "choose");
  $$("[data-mode]").forEach(el => el.setAttribute("aria-pressed",el.dataset.mode === mode));
}
function chooseLocation() {
  const area = node("input");
  area.placeholder = t("area");
  area.setAttribute("aria-label",t("area"));
  area.maxLength = 60;
  area.value = place?.area ?? "";
  const info = node("p","",t("geoHelp"));
  function apply(value) {
    place = value;
    store("place",value);
    dialog.close();
    localize();
    sections = [];
    loadDiscovery();
    if (!grocery()) renderResults();
  }
  const gps = button(t("locate"),() => {
    const id = panelId;
    const fail = () => { gps.disabled = false; info.textContent = t("geoError"); };
    if (!navigator.geolocation) return fail();
    gps.disabled = true;
    navigator.geolocation.getCurrentPosition(({coords}) => {
      if (id !== panelId || !dialog.open) return;
      if (coords.latitude < 20.5 || coords.latitude > 26.8 || coords.longitude < 88 || coords.longitude > 92.7) return fail();
      apply({lat:coords.latitude.toFixed(3),lng:coords.longitude.toFixed(3)});
    },fail,{timeout:9000,maximumAge:60000});
  });
  gps.prepend(icon("pin"));
  const submit = button(t("apply"),() => area.value.trim() ? apply({area:area.value.trim()}) : area.focus(),"wine");
  area.onkeydown = e => { if (e.key === "Enter") submit.click(); };
  show(t("location"),gps,info,area,submit,button(t("clear"),() => apply(null)));
}
async function loadDiscovery() {
  const id = ++discoveryId;
  try {
    const data = await get("discovery/home",place || {});
    if (id !== discoveryId) return;
    sections = data.sections;
    renderHero();
    if (!grocery() && items.length) renderResults();
  } catch { /* the main directory works independently */ }
}
function discount(p) {
  return p.type === "free_delivery" ? t("free") : `${p.type === "percent" ? number(p.value)+"%" : taka(p.value)} ${t("off")}`;
}
function terms(p) {
  return [p.restaurantName, p.minOrderPoisha && `${t("min")} ${taka(p.minOrderPoisha)}`,
    p.maxDiscountPoisha && `${t("cap")} ${taka(p.maxDiscountPoisha)}`].filter(Boolean).join(" · ");
}
function couponRows(list) {
  const rows = list.map(p => {
    const copy = button(t("copy"), async () => {
      try { await navigator.clipboard.writeText(p.code); copy.textContent = t("copied"); }
      catch { copy.textContent = p.code; }
    });
    return node("div","coupon",node("span","",node("b","",p.code)," · "+discount(p),node("small","",terms(p))),copy);
  });
  return rows.length ? rows : [node("p","",t("noOffers"))];
}
function offers(code) {
  show(t("offers"),...couponRows(coupons().filter(p => (!code || p.code === code) && (!grocery() || !p.restaurantId))));
}
function renderHero() {
  const slides = grocery() ? [] : banners.filter(b => b.targetType !== "promo" || coupons().some(p => p.code === b.targetValue));
  if (slide >= slides.length) slide = 0;
  const b = slides[slide];
  const promo = b?.targetType === "promo" && coupons().find(p => p.code === b.targetValue);
  const key = b?.targetValue?.toLowerCase();
  const translations = {
    biryani:["বিরিয়ানি উৎসব","চাঁদপুরের গরম গরম কাচ্চি, তেহারি ও কাবাব","বিরিয়ানি দেখুন"],
    kebab:["গ্রিল ও কাবাব","তন্দুরি প্ল্যাটার ও চিকেন গ্রিল","গ্রিল দেখুন"],
  };
  const copy = bn && translations[key];
  const title = promo ? `${discount(promo)} · ${promo.code}` : copy?.[0] || b?.title || t(grocery() ? "fresh" : "headline");
  const words = title.trim().split(" ");
  const last = words.pop();
  $("#headline").replaceChildren(words.join(" ")+" ",node("span","",last));
  $("#subtitle").textContent = promo ? terms(promo) : copy?.[1] || b?.subtitle || t(grocery() ? "pantry" : "sub");
  $("#tag").textContent = t(promo ? "offers" : grocery() ? "grocery" : "picks");
  $("#cta span").textContent = promo ? t("offers") : copy?.[2] || (key === "biryani" ? "Explore biryani" : b?.ctaLabel) || t("browse");
  const image = key === "biryani" ? "brand/biryani.webp" : promo ? "brand/buzz_curry.webp" : b?.imageUrl || (grocery() ? fallback() : "brand/biryani.webp");
  if ($("#hero-photo").dataset.url !== image) {
    $("#hero-photo").dataset.url = image;
    $("#hero-photo").replaceChildren(photo(image,fallback(),false));
  }
  $("#cta").onclick = () => {
    if (promo) return offers(promo.code);
    if (b?.targetType === "restaurant") return menu({id:b.targetValue,name:b.title});
    if (b?.targetType === "category") {
      const match = cuisines.find(c => c.id.includes(key));
      resetFilters();
      if (match) category = match.id; else input.value = b.targetValue;
      load();
    }
    $("#browse").scrollIntoView({behavior:"smooth"});
  };
  $(".arrows").hidden = slides.length < 2;
  $("#dots").replaceChildren(...(slides.length < 2 ? [] : slides.map((item,i) => {
    const dot = button("",() => {slide=i;renderHero();},"");
    dot.setAttribute("aria-label",item.title);
    dot.setAttribute("aria-pressed",slide === i);
    return dot;
  })));
  $("#next").onclick = () => { slide = (slide+1)%slides.length; renderHero(); };
  $("#prev").onclick = () => { slide = (slide+slides.length-1)%slides.length; renderHero(); };
}

const cuisineName = c => text[c.id] ? t(c.id) : c.name;
let categoryPhotos = {};
function renderCategories() {
  const rail = $("#categories");
  rail.hidden = !cuisines.length;
  rail.replaceChildren(...[{id:"",name:t("all")}, ...cuisines].map(c => {
    const option = button(cuisineName(c),() => {
      category = c.id;
      input.value = "";
      load();
    },"");
    option.prepend(c.id ? photo(categoryPhotos[c.id],"brand/cloche.webp") : icon("grid"));
    option.setAttribute("aria-pressed",category === c.id);
    return option;
  }));
}
function card(r) {
  const meta = [
    r.cuisine && cuisineName({id:r.cuisineId,name:r.cuisine}),
    r.distanceKm != null && `${number(r.distanceKm)} ${t("km")}`,
    r.etaMinutes && `${number(r.etaMinutes)} ${t("minutes")}`,
    r.minOrderPoisha ? `${t("min")} ${taka(r.minOrderPoisha)}` : t("noMin"),
    r.ratingCount > 0 && `★ ${number(r.ratingAvg)}`,
  ];
  const photoBox = node("div","photo",photo(r.coverUrl || r.imageUrl));
  const name = node("span","row",r.name,icon("arrow"));
  const open = button(photoBox,() => menu(r),"show-shop");
  open.append(node("span","info",name,node("small","",...meta.filter(Boolean).map(label => node("span","",label)))));
  if (r.offer) open.append(node("span","offer",icon("tag"),discount(r.offer)));
  const save = button(icon("heart"),() => {
    if (saved.some(s => s.id === r.id)) saved = saved.filter(s => s.id !== r.id);
    else saved.push({id:r.id,name:r.name,businessType:r.businessType});
    store("saved",saved);
    mark();
    toast(t(saved.some(s => s.id === r.id) ? "saved" : "remove")+" · "+r.name);
  },"round save");
  function mark() {
    const on = saved.some(s => s.id === r.id);
    save.setAttribute("aria-pressed",on);
    save.setAttribute("aria-label",`${t(on ? "remove" : "save")} ${r.name}`);
  }
  mark();
  return node("article","shop",open,save);
}
function soldOut(item) {
  return item.is_available === 0 || item.isAvailable === false || [item.stock_status,item.stockStatus].includes("out_of_stock");
}
function product(item) {
  return node("div","product",photo(item.image_url || item.imageUrl,"brand/cloche.webp"),
    node("span","",item.name,node("small","",item.shopName || item.description || item.global_category_name || "")),
    node("strong","",soldOut(item) ? t("sold") : taka(item.price_poisha ?? item.pricePoisha)));
}
const basket = shopping({api,read,node,button,photo,t,number,taka,show,dialog,panel,icon,
  get,menu,couponRows,current:() => panelId,location:() => place,bangla:() => bn});
async function menu(shop,productId) {
  show(shop.name,node("p","",t("loading")));
  const id = panelId;
  try {
    const key = encodeURIComponent(shop.id);
    const data = await get(shop.businessType === "grocery" ? `grocery/shops/${key}` : `restaurants/${key}/menu`);
    if (id !== panelId || !dialog.open) return;
    const place = data.restaurant || data.shop;
    function display(scroll=0) {
      const content = data.items.map(item => {
        const row = button(product(item),() => {
          const offset = dialog.scrollTop;
          basket.details(item,() => display(offset));
        },"menu-item");
        row.disabled = soldOut(item);
        if (!row.disabled) row.firstChild.append(node("b","plus","+"));
        return row;
      });
      if (place.address_text) content.unshift(node("p","",place.address_text));
      if (!data.items.length) content.push(node("p","",t("noItems")));
      const tabs = ["reviews","offers"].map(tab => button(t(tab),() => basket.info(key,tab,display)));
      show(place.name,node("div","shop-tabs",...tabs),...content,basket.view());
      dialog.scrollTop = scroll;
    }
    const match = productId && data.items.find(item => item.id === productId && !soldOut(item));
    if (match) basket.details(match,display);
    else display();
  } catch {
    if (id === panelId) panel.replaceChildren(node("p","",t("failed")),button(t("retry"),() => menu(shop)));
  }
}
function renderResults() {
  const nearby = grocery() ? [] : section("restaurants_nearby");
  const featured = grocery() ? [] : section("featured_restaurants");
  const priority = [...nearby,...featured].map(r => r.id);
  const rows = items.map(r => ({...r,distanceKm:nearby.find(n => n.id === r.id)?.distanceKm}));
  const recommend = $("#sort").value === "recommended";
  if (recommend) {
    const rank = r => priority.includes(r.id) ? priority.indexOf(r.id) : priority.length;
    rows.sort((a,b) => rank(a)-rank(b));
  }
  $("#context").hidden = !place || grocery() || !recommend || !rows.length;
  $("#context").textContent = t(rows.some(r => nearby.some(n => n.id === r.id)) ? "nearby" : "noNearby");
  $("#title").replaceChildren(t(input.value.trim() ? "results" : grocery() ? "shops" : "explore"),node("span","",number(total)));
  $("#more").hidden = items.length >= total || !items.length;
  const reset = button(t("clear"),() => {resetFilters();load();});
  $("#results").replaceChildren(rows.length ? node("div","grid",...rows.map(card)) : node("div","empty",t("empty"),reset));
  if (foods.length) {
    const matches = foods.map(f => {
      const shop = items.find(r => r.id === f.shopId);
      return button(product(f),() => menu(shop,f.id),"");
    });
    $("#results").prepend(node("div","matches",...matches));
  }
}
async function load(more=false) {
  clearTimeout(debounce);
  const id = ++requestId;
  const query = {type:mode,sort:$("#sort").value};
  if (input.value.trim()) query.q = input.value.trim();
  if (category) query.cuisine = category;
  if (openOnly) query.openOnly = 1;
  if (offersOnly) query.offersOnly = 1;
  if (more) query.offset = items.length;
  $("#filters").classList.toggle("on",openOnly || offersOnly);
  $("#more").hidden = true;
  if (!more) {
    items = []; foods = [];
    $("#context").hidden = true;
    $("#title").textContent = t(query.q ? "results" : grocery() ? "shops" : "explore");
    $("#results").replaceChildren(node("div","grid",...Array.from({length:3},() => node("div","skeleton"))));
  }
  renderCategories();
  try {
    const data = await get("restaurants",query);
    if (id !== requestId) return;
    items = more ? items.concat(data.items) : data.items;
    total = data.total;
    if (!more) foods = (data.foods || []).filter(f => items.some(r => r.id === f.shopId)).slice(0,6);
    cuisines = data.cuisines || [];
    for (const r of data.items) {
      if (r.cuisineId && !categoryPhotos[r.cuisineId]) categoryPhotos[r.cuisineId] = r.coverUrl || r.imageUrl;
    }
    if (!grocery()) categoryPhotos.biryani = "brand/biryani.webp";
    renderCategories();
    renderResults();
  } catch {
    if (id !== requestId) return;
    if (more) { $("#more").hidden = false; toast(t("failed")); return; }
    $("#results").replaceChildren(node("div","empty",t("failed"),button(t("retry"),() => load())));
  }
}
function resetFilters() {
  category = input.value = "";
  openOnly = offersOnly = false;
  $("#sort").value = "recommended";
}
function filters() {
  const open = node("input"), deals = node("input");
  open.type = deals.type = "checkbox";
  open.checked = openOnly; deals.checked = offersOnly;
  show(t("filters"),node("label","",open,t("open")),node("label","",deals,t("discount")),
    button(t("apply"),() => {
      openOnly = open.checked; offersOnly = deals.checked; dialog.close(); load();
    },"wine"),button(t("clear"),() => {resetFilters();dialog.close();load();}));
}
function showSaved() {
  const cards = saved.map(s => node("div","row",button(s.name,() => menu(s),""),button(t("remove"),() => {
    saved = saved.filter(entry => entry.id !== s.id);
    store("saved",saved);
    showSaved();
    if (items.length) renderResults();
  })));
  show(t("saved"),...(cards.length ? cards : [node("p","",t("local"))]));
}
$$("[data-icon]").forEach(el => el.append(icon(el.dataset.icon)));
$$("[data-mode]").forEach(el => el.onclick = () => {
  mode = el.dataset.mode;
  slide = 0; cuisines = []; categoryPhotos = {};
  resetFilters(); localize(); renderHero(); load();
  window.scrollTo({top:0,behavior:"smooth"});
});
$$("[data-action=saved]").forEach(el => el.onclick = showSaved);
$("[data-action=search]").onclick = () => { $("#browse").scrollIntoView(); input.focus(); };
$("#location").onclick = chooseLocation;
$("#filters").onclick = filters;
$("#offers").onclick = () => offers();
$("#about").onclick = () => show(t("about"),node("p","",t("help")),appLink());
$("#language").onclick = () => {
  bn = !bn; store("bn",bn);
  localize(); renderHero(); renderCategories(); renderResults();
};
$("#more").onclick = () => load(true);
$("#sort").onchange = () => load();
$("form").onsubmit = event => { event.preventDefault(); load(); $("#browse").scrollIntoView(); };
input.oninput = () => {
  category = "";
  requestId++;
  clearTimeout(debounce);
  debounce = setTimeout(() => load(),440);
};
localize(); renderHero(); load(); loadDiscovery();
get("home/banners").then(data => { banners = data.items; renderHero(); }).catch(() => {});

// PWA: cache the app shell for fast repeat visits and offline fallback.
if ("serviceWorker" in navigator) navigator.serviceWorker.register("sw.js").catch(() => {});
let installPrompt = null;
const installBtn = $("#install");
const standalone = matchMedia("(display-mode: standalone)").matches || navigator.standalone;
if (/iphone|ipad|ipod/i.test(navigator.userAgent) && !standalone) installBtn.hidden = false;
window.addEventListener("beforeinstallprompt", event => {
  event.preventDefault();
  installPrompt = event;
  installBtn.hidden = false;
});
installBtn.onclick = async () => {
  if (installPrompt) {
    installPrompt.prompt();
    await installPrompt.userChoice.catch(() => {});
    installPrompt = null;
    installBtn.hidden = true;
    return;
  }
  show(t("install"), node("p", "", t("installHelp")), appLink());
};
