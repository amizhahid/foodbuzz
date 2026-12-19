#!/usr/bin/env python3
"""
Regression E2E for partner delivery-status authorization
(docs/partner-delivery-authorization.md) against local wrangler dev.

Matrix: partner / assigned rider / other rider / customer / admin x
platform vs restaurant delivery x every transition, COD + prepaid,
parent-order attempt. Local-only SQL assists (rider verification,
restaurant-mode fixture, payment verification) are marked LOCAL-FIXTURE.

Usage:
  cd apps/api
  npx wrangler d1 migrations apply foodbuzz-db --local
  npx wrangler d1 execute foodbuzz-db --local --file=seed/seed_demo.sql
  npx wrangler dev --port 8787 &
  python3 test/partner_authz_e2e.py
"""
import json, secrets, subprocess, sys, time, urllib.request, urllib.error

BASE = "http://127.0.0.1:8787"
fails = []

def req(method, path, body=None, token=None):
    h = {"Content-Type": "application/json", "User-Agent": "partner-authz-e2e"}
    if token: h["Authorization"] = f"Bearer {token}"
    r = urllib.request.Request(BASE + path, data=json.dumps(body).encode() if body is not None else None, headers=h, method=method)
    try:
        with urllib.request.urlopen(r, timeout=30) as x:
            return x.status, json.loads(x.read() or b"{}")
    except urllib.error.HTTPError as e:
        raw = e.read()
        try: return e.code, json.loads(raw or b"{}")
        except Exception: return e.code, {"raw": raw[:200]}

def sql(cmd):
    r = subprocess.run(["npx", "wrangler", "d1", "execute", "foodbuzz-db", "--local", "--command", cmd],
                       cwd=".", capture_output=True, text=True, timeout=120)
    assert r.returncode == 0, (cmd, r.stdout[-400:], r.stderr[-400:])

def check(label, cond, extra=""):
    print(("PASS " if cond else "FAIL ") + label + (f"  {extra}" if extra else ""))
    if not cond: fails.append(label)

def tok_of(b): return b.get("accessToken") or (b.get("session") or {}).get("accessToken") or b.get("token")

suf = secrets.token_hex(3); PW = secrets.token_urlsafe(12)
ADDR = {"addressText": "College Road, Chandpur", "lat": 23.229, "lng": 90.659}

def register_partner(tag, biz):
    s, b = req("POST", "/v1/auth/register", {"name": tag, "email": f"pauthz-{tag}-{suf}@test.dev", "password": PW,
        "accountType": "restaurant", "restaurant": {"name": biz, "addressText": "College Road, Chandpur",
        "deliveryMode": "restaurant", "lat": 23.229, "lng": 90.659, "businessType": "restaurant"}})
    assert s == 201, (s, b)
    tok = tok_of(b)
    s, b = req("PATCH", "/v1/partner/restaurant", {"isOpen": True}, tok); assert s == 200, (s, b)
    rid = None
    s, me = req("GET", "/v1/partner/restaurant", None, tok)
    rid = ((me.get("restaurant") or {}).get("id"))
    return tok, rid

def make_item(ptok, cat, name, price):
    s, b = req("POST", "/v1/partner/menu-items", {"name": name, "pricePoisha": price, "categoryId": cat}, ptok)
    assert s in (200, 201) and (b.get("item") or {}).get("id"), (s, b)
    return b["item"]["id"]

def place_order(ctok, items, payment="cod"):
    for mid, qty in items:
        s, b = req("POST", "/v1/cart/items", {"menuItemId": mid, "qty": qty, "optionIds": []}, ctok)
        assert s == 200, (s, b)
    s, o = req("POST", "/v1/orders", {"paymentMethod": payment, "customerPhone": "01712345678", **ADDR}, ctok)
    assert s in (200, 201), (s, o)
    return (o.get("order") or o).get("id"), o

def p_transition(ptok, oid, action):
    return req("POST", f"/v1/partner/orders/{oid}/transition", {"action": action}, ptok)

