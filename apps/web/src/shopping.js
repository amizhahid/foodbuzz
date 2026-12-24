import { checkout } from "./checkout.js?v=checkout1";
export const cartText = {
  cart:["Cart","কার্ট"], view:["View cart","কার্ট দেখুন"], add:["Add to cart","কার্টে যোগ করুন"],
  back:["Back to menu","মেনুতে ফিরুন"], keep:["Continue shopping","কেনাকাটা চালিয়ে যান"],
  emptyCart:["Your cart is empty","আপনার কার্ট খালি"], emptyHelp:["Choose items from one or more stores to get started.","এক বা একাধিক দোকান থেকে পণ্য বাছুন।"],
  subtotal:["Items subtotal","পণ্যের মোট মূল্য"], estimate:["Saved in this browser. Sign in to combine with your account cart and check delivery fees and discounts.","এই ব্রাউজারে সংরক্ষিত। অ্যাকাউন্টের কার্টে যোগ করে ডেলিভারি ফি ও ছাড় দেখতে লগইন করুন।"],
  instructions:["Special instructions (optional)","বিশেষ নির্দেশনা (ঐচ্ছিক)"], edit:["Edit","সম্পাদনা"], update:["Update cart","কার্ট হালনাগাদ করুন"],
  increase:["Increase quantity","পরিমাণ বাড়ান"], decrease:["Decrease quantity","পরিমাণ কমান"],
  chooseOptions:["Select","বাছুন"], limit:["Maximum 20 per selection.","প্রতি নির্বাচনে সর্বোচ্চ ২০টি।"],
  closed:["This store is closed. Try again when it opens.","দোকান এখন বন্ধ। খোলার পর আবার চেষ্টা করুন।"],
  stock:["Not enough stock. Try a smaller quantity.","পর্যাপ্ত মজুত নেই। পরিমাণ কমান।"],
  changed:["The price or options changed. Reopen the menu to review the latest details.","দাম বা বিকল্প বদলেছে। মেনু আবার খুলুন।"],
  conflict:["Your cart changed in another tab. Reopen it to continue.","অন্য ট্যাবে কার্ট বদলেছে। আবার খুলুন।"],
  storage:["Unable to save this cart. Check your browser storage.","কার্ট সংরক্ষণ করা যায়নি। ব্রাউজারের স্টোরেজ দেখুন।"],
  reviews:["Reviews","রিভিউ"], noReviews:["No reviews yet.","এখনও কোনো রিভিউ নেই।"],
  verified:["Verified order","যাচাইকৃত অর্ডার"], reply:["Store reply","দোকানের উত্তর"],
  clearCart:["Clear cart","কার্ট খালি করুন"], confirmClear:["Remove all items?","সব পণ্য সরাবেন?"], cancel:["Cancel","বাতিল"],
};

