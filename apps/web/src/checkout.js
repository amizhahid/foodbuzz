import { deliveryMap } from "./map.js?v=prod1";
import { customerArea } from "./account.js?v=prod1";

export function checkout(ui,guest) {
  const {api,node,button,show,dialog,panel,current,t,taka,number,bangla,location} = ui;
  const tr = (en,bn) => bangla() ? bn : en;
  const sessionKey = "foodbuzz:customer";
  let session;
  try { session = JSON.parse(sessionStorage.getItem(sessionKey)); } catch { /* private browsing */ }
  let busy = false;
  let draft = {};
  let accountCount = 0;
  const signedIn = () => session?.user?.role === "customer";
  const accountKey = () => `foodbuzz:pending-order:${session.user.id}`;
  const setSession = value => {
    session = value;
    if (value) sessionStorage.setItem(sessionKey,JSON.stringify(value));
    else {
      sessionStorage.removeItem(sessionKey);
      draft = {};
      accountCount = 0;
      guest.refresh();
    }
  };
  const checkoutLabel = () => tr("Checkout","চেকআউট");
  const loginLabel = () => tr("Sign in","লগইন");
  const accountLabel = () => tr("Account cart","অ্যাকাউন্টের কার্ট");
  const recentLabel = () => tr("Recent orders","সাম্প্রতিক অর্ডার");
  const warning = () => node("p","test-warning",tr("Live store · Double-check your delivery pin and payment before ordering.","লাইভ স্টোর · অর্ডারের আগে ডেলিভারির পিন ও পেমেন্ট যাচাই করুন।"));
  const money = (label,value) => node("div","bill",node("span","",label),node("strong","",value<0 ? "−"+taka(-value) : taka(value)));
  const hint = value => node("p","estimate",value);
  const changed = () => tr("Cart or charges changed. Review again before ordering.","কার্ট বা খরচ বদলেছে। অর্ডারের আগে আবার দেখুন।");
  const manual = method => ["bkash","nagad"].includes(method);
  const methodName = method => ({
    cod:tr("Cash on delivery","ক্যাশ অন ডেলিভারি"),bkash:"bKash",nagad:"Nagad",wallet:"FoodBuzz Wallet",
  })[method];
  const errorText = e => {
    const messages = {
      invalid_credentials:tr("Incorrect email or password.","ইমেইল বা পাসওয়ার্ড ভুল।"),
      email_already_registered:tr("Email already registered. Sign in instead.","ইমেইল নিবন্ধিত আছে। লগইন করুন।"),
      unauthorized:tr("Session expired. Sign in again.","সেশন শেষ। আবার লগইন করুন।"),
      too_many_login_attempts:tr("Too many attempts. Try again later.","অনেকবার চেষ্টা করেছেন। পরে আবার চেষ্টা করুন।"),
      outside_delivery_zone:tr("This pin is outside the delivery zone.","পিনটি ডেলিভারি এলাকার বাইরে।"),
      outside_bangladesh:tr("Choose a location in Bangladesh.","বাংলাদেশের অবস্থান বেছে নিন।"),
      restaurant_closed:t("closed"),business_closed:t("closed"),insufficient_stock:t("stock"),
      item_unavailable:t("sold"),item_no_longer_available:t("sold"),qty_limit_exceeded:t("limit"),
      invalid_promo:tr("Invalid or expired coupon.","কুপন ভুল বা মেয়াদ শেষ।"),
      promo_min_order_not_met:`${t("min")} ${taka(e.data?.minOrderPoisha || 0)}`,
      multi_vendor_platform_only:tr("These stores cannot share a delivery.","এই দোকানগুলোর একসঙ্গে ডেলিভারি সম্ভব নয়।"),
      insufficient_wallet_balance:tr("Insufficient wallet balance.","ওয়ালেটে পর্যাপ্ত টাকা নেই।"),
      cart_empty:t("emptyCart"),
    };
    return messages[e.code] || (e.code ? e.code.replaceAll("_"," ") : e.message || t("failed"));
  };
  async function request(path,body,method=body ? "POST" : "GET",key,auth=true) {
    const headers = {};
    if (auth) headers.Authorization = `Bearer ${session.accessToken}`;
    const upload = body instanceof FormData;
    if (body && !upload) headers["Content-Type"] = "application/json";
    if (key) headers["Idempotency-Key"] = key;
    const response = await fetch(`${api}/v1/${path}`,{
      method,headers,body:upload ? body : JSON.stringify(body),credentials:"omit",cache:"no-store",signal:AbortSignal.timeout(20000),
    });
    const data = await response.json();
    if (!response.ok) throw Object.assign(new Error(t("failed")),{status:response.status,code:data.error,data});
    return data;
  }
  async function authenticate(path,body) {
    const next = await request("auth/"+path,body,"POST",null,false);
    if (next.user.role !== "customer" || (path === "refresh" && next.user.id !== session.user.id)) {
      await logout(next);
      throw new Error(tr("Use a customer account.","ক্রেতার অ্যাকাউন্ট ব্যবহার করুন।"));
    }
    setSession({...next,expires:Date.now()+next.expiresIn*1000});
  }
  async function logout(old=session) {
    setSession(null);
    await request("auth/logout",{refreshToken:old.refreshToken},"POST",null,false).catch(() => {});
  }
  // Serialize checkout actions, including refresh-token rotation and transfer retries.
  async function run(action) {
    if (busy) return;
    busy = true;
    const old = current();
    const error = node("p","cart-error",t("loading"));
    error.setAttribute("role","status");
    panel.querySelector(".checkout-status")?.remove();
    error.classList.add("checkout-status");
    panel.append(error);
    panel.inert = true;
    dialog.setAttribute("aria-busy","true");
    document.querySelector("#close").disabled = true;
    try {
      if (session && session.expires < Date.now()+60000) {
        await authenticate("refresh",{refreshToken:session.refreshToken});
      }
      if (dialog.open && old === current()) await action();
      error.remove();
    } catch (e) {
      if (e.status === 401 && !["invalid_credentials","invalid_current_password"].includes(e.code)) {
        setSession(null);
        login(false,errorText(e));
      } else if (dialog.open) {
        error.textContent = errorText(e);
        panel.append(error);
        error.scrollIntoView({block:"nearest"});
      }
    } finally {
      busy = false;
      panel.inert = false;
      document.querySelector("#close").disabled = false;
      dialog.removeAttribute("aria-busy");
    }
  }
  dialog.addEventListener("cancel",event => {if (busy) event.preventDefault();});
  dialog.addEventListener("click",event => {if (busy) event.stopImmediatePropagation();},true);
  const actionButton = (label,action,cls="wine") => button(label,() => run(action),cls);
  function field(label,type="text",value="",max=80,required=true) {
    const input = node("input");
    Object.assign(input,{type,value:value || "",required,maxLength:max});
    if (type === "tel") {
      input.value = input.value.replace(/[\s-]/g,"");
      input.pattern = "\\+?[0-9]{11,15}";
    }
    const el = node("label","field",label,input);
    return {input,el};
  }
  function form(label,action,...children) {
    const submit = button(label,null,"wine");
    submit.type = "submit";
    const el = node("form","checkout-form",...children,submit);
    el.onsubmit = event => {event.preventDefault();run(action);};
    return el;
  }
  function login(register=false,message="",destination=loadAccount) {
    const email = field(tr("Email","ইমেইল"),"email","",254);
    const name = field(tr("Full name","পুরো নাম"));
    const pass = field(tr("Password","পাসওয়ার্ড"),"password","",128);
    email.input.autocomplete = "username";
    pass.input.autocomplete = register ? "new-password" : "current-password";
    if (register) {
      pass.input.minLength = 8;
      pass.input.placeholder = tr("At least 8 characters","অন্তত ৮টি অক্ষর");
    }
    const create = tr("Create customer account","ক্রেতার অ্যাকাউন্ট খুলুন");
    const title = register ? create : loginLabel();
    show(title,warning(),...(message ? [hint(message)] : []),
      form(title,async () => {
        const body = {email:email.input.value.trim(),password:pass.input.value};
        if (register) Object.assign(body,{name:name.input.value.trim(),accountType:"customer"});
        await authenticate(register ? "register" : "login/password",body);
        pass.input.value = "";
        show(t("account"),actionButton(t("retry"),destination));
        await destination();
      },...(register ? [name.el] : []),email.el,pass.el),
      button(register ? loginLabel() : create,() => login(!register,"",destination),"back"));
  }
  function start() {
    if (!signedIn()) return login();
    show(accountLabel(),actionButton(t("retry"),loadAccount));
    return run(loadAccount);
  }
  const entry = hasItems => button(hasItems ? checkoutLabel() : tr("Sign in to view your cart","কার্ট দেখতে লগইন করুন"),start,hasItems ? "wine" : "outline");
  function accountBar() {
    return node("div","account-bar",node("span","",session.user.email),
      actionButton(tr("Sign out","লগআউট"),async () => {await logout();dialog.close();},"back"));
  }
  async function loadAccount() {
    const data = await request("cart");
    account(data);
  }
  function account(data) {
    accountCount = data.itemCount;
    guest.refresh();
    const lines = guest.load();
    const content = [accountBar()];
    if (lines.length) {
      content.push(node("section","transfer",
        hint(tr("Move browser items into this account’s cart. Existing items stay in the cart, including items added in the app.",
          "ব্রাউজারের পণ্য এই অ্যাকাউন্টের কার্টে যোগ করুন। অ্যাপের আগের পণ্যও থাকবে।")),
        ...lines.map(row => node("small","",`${number(row.qty)} × ${row.name} · ${row.restaurantName}`)),
        actionButton(tr("Move items to account","অ্যাকাউন্টে যোগ করুন"),() => transfer(lines)),
        button(tr("Edit browser cart","ব্রাউজারের কার্ট বদলান"),guest.cart,"back")));
    }
    for (const store of data.businesses) {
      const box = node("section","cart-store",money(store.name,store.subtotalPoisha));
      for (const item of store.items) {
        const url = "cart/items/"+encodeURIComponent(item.id);
        const adjust = qty => async () => account(await request(url,{qty},"PATCH"));
        const minus = actionButton("−",adjust(item.qty-1),"");
        const plus = actionButton("+",adjust(item.qty+1),"");
        minus.disabled = item.qty <= 1;
        plus.disabled = item.qty >= 20;
        minus.setAttribute("aria-label",t("decrease"));
        plus.setAttribute("aria-label",t("increase"));
        const detail = [...item.modifiers.map(m => m.name),item.note].filter(Boolean).join(" · ");
        box.append(money(item.name,item.lineTotalPoisha),hint(detail),node("div","cart-actions",
          actionButton(t("remove"),async () => account(await request(url,undefined,"DELETE")),"back"),
          node("div","stepper",minus,number(item.qty),plus)));
      }
      content.push(box);
    }
    if (data.itemCount) {
      const promo = field(tr("Coupon code","কুপন কোড"),"text",data.promo?.code,60);
      content.push(data.promo
        ? actionButton(`${data.promo.code} · ${t("remove")}`,async () => account(await request("cart/promo",undefined,"DELETE")),"outline")
        : form(t("apply"),async () => account(await request("cart/promo",{code:promo.input.value.trim()})),promo.el));
      content.push(money(t("subtotal"),data.subtotalPoisha));
      if (!lines.length) content.push(actionButton(tr("Delivery details","ডেলিভারির তথ্য"),() => delivery(data)));
    } else if (!lines.length) content.push(hint(t("emptyCart")),button(t("keep"),() => dialog.close(),"wine"));
    content.push(actionButton(t("account"),area.home,"outline"));
    show(accountLabel(),...content);
  }
  async function transfer(previous) {
    // Keep each retry key on the original guest row until the server acknowledges it.
    let lines = previous.map(r => ({...r,transferKey:r.transferKey || crypto.randomUUID()}));
    guest.replace(previous,lines);
    let data;
    while (lines.length) {
      const [row,...remaining] = lines;
      try {
        data = await request("cart/items",{menuItemId:row.menuItemId,qty:row.qty,note:row.note,
          optionIds:row.modifiers.map(m => m.optionId)},"POST","guest:"+row.transferKey);
        guest.replace(lines,remaining);
      } catch (e) {
        show(accountLabel(),hint(row.name),actionButton(t("retry"),loadAccount),button(t("cart"),guest.cart));
        throw e;
      }
      lines = remaining;
    }
    account(data);
  }

  async function delivery(cart) {
    const {items} = await request("addresses");
    const saved = items.filter(a => a.lat != null && a.lng != null);
    const customer = session.user;
    const phone = field(tr("Mobile number","মোবাইল নম্বর"),"tel",draft.customerPhone || customer.phone,16);
    phone.input.placeholder = "01XXXXXXXXX";
    const name = field(tr("Recipient","প্রাপকের নাম"),"text",draft.customerName || customer.displayName);
    const address = field(tr("House, road and area","বাড়ি, রাস্তা ও এলাকা"),"text",draft.addressText || location()?.area,300);
    const note = field(tr("Delivery instructions (optional)","ডেলিভারির নির্দেশনা (ঐচ্ছিক)"),"text",draft.deliveryInstructions,300,false);
    const voucher = field(tr("Member voucher (optional)","সদস্য ভাউচার (ঐচ্ছিক)"),"text",draft.membershipVoucherCode,80,false);
    const picker = await deliveryMap(ui,draft.lat != null ? draft : location(),cart.businesses[0]);
    const choices = saved.map(a => button(`${a.label || "⌖"} · ${a.addressText}`,() => {
      address.input.value = a.addressText;
      picker.pin(a.lat,a.lng);
    },"saved-address"));
    show(tr("Delivery details","ডেলিভারির তথ্য"),
      form(tr("Calculate delivery fee","ডেলিভারি ফি দেখুন"),async () => {
        const coords = picker.read();
        if (!coords || !address.input.value.trim()) throw new Error(tr("Enter an address and pin your delivery point.","ঠিকানা লিখে ম্যাপে পিন দিন।"));
        draft = {customerPhone:phone.input.value,customerName:name.input.value.trim(),addressText:address.input.value.trim(),
          deliveryInstructions:note.input.value.trim(),membershipVoucherCode:voucher.input.value.trim() || undefined,...coords};
        await review(cart);
      },name.el,phone.el,...choices,address.el,picker.el,note.el,voucher.el),
      actionButton(accountLabel(),loadAccount,"back"));
    picker.mount();
  }
  const fingerprint = cart => JSON.stringify([cart.promo?.code,cart.items.map(i =>
    [i.id,i.menuItemId,i.qty,i.unitPricePoisha,i.note,i.modifiers.map(m => m.optionId)])]);
  const charges = q => JSON.stringify([q.subtotalPoisha,q.deliveryFeePoisha,q.discountPoisha,q.totalPoisha,q.promoCode,q.deliveryType]);
  async function quote(cart) {
    const latest = await request("cart");
    if (fingerprint(cart) !== fingerprint(latest)) {
      account(latest);
      throw new Error(changed());
    }
    const q = await request("orders/quote",{lat:draft.lat,lng:draft.lng,membershipVoucherCode:draft.membershipVoucherCode});
    if (q.subtotalPoisha !== cart.subtotalPoisha || q.promoCode !== (cart.promo?.code || null)) throw new Error(changed());
    return q;
  }
  async function review(cart) {
    const q = await quote(cart);
    const [config,wallet] = await Promise.all([request("payments/config"),request("wallet").catch(() => null)]);
    const options = node("fieldset","options",node("legend","",tr("Payment method","পেমেন্ট পদ্ধতি")));
    const info = hint("");
    const confirm = actionButton(`${tr("Place order","অর্ডার করুন")} · ${taka(q.totalPoisha)}`,async () => {
      const paymentMethod = options.querySelector("input:checked").value;
      await place(cart,{...draft,deliveryType:q.deliveryType,paymentMethod},q,config);
    });
    for (const method of ["cod","bkash","nagad","wallet"]) {
      const radio = node("input");
      Object.assign(radio,{type:"radio",name:"payment",value:method,checked:method==="cod"});
      radio.disabled = method === "wallet" ? !wallet || wallet.availablePoisha < q.totalPoisha
        : !config.methods.includes(method) || (manual(method) && !config[method]?.number);
      radio.onchange = () => {
        info.textContent = manual(method) ? tr("After ordering, submit a test transaction ID for verification.","অর্ডারের পরে যাচাইয়ের জন্য টেস্ট ট্রানজ্যাকশন আইডি দিন।")
          : method === "wallet" ? tr("This will debit your FoodBuzz Wallet.","FoodBuzz ওয়ালেট থেকে টাকা কাটা হবে।") : "";
      };
      const balance = method==="wallet" && wallet ? taka(wallet.availablePoisha) : "";
      options.append(node("label","",radio,methodName(method),node("small","",balance || (radio.disabled ? t("sold") : ""))));
    }
    show(tr("Review order","অর্ডার যাচাই"),warning(),hint(`${draft.customerName} · ${draft.customerPhone}`),
      hint(draft.addressText),hint(draft.deliveryInstructions),
      ...cart.businesses.map(b => node("section","transfer",node("b","",b.name),
        ...b.items.flatMap(i => [money(`${number(i.qty)} × ${i.name}`,i.lineTotalPoisha),
          hint([...i.modifiers.map(m => m.name),i.note].filter(Boolean).join(" · "))]))),
      money(t("subtotal"),q.subtotalPoisha),
      money(`${tr("Delivery","ডেলিভারি")} · ${number(q.distanceKm)} ${t("km")}`,q.deliveryFeePoisha),
      money([tr("Discount","ছাড়"),q.promoCode,q.membershipPreview?.planName,draft.membershipVoucherCode].filter(Boolean).join(" · "),-q.discountPoisha),
      money(tr("Total","মোট"),q.totalPoisha),options,info,confirm,
      actionButton(t("edit"),() => delivery(cart),"outline"),actionButton(accountLabel(),loadAccount,"back"));
  }
  async function place(cart,body,q,config) {
    // A lost response must never turn a retry into a second order. Store no address or phone here.
    const submit = async () => {
      const latest = await quote(cart);
      if (charges(latest) !== charges(q)) {
        account(cart);
        throw new Error(changed());
      }
      const key = accountKey();
      const signature = JSON.stringify(cart.items.map(i => i.id).sort());
      let pending = JSON.parse(localStorage.getItem(key));
      if (!pending || pending.signature !== signature) pending = {signature,id:crypto.randomUUID()};
      localStorage.setItem(key,JSON.stringify(pending));
      let result;
      try {
        result = await request("orders",body,"POST",pending.id);
      } catch (e) {
        if (e.status && e.status < 500) throw e;
        show(tr("Order not confirmed","অর্ডার নিশ্চিত হয়নি"),
          hint(tr("Check recent orders before retrying.","আবার চেষ্টা করার আগে সাম্প্রতিক অর্ডার দেখুন।")),
          actionButton(recentLabel(),recent),actionButton(accountLabel(),loadAccount,"outline"));
        return;
      }
      localStorage.removeItem(key);
      draft = {};
      accountCount = 0;
      guest.refresh();
      receipt(result.order,config,true);
    };
    if (navigator.locks) return navigator.locks.request(accountKey(),submit);
    return submit();
  }
  const recent = () => area.orders();
  function receipt(order,config,placed=false) {
    const method = order.paymentMethod;
    const status = {cod_due:methodName("cod"),paid:tr("Paid","পরিশোধিত"),unpaid:tr("Unpaid","অপরিশোধিত"),
      pending_verification:tr("Pending verification","যাচাই অপেক্ষমাণ")};
    const content = [warning(),node("h3","",order.orderCode),hint(`${order.restaurantName} · ${order.status}`),
      money(methodName(method),order.totalPoisha),hint(status[order.paymentStatus] || order.paymentStatus)];
    if (manual(method) && order.paymentStatus === "unpaid" && order.status !== "cancelled" && config[method]?.number) {
      const sender = field(tr("Sender number","প্রেরকের নম্বর"),"tel","",16);
      const trx = field(tr("Test transaction ID","টেস্ট ট্রানজ্যাকশন আইডি"),"text","",20);
      trx.input.pattern = "[a-zA-Z0-9]{6,20}";
      content.push(hint(`${methodName(method)} · ${config[method].number}`),
        form(tr("Submit for verification","যাচাইয়ের জন্য জমা দিন"),async () => {
          const data = await request(`orders/${encodeURIComponent(order.id)}/payment/claim`,{
            method,trxId:trx.input.value.toUpperCase(),senderNumber:sender.input.value,amountPoisha:order.totalPoisha,
          });
          receipt({...order,paymentStatus:data.paymentStatus},config);
        },sender.el,trx.el));
    }
    show(placed ? tr("Order placed","অর্ডার করা হয়েছে") : tr("Order details","অর্ডারের তথ্য"),...content,
      actionButton(tr("View order","অর্ডার দেখুন"),() => area.order(order.id),"outline"),
      button(t("keep"),() => dialog.close(),"outline"),actionButton(recentLabel(),recent,"back"));
  }
  const area = customerArea(ui,{request,actionButton,field,form,accountBar,loadAccount,money,hint,tr,warning,receipt,
    user:() => session.user,expires:() => session.expires,
    sync:user => {setSession({...session,user});draft = {};}});
  document.querySelectorAll("[data-action=account]").forEach(el => el.onclick = () => {
    if (!signedIn()) return login(false,"",area.home);
    area.home();
  });
  return {start,entry,signedIn,count:() => accountCount};
}