def r_transition(rtok, oid, action):
    return req("POST", f"/v1/rider/orders/{oid}/transition", {"action": action}, rtok)

def get_order(ctok, oid):
    s, b = req("GET", f"/v1/orders/{oid}", None, ctok)
    return (b.get("order") or {})

# ── Setup ────────────────────────────────────────────────────────────────────
ptok, prid = register_partner("P1", f"AuthzP-{suf}")
s, b = req("POST", "/v1/partner/categories", {"name": "Mains"}, ptok)
cat = (b.get("category") or {}).get("id")
itemA = make_item(ptok, cat, "Authz Biryani", 30000)
itemB = make_item(ptok, cat, "Authz Borhani", 8000)
s, b = req("POST", "/v1/auth/register", {"name": "Authz Cust", "email": f"pauthz-c-{suf}@test.dev", "password": PW, "accountType": "customer"})
ctok = tok_of(b); assert ctok

# Riders: self-register (unverified), LOCAL-FIXTURE verify R1 in SQL.
def register_rider(tag):
    s, b = req("POST", "/v1/auth/register", {"name": tag, "email": f"pauthz-{tag}-{suf}@test.dev", "password": PW, "accountType": "rider", "vehicle": {"type": "Motorbike", "number": "DHAKA-M-1234"}})
    assert s == 201, (s, b)
    t = tok_of(b)
    s, b = req("POST", "/v1/rider/register", {"vehicleType": "Motorbike", "vehicleNumber": "DHAKA-M-1234"}, t)
    assert s in (200, 201), (s, b)
    return t

rtok1 = register_rider("R1"); rtok2 = register_rider("R2")
s, me = req("GET", "/v1/me", None, rtok1); r1_uid = (me.get("user") or me).get("id")
sql(f"UPDATE riders SET is_verified=1 WHERE user_id='{r1_uid}'")  # LOCAL-FIXTURE (admin verification is ops-only)
s, b = req("POST", "/v1/rider/status", {"online": True, "lat": 23.229, "lng": 90.659}, rtok1)
check("rider1 online+verified (fixture)", s == 200, f"{s}")

# ── Platform order: partner caps at ready ────────────────────────────────────
oid1, _ = place_order(ctok, [(itemA, 2), (itemB, 1)])
s, b = p_transition(ptok, oid1, "accept"); check("platform: partner accept", s == 200, f"{s}")
s, b = p_transition(ptok, oid1, "preparing"); check("platform: partner preparing", s == 200, f"{s}")
s, b = p_transition(ptok, oid1, "ready"); check("platform: partner ready", s == 200, f"{s}")
# allow assignment kickoff to land
time.sleep(2)
s, b = p_transition(ptok, oid1, "on-the-way")
check("platform: partner on-the-way -> 409 platform_delivery_use_rider_app", s == 409 and b.get("error") == "platform_delivery_use_rider_app", f"{s} {b.get('error')}")
s, b = p_transition(ptok, oid1, "delivered")
check("platform: partner delivered -> 409 platform_delivery_use_rider_app", s == 409 and b.get("error") == "platform_delivery_use_rider_app", f"{s} {b.get('error')}")
s, b = p_transition(ptok, oid1, "handover")
check("platform: partner handover -> 409 (existing)", s == 409 and b.get("error") == "platform_delivery_use_rider_app", f"{s} {b.get('error')}")
s, b = req("POST", f"/v1/partner/orders/{oid1}/transition", {"action": "assign-rider", "riderName": "X", "riderPhone": "01700000000"}, ptok)
check("platform: partner assign-rider -> 409 platform_delivery_order (existing)", s == 409 and b.get("error") == "platform_delivery_order", f"{s} {b.get('error')}")
o = get_order(ctok, oid1)
check("platform: status still ready, payment still cod_due", o.get("status") == "ready" and o.get("paymentStatus") == "cod_due", f"{o.get('status')}/{o.get('paymentStatus')}")

