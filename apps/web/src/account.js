import { deliveryMap } from "./map.js?v=checkout1";

export function customerArea(ui, deps) {
  const { node, button, photo, show, dialog, panel, icon, t, number, taka, bangla, location } = ui;
  const { request, actionButton, field, form, accountBar, loadAccount, money, hint, tr, warning, receipt, user, sync } = deps;
  const back = () => button(tr("Back to account","অ্যাকাউন্টে ফিরুন"), home, "back");
  const live = v => dialog.open && v === current();
  const current = () => ui.current();
  const date = ts => ts ? new Date(ts).toLocaleString(bangla() ? "bn-BD" : "en-BD", { day: "numeric", month: "short", hour: "numeric", minute: "2-digit" }) : "";
  const plainDate = ts => ts ? new Date(ts).toLocaleDateString(bangla() ? "bn-BD" : "en-BD", { day: "numeric", month: "short", year: "numeric" }) : "";
  const blank = msg => node("div", "empty", msg);
  const pending = key => { try { return JSON.parse(localStorage.getItem(key)); } catch { return null; } };
  const savePending = (key, value) => { try { localStorage.setItem(key, JSON.stringify(value)); } catch { /* ignore */ } };
  const dropPending = key => { try { localStorage.removeItem(key); } catch { /* ignore */ } };
  const keyFor = (key, signature) => {
    let p = pending(key);
    if (!p || p.signature !== signature) { p = { signature, id: crypto.randomUUID() }; savePending(key, p); }
    return p.id;
  };
  const esc = s => String(s ?? "");

  const orderStatus = {
    placed: ["Order placed","অর্ডার করা হয়েছে"], accepted: ["Accepted","গৃহীত"], rejected: ["Rejected","প্রত্যাখ্যান"],
    preparing: ["Preparing","তৈরি হচ্ছে"], ready: ["Ready","প্রস্তুত"], picked_up: ["Picked up","তোলা হয়েছে"],
    on_the_way: ["On the way","পথে"], delivered: ["Delivered","পৌঁছে গেছে"], cancelled: ["Cancelled","বাতিল"],
  };
  const phase = s => orderStatus[s] ? tr(orderStatus[s][0], orderStatus[s][1]) : esc(s).replaceAll("_", " ");
  const payStatus = s => ({
    cod_due: tr("Cash on delivery","ক্যাশ অন ডেলিভারি"), paid: tr("Paid","পরিশোধিত"), unpaid: tr("Unpaid","অপরিশোধিত"),
    pending_verification: tr("Pending verification","যাচাই অপেক্ষমাণ"), refunded: tr("Refunded","ফেরত দেওয়া হয়েছে"),
  })[s] || esc(s).replaceAll("_", " ");
  const methodName = m => ({ cod: tr("Cash on delivery","ক্যাশ অন ডেলিভারি"), bkash: "bKash", nagad: "Nagad", wallet: "FoodBuzz Wallet" })[m] || esc(m);
  const ticketStatus = s => ({
    submitted: tr("Submitted","জমা দেওয়া হয়েছে"), under_review: tr("Under review","পর্যালোচনায়"), waiting_customer: tr("Waiting for you","আপনার উত্তরের অপেক্ষায়"),
    approved: tr("Approved","অনুমোদিত"), rejected: tr("Rejected","প্রত্যাখ্যান"), resolved: tr("Resolved","সমাধান হয়েছে"), closed: tr("Closed","বন্ধ"),
  })[s] || esc(s).replaceAll("_", " ");
  const categoryName = c => ({
    refund: tr("Refund","রিফান্ড"), not_delivered: tr("Not delivered","ডেলিভারি হয়নি"), missing_items: tr("Missing items","পণ্য কম"), wrong_items: tr("Wrong items","ভুল পণ্য"),
    damaged_food: tr("Damaged food","ক্ষতিগ্রস্ত খাবার"), payment: tr("Payment","পেমেন্ট"), restaurant: tr("Restaurant","রেস্তোরাঁ"), rider: tr("Rider","রাইডার"), other: tr("Other","অন্য"),
  })[c] || esc(c).replaceAll("_", " ");

  async function home() {
    show(t("account"), hint(t("loading")), back());
    const v = current();
    try {
      const [profile, notices, wallet, loyalty] = await Promise.all([
        request("profile"),
        request("notices").catch(() => ({ notices: [] })),
        request("wallet").catch(() => null),
        request("loyalty/me").catch(() => null),
      ]);
      if (!live(v)) return;
      sync(profile.user);
      const unread = (notices.notices || []).filter(n => !n.readAt).length;
      const u = profile.user;
      const profileBox = node("div", "profile-box",
        u.avatarUrl ? photo(u.avatarUrl, "brand/cloche.webp") : node("span", "avatar-fallback", icon("person")),
        node("span", "profile-text", node("strong", "", u.displayName || ""), node("small", "", u.email || ""), node("small", "", u.phone || "")));
      const menuItem = (iconName, label, action, badge) => {
        const b = actionButton(label, action, "account-row");
        b.prepend(icon(iconName));
        if (badge) b.append(node("b", "count", String(number(badge))));
        b.append(icon("right"));
        return b;
      };
      const content = [accountBar(), profileBox, node("div", "account-menu",
        menuItem("orders", tr("My orders","আমার অর্ডার"), orders),
        menuItem("pin", tr("Saved addresses","সংরক্ষিত ঠিকানা"), addresses),
        menuItem("wallet", tr("Wallet","ওয়ালেট"), walletScreen),
        menuItem("spark", tr("Rewards & membership","রিওয়ার্ড ও সদস্যতা"), rewards),
        menuItem("bell", tr("Notifications","নোটিফিকেশন"), noticesScreen, unread),
        menuItem("chat", tr("Support","সাপোর্ট"), support),
        menuItem("person", tr("Profile & settings","প্রোফাইল ও সেটিংস"), profileScreen),
        menuItem("cart", tr("Account cart","অ্যাকাউন্টের কার্ট"), loadAccount),
      )];
      if (wallet) content.push(money(tr("Wallet balance","ওয়ালেট ব্যালেন্স"), wallet.availablePoisha));
      if (loyalty) content.push(money(`${tr("Points","পয়েন্ট")} · ${number(loyalty.pointsBalance || 0)}`, loyalty.redeemValuePoisha || 0));
      show(t("account"), ...content);
    } catch (e) {
      if (live(v)) show(t("account"), hint(t("failed")), actionButton(t("retry"), home), back());
    }
  }

  async function profileScreen() {
    show(tr("Profile & settings","প্রোফাইল ও সেটিংস"), hint(t("loading")), back());
    const v = current();
    let profile;
    try { profile = await request("profile"); } catch { if (live(v)) show(tr("Profile & settings","প্রোফাইল ও সেটিংস"), hint(t("failed")), actionButton(t("retry"), profileScreen), back()); return; }
    if (!live(v)) return;
    sync(profile.user);
    const u = profile.user, s = profile.settings || { notificationsEnabled: true, offersEnabled: true };
    const name = field(tr("Full name","পুরো নাম"), "text", u.displayName || "");
    const phone = field(tr("Mobile number","মোবাইল নম্বর"), "tel", u.phone || "", 16);
    const file = node("input"); file.type = "file"; file.accept = ".jpg,.jpeg,.png,.webp,image/jpeg,image/png,image/webp";
    file.setAttribute("aria-label", tr("Profile photo","প্রোফাইলের ছবি"));
    const notif = node("input"); notif.type = "checkbox"; notif.checked = s.notificationsEnabled !== false;
    const offers = node("input"); offers.type = "checkbox"; offers.checked = s.offersEnabled !== false;
    const cur = field(tr("Current password","বর্তমান পাসওয়ার্ড"), "password", "", 128);
    const next = field(tr("New password","নতুন পাসওয়ার্ড"), "password", "", 128);
    const again = field(tr("Confirm new password","নতুন পাসওয়ার্ড আবার লিখুন"), "password", "", 128);
    cur.input.autocomplete = "current-password"; next.input.minLength = 8; next.input.placeholder = tr("At least 8 characters","অন্তত ৮টি অক্ষর");
    const avatarBox = node("div", "profile-box",
      u.avatarUrl ? photo(u.avatarUrl, "brand/cloche.webp") : node("span", "avatar-fallback", icon("person")),
      u.avatarUrl ? actionButton(tr("Remove photo","ছবি সরান"), async () => { await request("profile/photo", undefined, "DELETE"); profileScreen(); }, "back") : hint(tr("JPG, PNG or WebP, up to 1 MB.","JPG, PNG বা WebP, সর্বোচ্চ ১ MB।")));
    show(tr("Profile & settings","প্রোফাইল ও সেটিংস"), avatarBox,
      form(tr("Save profile","প্রোফাইল সংরক্ষণ করুন"), async () => {
        const data = await request("profile", { displayName: name.input.value.trim(), phone: phone.input.value.replace(/[\s-]/g, "") || null }, "PATCH");
        sync(data.user || { ...user(), displayName: name.input.value.trim(), phone: phone.input.value });
        if (file.files?.[0]) {
          const fd = new FormData(); fd.append("image", file.files[0]);
          await request("profile/photo", fd);
        }
        await request("profile/settings", { notificationsEnabled: notif.checked, offersEnabled: offers.checked }, "PATCH");
        profileScreen();
      }, name.el, phone.el, node("label", "field", tr("Profile photo","প্রোফাইলের ছবি"), file),
        node("label", "", notif, tr("Notifications","নোটিফিকেশন")),
        node("label", "", offers, tr("Offers and promotions","অফার ও প্রচার"))),
      node("h3", "", tr("Change password","পাসওয়ার্ড বদলান")),
      form(tr("Change password","পাসওয়ার্ড বদলান"), async () => {
        if (next.input.value !== again.input.value) throw new Error(tr("New passwords do not match.","নতুন পাসওয়ার্ড মিলছে না।"));
        await request("profile/password", { currentPassword: cur.input.value, newPassword: next.input.value });
        cur.input.value = next.input.value = again.input.value = "";
        show(tr("Profile & settings","প্রোফাইল ও সেটিংস"), hint(tr("Password changed.","পাসওয়ার্ড বদলানো হয়েছে।")), actionButton(t("retry"), profileScreen), back());
      }, cur.el, next.el, again.el),
      back());
  }

  async function addresses() {
    show(tr("Saved addresses","সংরক্ষিত ঠিকানা"), hint(t("loading")), back());
    const v = current();
    let data;
    try { data = await request("addresses"); } catch { if (live(v)) show(tr("Saved addresses","সংরক্ষিত ঠিকানা"), hint(t("failed")), actionButton(t("retry"), addresses), back()); return; }
    if (!live(v)) return;
    const items = data.items || [];
    const rows = items.map(a => {
      const box = node("section", "transfer", node("b", "", a.label || tr("Address","ঠিকানা")),
        hint(a.addressText), ...(a.area ? [hint(a.area)] : []),
        hint(a.isDefault ? tr("Default address","মূল ঠিকানা") : ""));
      const actions = node("div", "cart-actions");
      if (!a.isDefault) actions.append(actionButton(tr("Make default","মূল করুন"), async () => { await request(`addresses/${encodeURIComponent(a.id)}/default`, undefined, "PATCH"); addresses(); }, "back"));
      actions.append(actionButton(t("remove"), async () => { await request(`addresses/${encodeURIComponent(a.id)}`, undefined, "DELETE"); addresses(); }, "back"));
      box.append(actions);
      return box;
    });
    const label = field(tr("Label (optional)","লেবেল (ঐচ্ছিক)"), "text", "", 40, false);
    const text = field(tr("House, road and area","বাড়ি, রাস্তা ও এলাকা"), "text", "", 300);
    const area = field(tr("Area (optional)","এলাকা (ঐচ্ছিক)"), "text", "", 80, false);
    const def = node("input"); def.type = "checkbox";
    const picker = await deliveryMap(ui, location(), { lat: 23.233, lng: 90.67 });
    if (!live(v)) return;
    show(tr("Saved addresses","সংরক্ষিত ঠিকানা"),
      ...(rows.length ? rows : [blank(t("emptyCart"))]),
      node("h3", "", tr("Add address","ঠিকানা যোগ করুন")),
      form(tr("Add address","ঠিকানা যোগ করুন"), async () => {
        const coords = picker.read() || {};
        await request("addresses", { label: label.input.value.trim() || null, addressText: text.input.value.trim(), area: area.input.value.trim() || null, lat: coords.lat, lng: coords.lng, isDefault: def.checked && items.length > 0 ? true : undefined });
        addresses();
      }, label.el, text.el, area.el, picker.el, node("label", "", def, tr("Make default","মূল করুন"))),
      back());
    picker.mount();
  }

  async function orders() {
    show(tr("My orders","আমার অর্ডার"), hint(t("loading")), back());
    const v = current();
    let data;
    try { data = await request("orders?limit=20"); } catch { if (live(v)) show(tr("My orders","আমার অর্ডার"), hint(t("failed")), actionButton(t("retry"), orders), back()); return; }
    if (!live(v)) return;
    const rows = (data.items || []).map(o => {
      const b = actionButton("", () => order(o.id), "order-row");
      b.append(node("span", "order-main", node("b", "", o.orderCode || ""), node("small", "", `${o.restaurantName || ""} · ${o.status ? phase(o.status) : ""} · ${date(o.placedAt)}`)),
        node("strong", "", taka(o.totalPoisha || 0)));
      return b;
    });
    show(tr("My orders","আমার অর্ডার"), ...(rows.length ? rows : [blank(tr("No orders yet.","এখনও কোনো অর্ডার নেই।"))]), back());
  }

  async function order(id) {
    show(tr("Order details","অর্ডারের তথ্য"), hint(t("loading")), back());
    const v = current();
    let data, track = null;
    try { data = await request("orders/" + encodeURIComponent(id)); } catch { if (live(v)) show(tr("Order details","অর্ডারের তথ্য"), hint(t("failed")), actionButton(t("retry"), () => order(id)), back()); return; }
    if (!live(v)) return;
    const o = data.order;
    try { track = await request("orders/" + encodeURIComponent(id) + "/track"); } catch { /* tracking optional */ }
    if (!live(v)) return;
    const terminal = ["delivered", "cancelled", "rejected"].includes(o.status);
    const events = (o.events || []).slice().sort((a, b) => a.createdAt - b.createdAt)
      .map(e => node("div", "event", node("b", "", phase(e.status)), node("small", "", date(e.createdAt)), ...(e.note ? [hint(e.note)] : [])));
    const items = (o.items || []).map(i => node("div", "bill", node("span", "", `${number(i.qty)} × ${i.name}`), node("strong", "", taka(i.lineTotalPoisha || 0))));
    const mapBox = node("div", "track-wrap", node("div", "delivery-map track-map"), hint(track?.available ? `${tr("Rider distance","রাইডারের দূরত্ব")}: ${track.distanceKm != null ? number(track.distanceKm) + " " + t("km") : "—"}` : tr("Live rider location is not available yet.","লাইভ রাইডার অবস্থান এখনও পাওয়া যায়নি।")));
    const content = [node("h3", "", o.orderCode || ""), hint(`${o.restaurantName || ""} · ${phase(o.status)}`),
      money(methodName(o.paymentMethod), o.totalPoisha || 0), hint(payStatus(o.paymentStatus)),
      ...(o.riderName ? [hint(`${tr("Rider","রাইডার")}: ${o.riderName}`)] : []),
      ...(o.deliveryOtp ? [hint(`${tr("Delivery code","ডেলিভারি কোড")}: ${o.deliveryOtp}`)] : []),
      hint(o.addressText || ""), hint(date(o.placedAt)),
      node("h3", "", tr("Items","পণ্য")), ...items,
      money(t("subtotal"), o.subtotalPoisha || 0), money(tr("Delivery","ডেলিভারি"), o.deliveryFeePoisha || 0),
      money(tr("Discount","ছাড়"), -(o.discountPoisha || 0)), money(tr("Total","মোট"), o.totalPoisha || 0),
      mapBox, node("h3", "", tr("Status","অবস্থা")), ...(events.length ? events : [hint(phase(o.status))])];
    if (!terminal) content.push(actionButton(t("retry"), () => order(id), "outline"));
    if (o.status === "delivered") content.push(actionButton(tr("Buy again","আবার অর্ডার করুন"), async () => {
      const r = await request(`orders/${encodeURIComponent(id)}/reorder`, { idempotencyKey: keyFor("foodbuzz:reorder:" + id, "reorder") });
      dropPending("foodbuzz:reorder:" + id);
      hint(`${tr("Added to cart","কার্টে যোগ হয়েছে")} · ${number(r.added?.length || 0)}`);
      loadAccount();
    }, "outline"));
    if (o.paymentStatus === "unpaid" && ["bkash", "nagad"].includes(o.paymentMethod) && !terminal) {
      content.push(actionButton(tr("Payment","পেমেন্ট"), async () => {
        const config = await request("payments/config");
        const fresh = (await request("orders/" + encodeURIComponent(id))).order;
        receipt(fresh, config);
      }, "outline"));
    }
    const ordersBtn = actionButton(tr("My orders","আমার অর্ডার"), orders, "back");
    content.push(ordersBtn, back());
    show(tr("Order details","অর্ডারের তথ্য"), ...content);
    if (track?.available && (track.lat != null || o.lat != null || o.lng != null)) mountTrack(mapBox.querySelector(".track-map"), o, track, id);
  }

  async function mountTrack(canvas, o, track, id) {
    try {
      const L = (await import("../vendor/leaflet/leaflet.js")).default || await import("../vendor/leaflet/leaflet.js");
      if (!canvas.isConnected || !L?.map) return;
      const dest = o.lat != null && o.lng != null ? [o.lat, o.lng] : [track.lat, track.lng];
      const map = L.map(canvas, { scrollWheelZoom: false, zoomAnimation: false, fadeAnimation: false }).setView(dest, 14);
      L.tileLayer("https://tile.openstreetmap.org/{z}/{x}/{y}.png", { maxZoom: 19, attribution: '&copy; <a href="https://www.openstreetmap.org/copyright" target="_blank" rel="noopener">OpenStreetMap</a>' }).addTo(map);
      if (o.lat != null) L.circleMarker(dest, { radius: 10, color: "#fff", weight: 3, fillColor: "#840029", fillOpacity: 1 }).addTo(map);
      let rider = null;
      if (track.lat != null) rider = L.circleMarker([track.lat, track.lng], { radius: 11, color: "#fff", weight: 3, fillColor: "#ffba2c", fillOpacity: 1 }).addTo(map);
      if (rider && o.lat != null) map.fitBounds(L.latLngBounds(dest, [track.lat, track.lng]).pad(0.25));
      setTimeout(() => { try { map.invalidateSize(); } catch { /* gone */ } }, 300);
      const statusText = canvas.closest(".track-wrap")?.querySelector(".estimate");
      const timer = setInterval(async () => {
        if (!canvas.isConnected) { cleanup(); return; }
        try {
          const fresh = await request("orders/" + encodeURIComponent(id) + "/track");
          if (!canvas.isConnected || !fresh.available) return;
          if (rider && fresh.lat != null) rider.setLatLng([fresh.lat, fresh.lng]);
          if (statusText && fresh.distanceKm != null) statusText.textContent = `${tr("Rider distance","রাইডারের দূরত্ব")}: ${number(fresh.distanceKm)} ${t("km")}`;
          if (["delivered", "cancelled", "rejected"].includes(fresh.status)) cleanup();
        } catch { /* keep last position */ }
      }, 15000);
      function cleanup() { clearInterval(timer); observer.disconnect(); dialog.removeEventListener("close", cleanup); try { map.remove(); } catch { /* gone */ } }
      const observer = new MutationObserver(() => { if (!canvas.isConnected) cleanup(); });
      observer.observe(panel, { childList: true });
      dialog.addEventListener("close", cleanup);
    } catch { /* map optional */ }
  }

  async function walletScreen() {
    show(tr("Wallet","ওয়ালেট"), hint(t("loading")), back());
    const v = current();
    let bal, page;
    try { [bal, page] = await Promise.all([request("wallet"), request("wallet/transactions?limit=30&offset=0")]); }
    catch { if (live(v)) show(tr("Wallet","ওয়ালেট"), hint(t("failed")), actionButton(t("retry"), walletScreen), back()); return; }
    if (!live(v)) return;
    renderWallet(bal, page.transactions || [], page.total || 0, 0);
  }
  function renderWallet(bal, txns, total, offset) {
    const rows = txns.map(x => {
      const b = actionButton("", () => txnDetail(x.id), "order-row");
      const sign = x.status === "credited" ? "+" : x.status === "spent" ? "−" : "";
      b.append(node("span", "order-main", node("b", "", x.kind ? esc(x.kind).replaceAll("_", " ") : ""), node("small", "", `${x.orderCode || ""} · ${date(x.createdAt)}`)),
        node("strong", "", sign + taka(x.amountPoisha || 0)));
      return b;
    });
    const content = [money(tr("Available balance","ব্যবহারযোগ্য ব্যালেন্স"), bal.availablePoisha || 0),
      money(tr("Reserved","সংরক্ষিত"), bal.reservedPoisha ?? bal.pendingPoisha ?? 0),
      node("h3", "", tr("Transactions","লেনদেন")),
      ...(rows.length ? rows : [blank(tr("No transactions yet.","এখনও কোনো লেনদেন নেই।"))])];
    if (offset + txns.length < total) content.push(actionButton(t("more"), async () => {
      const next = await request(`wallet/transactions?limit=30&offset=${offset + txns.length}`);
      renderWallet(bal, txns.concat(next.transactions || []), next.total || total, offset + txns.length);
    }, "outline"));
    content.push(back());
    show(tr("Wallet","ওয়ালেট"), ...content);
  }
  async function txnDetail(id) {
    show(tr("Transaction","লেনদেন"), hint(t("loading")), back());
    const v = current();
    let data;
    try { data = await request("wallet/transactions/" + encodeURIComponent(id)); } catch { if (live(v)) show(tr("Transaction","লেনদেন"), hint(t("failed")), actionButton(t("retry"), () => txnDetail(id)), back()); return; }
    if (!live(v)) return;
    const x = data.transaction;
    const content = [money(esc(x.kind).replaceAll("_", " "), x.amountPoisha || 0), hint(x.reason || ""), hint(x.orderCode || ""), hint(date(x.createdAt))];
    if (x.balanceAfterPoisha != null) content.push(money(tr("Balance after","পরের ব্যালেন্স"), x.balanceAfterPoisha));
    if (data.refund) content.push(hint(`${tr("Refund","রিফান্ড")}: ${taka(data.refund.amountPoisha || 0)} · ${data.refund.status || ""}`));
    if (data.chain?.length > 1) content.push(node("h3", "", tr("Related entries","সংশ্লিষ্ট এন্ট্রি")), ...data.chain.map(c => hint(`${esc(c.kind).replaceAll("_", " ")} · ${taka(c.amountPoisha || 0)} · ${date(c.createdAt)}`)));
    content.push(actionButton(tr("Wallet","ওয়ালেট"), walletScreen, "back"), back());
    show(tr("Transaction","লেনদেন"), ...content);
  }

  async function rewards() {
    show(tr("Rewards & membership","রিওয়ার্ড ও সদস্যতা"), hint(t("loading")), back());
    const v = current();
    let data;
    try { data = await request("loyalty/me"); } catch { if (live(v)) show(tr("Rewards & membership","রিওয়ার্ড ও সদস্যতা"), hint(t("failed")), actionButton(t("retry"), rewards), back()); return; }
    if (!live(v)) return;
    renderRewards(data, data.history || []);
  }
  function renderRewards(d, history) {
    const redeemable = d.redeemablePoints || 0;
    const points = field(tr("Points to redeem (100 = ৳1)","রিডিমের পয়েন্ট (১০০ = ৳১)"), "number", "", 10);
    points.input.min = "100"; points.input.step = "100"; points.input.inputMode = "numeric";
    const content = [hint(`${tr("Points balance","পয়েন্ট ব্যালেন্স")}: ${number(d.pointsBalance || 0)} ${tr("points","পয়েন্ট")} · ${tr("Redeemable","রিডিমযোগ্য")} ${number(redeemable)} · ${taka(d.redeemValuePoisha || 0)}`),
      form(tr("Redeem to wallet","ওয়ালেটে রিডিম করুন"), async () => {
        const pts = Number(points.input.value);
        if (!Number.isInteger(pts) || pts < 100 || pts % 100 !== 0) throw new Error(tr("Enter points in multiples of 100.","১০০-এর গুণিতক পয়েন্ট দিন।"));
        const key = keyFor("foodbuzz:redeem-pending", String(pts));
        await request("loyalty/redeem", { points: pts, idempotencyKey: key });
        dropPending("foodbuzz:redeem-pending");
        rewards();
      }, points.el)];
    const m = d.membership;
    if (m) {
      content.push(node("h3", "", m.planName || tr("Membership","সদস্যতা")),
        hint(`${tr("Active until","সক্রিয় আছে")}: ${plainDate(m.endsAt)}`),
        hint(`${tr("Delivery discounts used","ব্যবহৃত ডেলিভারি ছাড়")}: ${number(m.deliveryDiscountsUsed || 0)}/${number(m.deliveryDiscountsTotal || 0)}`));
      if (m.birthdayRewardPoints > 0 && !m.birthdayClaimedThisYear) content.push(actionButton(tr("Claim birthday reward (%s points)","জন্মদিনের রিওয়ার্ড নিন (%s পয়েন্ট)").replace("%s", number(m.birthdayRewardPoints)), async () => {
        await request("loyalty/birthday/claim", { idempotencyKey: keyFor("foodbuzz:birthday:" + new Date().getUTCFullYear(), "birthday") });
        dropPending("foodbuzz:birthday:" + new Date().getUTCFullYear());
        rewards();
      }, "outline"));
      else if (m.birthdayClaimedThisYear) content.push(hint(tr("Birthday reward claimed this year.","এ বছর জন্মদিনের রিওয়ার্ড নেওয়া হয়েছে।")));
      if (m.vouchers?.length) content.push(node("h3", "", tr("Member vouchers","সদস্য ভাউচার")), ...m.vouchers.map(x => hint(`${x.code} · ${taka(x.valuePoisha || 0)} · ${x.status || ""} · ${plainDate(x.expiresAt)}`)));
    } else if (d.plans?.length) {
      content.push(node("h3", "", tr("Membership plans","সদস্যতার প্ল্যান")));
      for (const p of d.plans) {
        const b = p.benefits || {};
        const box = node("section", "transfer", node("b", "", p.name || ""),
          hint(`${taka(p.pricePoisha || 0)} · ${number(p.durationDays || 0)} ${tr("days","দিন")}`),
          hint([b.restaurantDiscountPct ? `${number(b.restaurantDiscountPct)}% ${tr("restaurant discount","রেস্তোরাঁ ছাড়")}` : "",
            b.groceryDiscountPct ? `${number(b.groceryDiscountPct)}% ${tr("grocery discount","মুদি ছাড়")}` : "",
            b.deliveryDiscountCount ? `${number(b.deliveryDiscountCount)} ${tr("delivery discounts","ডেলিভারি ছাড়")}` : "",
            b.monthlyVoucherCount ? `${number(b.monthlyVoucherCount)} × ${taka(b.voucherValuePoisha || 0)}` : ""].filter(Boolean).join(" · ")));
        content.push(box, actionButton(`${tr("Subscribe","সদস্য হোন")} · ${p.name}`, async () => {
          const key = keyFor("foodbuzz:subscribe:" + p.id, p.id);
          await request("loyalty/subscribe", { planId: p.id, idempotencyKey: key });
          dropPending("foodbuzz:subscribe:" + p.id);
          rewards();
        }, "outline"));
      }
    }
    content.push(node("h3", "", tr("Points history","পয়েন্ট ইতিহাস")),
      ...(history.length ? history.map(h => hint(`${h.points > 0 ? "+" : ""}${number(h.points)} · ${esc(h.kind).replaceAll("_", " ")} · ${h.reason || ""} · ${date(h.createdAt)}`)) : [blank(tr("No points history yet.","এখনও কোনো পয়েন্ট ইতিহাস নেই।"))]));
    if (history.length >= 20) content.push(actionButton(t("more"), async () => {
      const next = await request("loyalty/me?offset=" + history.length);
      renderRewards(next, history.concat(next.history || []));
    }, "outline"));
    content.push(back());
    show(tr("Rewards & membership","রিওয়ার্ড ও সদস্যতা"), ...content);
  }

  async function noticesScreen() {
    show(tr("Notifications","নোটিফিকেশন"), hint(t("loading")), back());
    const v = current();
    let data;
    try { data = await request("notices"); } catch { if (live(v)) show(tr("Notifications","নোটিফিকেশন"), hint(t("failed")), actionButton(t("retry"), noticesScreen), back()); return; }
    if (!live(v)) return;
    const list = data.notices || [];
    const rows = list.map(n => {
      const box = node("section", "transfer" + (n.readAt ? "" : " unread"), node("b", "", n.title || ""),
        hint(n.body || ""), hint(date(n.createdAt)));
      if (!n.readAt) box.append(actionButton(tr("Mark as read","পড়া হিসেবে চিহ্নিত করুন"), async () => { await request("notices/" + encodeURIComponent(n.id) + "/read", {}); noticesScreen(); }, "back"));
      if (n.orderId) box.append(actionButton(tr("View order","অর্ডার দেখুন"), () => order(n.orderId), "back"));
      return box;
    });
    show(tr("Notifications","নোটিফিকেশন"),
      ...(list.some(n => !n.readAt) ? [actionButton(tr("Mark all as read","সব পড়া হিসেবে চিহ্নিত করুন"), async () => { await request("notices/read-all", {}); noticesScreen(); }, "outline")] : []),
      ...(rows.length ? rows : [blank(tr("No notifications.","কোনো নোটিফিকেশন নেই।"))]), back());
  }

  async function support() {
    show(tr("Support","সাপোর্ট"), hint(t("loading")), back());
    const v = current();
    let data, orderOptions = [];
    try { data = await request("support/mine"); } catch { if (live(v)) show(tr("Support","সাপোর্ট"), hint(t("failed")), actionButton(t("retry"), support), back()); return; }
    if (!live(v)) return;
    try { orderOptions = (await request("orders?limit=5")).items || []; } catch { /* optional */ }
    if (!live(v)) return;
    const tickets = data.tickets || [];
    const rows = tickets.map(x => {
      const b = actionButton("", () => ticket(x.id), "order-row");
      b.append(node("span", "order-main", node("b", "", x.ticket_code || x.subject || ""), node("small", "", `${categoryName(x.category)} · ${ticketStatus(x.status)} · ${date(x.created_at)}`)));
      return b;
    });
    const cat = node("select");
    for (const c of ["refund","not_delivered","missing_items","wrong_items","damaged_food","payment","restaurant","rider","other"]) { const op = node("option", "", categoryName(c)); op.value = c; cat.append(op); }
    cat.value = "other";
    const orderSel = node("select");
    const noOrder = node("option", "", tr("No specific order","নির্দিষ্ট অর্ডার নেই")); noOrder.value = ""; orderSel.append(noOrder);
    for (const o of orderOptions) { const op = node("option", "", o.orderCode || ""); op.value = o.id; orderSel.append(op); }
    const subject = field(tr("Subject","বিষয়"), "text", "", 120);
    const desc = field(tr("Description","বর্ণনা"), "text", "", 4000);
    desc.input.type = "text";
    const refund = field(tr("Refund amount in taka (optional)","রিফান্ডের টাকা (ঐচ্ছিক)"), "number", "", 12, false);
    refund.input.min = "0"; refund.input.step = "0.01"; refund.input.inputMode = "decimal";
    show(tr("Support","সাপোর্ট"),
      ...(rows.length ? rows : [blank(tr("No support tickets yet.","এখনও কোনো সাপোর্ট টিকেট নেই।"))]),
      node("h3", "", tr("New ticket","নতুন টিকেট")),
      form(tr("Send","পাঠান"), async () => {
        const signature = JSON.stringify([cat.value, subject.input.value, desc.input.value, orderSel.value, refund.input.value]);
        const payload = { category: cat.value, subject: subject.input.value.trim(), description: desc.input.value.trim(), idempotencyKey: keyFor("foodbuzz:support-pending", signature) };
        if (orderSel.value) payload.orderId = orderSel.value;
        const amt = Number(refund.input.value);
        if (refund.input.value && Number.isFinite(amt) && amt > 0) payload.requestedRefundPoisha = Math.round(amt * 100);
        const r = await request("support", payload);
        dropPending("foodbuzz:support-pending");
        ticket(r.ticket?.id);
      }, node("label", "field", tr("Category","বিভাগ"), cat), node("label", "field", tr("Order (optional)","অর্ডার (ঐচ্ছিক)"), orderSel), subject.el, desc.el, refund.el),
      back());
  }

  async function ticket(id) {
    show(tr("Support ticket","সাপোর্ট টিকেট"), hint(t("loading")), back());
    const v = current();
    let messages, mine = [];
    try { messages = await request("support/" + encodeURIComponent(id) + "/messages"); } catch { if (live(v)) show(tr("Support ticket","সাপোর্ট টিকেট"), hint(t("failed")), actionButton(t("retry"), () => ticket(id)), back()); return; }
    try { mine = (await request("support/mine")).tickets || []; } catch { /* optional */ }
    if (!live(v)) return;
    const info = mine.find(x => x.id === id);
    const closed = info?.status === "closed";
    const me = user()?.id;
    const bubbles = (messages.messages || []).filter(m => !m.internal).map(m => {
      const mineMsg = m.sender_user_id === me;
      const box = node("div", "bubble" + (mineMsg ? " mine" : ""), node("small", "", mineMsg ? tr("You","আপনি") : tr("Support","সাপোর্ট")),
        node("p", "", m.body || ""), node("small", "", date(m.created_at)));
      return box;
    });
    const refundInfo = info && (info.refund_status && info.refund_status !== "not_requested" || info.requested_refund_poisha)
      ? node("section", "transfer", hint(`${tr("Refund","রিফান্ড")}: ${info.refund_amount_poisha ? taka(info.refund_amount_poisha) : info.requested_refund_poisha ? taka(info.requested_refund_poisha) : "—"} · ${esc(info.refund_status || "").replaceAll("_", " ")}`),
        ...(info.refund_reference ? [hint(info.refund_reference)] : []), ...(info.rejection_reason ? [hint(info.rejection_reason)] : []))
      : null;
    const content = [hint(info ? `${info.ticket_code || ""} · ${categoryName(info.category)} · ${ticketStatus(info.status)}` : "")];
    if (refundInfo) content.push(refundInfo);
    content.push(...(bubbles.length ? bubbles : [blank(tr("No messages yet.","এখনও কোনো বার্তা নেই।"))]));
    if (!closed) {
      const body = field(tr("Message","বার্তা"), "text", "", 4000);
      content.push(form(tr("Send","পাঠান"), async () => {
        const textV = body.input.value.trim();
        if (!textV) throw new Error(tr("Write a message first.","আগে বার্তা লিখুন।"));
        const key = keyFor("foodbuzz:support-msg:" + id, textV);
        await request(`support/${encodeURIComponent(id)}/messages`, { body: textV, clientKey: key });
        dropPending("foodbuzz:support-msg:" + id);
        ticket(id);
      }, body.el));
    } else content.push(hint(tr("This ticket is closed.","এই টিকেট বন্ধ আছে।")));
    content.push(actionButton(tr("Refresh","রিফ্রেশ"), () => ticket(id), "back"), actionButton(tr("Support","সাপোর্ট"), support, "back"), back());
    show(tr("Support ticket","সাপোর্ট টিকেট"), ...content);
  }

  return { home, orders, order, addresses, wallet: walletScreen, rewards, notices: noticesScreen, support, ticket, profile: profileScreen };
}