export function shopping(helpers) {
  const {api,read,node,button,photo,t,number,taka,show,dialog,panel,icon,get,menu,couponRows,current} = helpers;
  const key = "guest-cart-v1";
  const load = () => read(key,[]);
  let rows = load();
  const account = checkout(helpers,{
    load,cart,refresh:update,
    replace(previous,next) {
      if (JSON.stringify(previous) !== JSON.stringify(load())) throw new Error(t("conflict"));
      localStorage.setItem("foodbuzz:"+key,JSON.stringify(next));
      rows = next;
      update();
    },
  });
  const count = () => number(rows.reduce((sum,r) => sum+r.qty,0));
  const total = list => list.reduce((sum,r) => sum+r.qty*r.unitPricePoisha,0);
  const selected = row => row.modifiers.map(m => m.optionId).sort();
  const identity = (id,ids,note) => JSON.stringify([id,ids,note]);
  const itemId = row => identity(row.menuItemId,selected(row),row.note);
  const notice = () => {
    const message = node("p","cart-error");
    message.setAttribute("role","alert");
    return message;
  };
  function update() {
    document.querySelectorAll(".count").forEach(el => {
      el.textContent = number(account.count()+rows.reduce((sum,r) => sum+r.qty,0));
      el.hidden = !rows.length && !account.count();
    });
  }
  function view() {
    const el = button(`${t("view")} · ${count()} · ${taka(total(rows))}`,cart,"wine sticky-cart");
    el.prepend(icon("cart"));
    el.hidden = !rows.length;
    return el;
  }
  function commit(next,error) {
    try {
      if (JSON.stringify(load()) !== JSON.stringify(rows)) {
        error.textContent = t("conflict");
        return;
      }
      localStorage.setItem("foodbuzz:"+key,JSON.stringify(next));
    } catch {
      error.textContent = t("storage");
      return;
    }
    rows = next;
    update();
    cart();
  }
  function stepper(qty,change) {
    const minus = button("−",() => change(qty-1),"");
    const plus = button("+",() => change(qty+1),"");
    minus.setAttribute("aria-label",t("decrease"));
    plus.setAttribute("aria-label",t("increase"));
    minus.disabled = qty <= 1;
    plus.disabled = qty >= 20;
    return node("div","stepper",minus,node("b","",number(qty)),plus);
  }

  // Only the read-only guest preview supplies prices and modifier snapshots.
  // The note stays on this device. Never post a guest line to the account cart.
  async function save({id,qty,ids,note,price},editing,error) {
    const version = current();
    const rest = rows.filter(r => r !== editing);
    const match = rest.find(r => itemId(r) === identity(id,ids,note));
    qty += match?.qty ?? 0;
    if (qty > 20) { error.textContent = t("limit"); return; }
    const controls = [...panel.querySelectorAll("button,input,textarea")].filter(el => !el.disabled);
    controls.forEach(el => el.disabled = true);
    error.textContent = t("loading");
    try {
      const response = await fetch(api+"/v1/cart/guest-item",{
        method:"POST",credentials:"omit",headers:{"Content-Type":"application/json"},
        body:JSON.stringify({menuItemId:id,qty,optionIds:ids}),signal:AbortSignal.timeout(12000),
      });
      const data = await response.json();
      if (version !== current() || !dialog.open) return;
      if (!response.ok) {
        const reason = {restaurant_closed:"closed",insufficient_stock:"stock",item_unavailable:"sold",
          item_out_of_stock:"sold",restaurant_unavailable:"sold",invalid_modifier:"changed",invalid_modifier_selection:"changed"};
        error.textContent = t(reason[data.error] || "failed");
        return;
      }
      if (data.unitPricePoisha !== price || data.menuItemId !== id ||
          JSON.stringify(selected(data)) !== JSON.stringify(ids)) {
        error.textContent = t("changed");
        return;
      }
      const line = {...data,qty,note};
      // Keep stores in first-added order even when an edit merges two variants.
      const next = [];
      let inserted = false;
      for (const row of rows) {
        if (row !== editing && row !== match) next.push(row);
        else if (!inserted) {
          next.push(line);
          inserted = true;
        }
      }
      if (!inserted) next.push(line);
      commit(next,error);
    } catch { error.textContent = t("failed"); }
    finally { controls.forEach(el => el.disabled = false); }
  }

  function details(item,back,editing) {
    const groups = item.modifiers || [];
    const chosen = new Set(editing ? selected(editing) : []);
    const note = node("textarea");
    note.maxLength = 200;
    note.rows = 2;
    note.value = editing?.note || "";
    note.placeholder = t("instructions");
    note.setAttribute("aria-label",note.placeholder);
    let qty = editing?.qty || 1;
    const error = notice();
    const controls = node("div","buy-row");
    const checks = groups.map(group => {
      const label = `${group.name} · ${t("chooseOptions")} ${number(group.minSelect)}–${number(group.maxSelect)}`;
      const box = node("fieldset","options",node("legend","",label));
      for (const option of group.options) {
        const input = node("input");
        input.type = group.maxSelect === 1 && group.minSelect === 1 ? "radio" : "checkbox";
        input.name = group.id;
        input.value = option.id;
        input.checked = chosen.has(option.id);
        input.onchange = refresh;
        const delta = option.priceDeltaPoisha;
        box.append(node("label","",input,option.name,node("small","",delta ? (delta>0 ? "+" : "−")+taka(Math.abs(delta)) : "")));
      }
      return box;
    });
    function refresh() {
      const ids = [];
      let valid = true, price = item.price_poisha ?? item.pricePoisha;
      checks.forEach((box,i) => {
        const group = groups[i];
        const inputs = [...box.querySelectorAll("input")];
        const active = inputs.filter(input => input.checked);
        if (active.length < group.minSelect || active.length > group.maxSelect) valid = false;
        for (const input of inputs) {
          input.disabled = input.type !== "radio" && !input.checked && active.length >= group.maxSelect;
          if (input.checked) {
            ids.push(input.value);
            price += group.options.find(o => o.id === input.value).priceDeltaPoisha;
          }
        }
      });
      const add = button(`${t(editing ? "update" : "add")} · ${taka(qty*price)}`,() =>
        save({id:item.id,qty,ids:ids.sort(),note:note.value.trim(),price},editing,error),"wine");
      add.disabled = !valid || ids.length > 50;
      controls.replaceChildren(stepper(qty,n => {qty=n;refresh();}),add);
      error.textContent = "";
    }
    const content = [button(t(editing ? "cart" : "back"),() => back(),"back")];
    const image = item.imageUrl || item.image_url;
    if (image) content.push(node("div","detail-photo",photo(image,"brand/cloche.webp",false)));
    if (item.description) content.push(node("p","",item.description));
    show(item.name,...content,...checks,note,error,controls);
    refresh();
  }

  async function edit(row) {
    show(row.name,node("p","",t("loading")));
    const version = current();
    try {
      const id = encodeURIComponent(row.restaurantId);
      const data = await get(row.businessType === "grocery" ? `grocery/shops/${id}` : `restaurants/${id}/menu`);
      if (version !== current() || !dialog.open) return;
      const item = data.items.find(i => i.id === row.menuItemId);
      if (item) return details(item,cart,row);
      show(row.name,t("sold"),button(t("cart"),cart));
    } catch {
      if (version === current() && dialog.open) show(row.name,t("failed"),button(t("cart"),cart));
    }
  }
  function cart() {
    rows = load();
    update();
    const keep = button(t("keep"),() => dialog.close(),"wine");
    if (!rows.length) {
      if (account.signedIn()) return account.start();
      show(t("cart"),node("div","empty-cart",icon("cart"),node("h3","",t("emptyCart")),node("p","",t("emptyHelp"))),keep,account.entry(false));
      return;
    }
    const groups = new Map();
    for (const row of rows) {
      if (!groups.has(row.restaurantId)) groups.set(row.restaurantId,[]);
      groups.get(row.restaurantId).push(row);
    }
    const content = [];
    for (const [id,list] of groups) {
      const {restaurantName:name,businessType} = list[0];
      const link = button(name,() => menu({id,name,businessType}),"store-link");
      link.append(icon("right"));
      const box = node("section","cart-store",node("div","cart-heading",link,taka(total(list))));
      for (const row of list) {
        const error = notice();
        const remove = () => commit(rows.filter(r => r !== row),error);
        const adjust = stepper(row.qty,qty => {
          if (qty < row.qty) return commit(rows.map(r => r===row ? {...r,qty} : r),error);
          save({id:row.menuItemId,qty,ids:selected(row),note:row.note,price:row.unitPricePoisha},row,error);
        });
        const description = [...row.modifiers.map(m => m.name),row.note].filter(Boolean).join(" · ");
        const info = node("div","product",photo(row.imageUrl,"brand/cloche.webp"),
          node("span","",row.name,node("small","",description)),node("strong","",taka(total([row]))));
        box.append(info,node("div","cart-actions",button(t("edit"),() => edit(row),"back"),
          button(t("remove"),remove,"back"),adjust),error);
      }
      content.push(box);
    }
    const clear = button(t("clearCart"),() => {
      const error = notice();
      show(t("confirmClear"),button(t("cancel"),cart),button(t("clearCart"),() => commit([],error),"wine"),error);
    },"back");
    show(`${t("cart")} · ${count()}`,...content,node("div","cart-total",node("span","",t("subtotal")),node("strong","",taka(total(rows)))),
      node("p","estimate",t("estimate")),account.entry(true),button(t("keep"),() => dialog.close()),clear);
  }
  async function info(id,tab,back) {
    const returnButton = button(t("back"),() => back(),"back");
    show(t(tab),returnButton,node("p","",t("loading")));
    const version = current();
    try {
      const data = await get(`restaurants/${id}/${tab === "offers" ? "coupons" : "reviews"}`);
      if (version !== current() || !dialog.open) return;
      if (tab === "offers") return panel.replaceChildren(returnButton,...couponRows(data.items));
      const reviews = data.items.map(r => {
        const review = node("article","review",node("strong","",`★ ${number(r.rating)} · ${r.customerName}`));
        if (r.isVerified) review.append(node("small","",t("verified")));
        if (r.comment) review.append(node("p","",r.comment));
        if (r.ownerReply) review.append(node("p","",`${t("reply")}: ${r.ownerReply}`));
        return review;
      });
      panel.replaceChildren(returnButton,...(reviews.length ? reviews : [t("noReviews")]));
    } catch {
      if (version === current()) panel.replaceChildren(returnButton,t("failed"),button(t("retry"),() => info(id,tab,back)));
    }
  }
  document.querySelectorAll("[data-action=cart]").forEach(el => el.onclick = cart);
  window.addEventListener("storage",event => {
    if (event.key !== "foodbuzz:"+key && event.key !== null) return;
    if (dialog.open) dialog.close();
    rows = load();
    update();
  });
  return {details,info,view,update};
}