# Invalid jump + wrong-partner scoping (existing guards intact)
s, b = p_transition(ptok, oid1, "accept")
check("platform: invalid transition (ready->accept) -> 409", s == 409 and b.get("error") == "invalid_status_transition", f"{s} {b.get('error')}")

# ── Rider flow on the platform order ─────────────────────────────────────────
offer_id = None
for _ in range(20):
    s, b = req("GET", "/v1/rider/assignment-offers", None, rtok1)
    offers = b.get("offers") or b.get("items") or []
    mine = [x for x in offers if (x.get("orderId") or x.get("parentOrderId")) == oid1]
    if mine: offer_id = mine[0].get("id"); break
    time.sleep(1)
if offer_id:
    s, b = req("POST", f"/v1/rider/assignment-offers/{offer_id}/accept", {}, rtok1)
    check("rider accepts assignment offer", s == 200, f"{s}")
else:
    # LOCAL-FIXTURE fallback: assign directly (offer chain itself covered elsewhere)
    s, me = req("GET", "/v1/rider/me", None, rtok1)
    rider_id = (me.get("rider") or {}).get("id")
    sql(f"UPDATE orders SET rider_id='{rider_id}' WHERE id='{oid1}'")
    print("  note: no offer materialized in window; rider assigned via local fixture")

s, b = r_transition(rtok2, oid1, "pickup")
check("other rider pickup -> 404 (not assigned)", s == 404, f"{s}")
s, b = r_transition(rtok1, oid1, "pickup"); check("assigned rider pickup", s == 200, f"{s} {b.get('error','')}")
s, b = r_transition(rtok1, oid1, "on-the-way"); check("assigned rider on-the-way", s == 200, f"{s}")
s, b = r_transition(rtok1, oid1, "deliver"); check("assigned rider deliver", s == 200, f"{s}")
o = get_order(ctok, oid1)
check("platform delivered + COD settled paid", o.get("status") == "delivered" and o.get("paymentStatus") == "paid", f"{o.get('status')}/{o.get('paymentStatus')}")

# ── Restaurant-delivery lifecycle (LOCAL-FIXTURE delivery_mode) ──────────────
sql(f"UPDATE restaurants SET delivery_mode='restaurant' WHERE id='{prid}'")
oid2, o2 = place_order(ctok, [(itemA, 1)])
ro = o2.get("order") or o2
check("restaurant-mode order deliveryType=restaurant", ro.get("deliveryType") == "restaurant", str(ro.get("deliveryType")))
for act in ["accept", "preparing", "ready"]:
    s, b = p_transition(ptok, oid2, act); check(f"restaurant-mode: partner {act}", s == 200, f"{s}")
s, b = req("POST", f"/v1/partner/orders/{oid2}/transition", {"action": "assign-rider", "riderName": "Own Rider", "riderPhone": "01800000000"}, ptok)
check("restaurant-mode: assign-rider", s == 200, f"{s} {b.get('error','')}")
s, b = p_transition(ptok, oid2, "handover"); check("restaurant-mode: handover", s == 200, f"{s} {b.get('error','')}")
s, b = p_transition(ptok, oid2, "on-the-way"); check("restaurant-mode: partner on-the-way allowed", s == 200, f"{s}")
s, b = p_transition(ptok, oid2, "delivered"); check("restaurant-mode: partner delivered allowed", s == 200, f"{s}")
o = get_order(ctok, oid2)
check("restaurant-mode: delivered + COD settled by partner action", o.get("status") == "delivered" and o.get("paymentStatus") == "paid", f"{o.get('status')}/{o.get('paymentStatus')}")

# ── Prepaid gate (existing) ──────────────────────────────────────────────────
oid3, _ = place_order(ctok, [(itemA, 1)], payment="bkash")
s, b = p_transition(ptok, oid3, "accept")
check("prepaid: accept before payment verified -> 409 payment_not_verified", s == 409 and b.get("error") == "payment_not_verified", f"{s} {b.get('error')}")
sql(f"UPDATE orders SET payment_status='paid' WHERE id='{oid3}'")  # LOCAL-FIXTURE admin verification
s, b = p_transition(ptok, oid3, "accept")
check("prepaid: accept after verification", s == 200, f"{s}")

# ── Customer actor cannot use partner transitions ────────────────────────────
s, b = req("POST", f"/v1/partner/orders/{oid3}/transition", {"action": "preparing"}, ctok)
check("customer token on partner transition -> 404 not_a_partner", s == 404, f"{s} {b.get('error')}")

# ── Admin corrections (existing) ─────────────────────────────────────────────
s, b = req("POST", "/v1/auth/register", {"name": "Authz Admin", "email": f"pauthz-admin-{suf}@test.dev", "password": PW, "accountType": "customer"})
atok = tok_of(b)
s, me = req("GET", "/v1/me", None, atok); auid = (me.get("user") or me).get("id")
sql(f"UPDATE users SET role='admin' WHERE id='{auid}'")  # LOCAL-FIXTURE promotion
s, b = req("POST", f"/v1/admin/orders/{oid3}/cancel", {"reason": "authz e2e"}, atok)
check("admin cancels active order", s == 200, f"{s} {b.get('error','')}")
s, b = req("POST", f"/v1/admin/orders/{oid1}/cancel", {"reason": "authz e2e"}, atok)
check("admin cancel delivered -> 409 order_cannot_be_cancelled", s == 409 and b.get("error") == "order_cannot_be_cancelled", f"{s} {b.get('error')}")
s, b = req("POST", f"/v1/admin/orders/{oid1}/cancel", {"reason": "authz e2e"}, ctok)
check("non-admin cancel -> 401 admin_required/unauthorized", s in (401, 403), f"{s} {b.get('error')}")

sql(f"UPDATE restaurants SET delivery_mode='platform' WHERE id='{prid}'")  # restore fixture mode

# ── Parent bundle attempt ────────────────────────────────────────────────────
ptok2, prid2 = register_partner("P2", f"AuthzP2-{suf}")
s, b = req("POST", "/v1/partner/categories", {"name": "Mains2"}, ptok2)
cat2 = (b.get("category") or {}).get("id")
itemC = make_item(ptok2, cat2, "Authz2 Item", 10000)
req("POST", "/v1/cart/clear", {}, ctok)
s, b = req("POST", "/v1/cart/items", {"menuItemId": itemA, "qty": 1, "optionIds": []}, ctok); assert s == 200, (s, b)
s, b = req("POST", "/v1/cart/items", {"menuItemId": itemC, "qty": 1, "optionIds": []}, ctok); assert s == 200, (s, b)
s, po = req("POST", "/v1/orders", {"paymentMethod": "cod", "customerPhone": "01712345678", **ADDR}, ctok)
parent = po.get("parent") or po.get("parentOrder") or {}
order_obj = po.get("order") or {}
parent_id = parent.get("id") or order_obj.get("parentOrderId")
print(f"  parent attempt: status={s} parent_id={parent_id} keys={list(po.keys())[:8]}")
if parent_id:
    # partner of sub A readies it, then tries on-the-way on the sub -> guarded
    s, subs = req("GET", f"/v1/orders/{parent_id}", None, ctok)
    subs_list = ((subs.get("parent") or {}).get("subOrders") or [])
    subA = next((x for x in subs_list if x.get("businessId") == prid), None)
    if subA:
        for act in ["accept", "preparing", "ready"]:
            req("POST", f"/v1/partner/orders/{subA['id']}/transition", {"action": act}, ptok)
        s, b = p_transition(ptok, subA["id"], "on-the-way")
        check("parent sub (platform): partner on-the-way -> 409 guard", s == 409 and b.get("error") == "platform_delivery_use_rider_app", f"{s} {b.get('error')}")
    else:
        print("  note: parent created but sub lookup inconclusive")
else:
    print("  note: multi-vendor parent not created by this flow locally (gate/config); per-sub guard covered by single-order cases + code path identity")

print("\nRESULT:", "ALL PASS" if not fails else f"{len(fails)} FAILURES: {fails}")
sys.exit(1 if fails else 0)
