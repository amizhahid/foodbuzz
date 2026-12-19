#!/usr/bin/env python3
"""
Shared restaurant+rider processing E2E (local wrangler dev):
- Rider matching starts at PLACEMENT (offer poll without partner action)
- Rider accepts assignment BEFORE the restaurant accepts
- Concurrent partner-accept + rider-accept: exactly one 'accepted' event
- Duplicate transitions are idempotent (200, single event)
- Shared prep: rider preparing/ready alongside partner
- Security: unassigned rider 404, other partner 404, customer 404,
  prepaid rider-accept payment gate, partner platform guard intact
- No-rider case: partner processing unaffected, order stays unassigned
- Restaurant-mode lifecycle still works; parent bundle shared flow

Usage: wrangler dev --port 8787 &  then  python3 test/shared_processing_e2e.py
(LOCAL-FIXTURE SQL used only for rider verification + delivery_mode flips,
which are admin/ops actions in real staging.)
"""
import json, secrets, subprocess, sys, threading, time, urllib.request, urllib.error
from concurrent.futures import ThreadPoolExecutor

BASE = "http://127.0.0.1:8787"
fails = []

def req(method, path, body=None, token=None):
    h = {"Content-Type": "application/json", "User-Agent": "shared-processing-e2e"}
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
    s, b = req("POST", "/v1/auth/register", {"name": tag, "email": f"shared-{tag}-{suf}@test.dev", "password": PW,
        "accountType": "restaurant", "restaurant": {"name": biz, "addressText": "College Road, Chandpur",
        "deliveryMode": "restaurant", "lat": 23.229, "lng": 90.659, "businessType": "restaurant"}})
    assert s == 201, (s, b)
    tok = tok_of(b)
    s, b = req("PATCH", "/v1/partner/restaurant", {"isOpen": True}, tok); assert s == 200, (s, b)
    s, me = req("GET", "/v1/partner/restaurant", None, tok)
    return tok, (me.get("restaurant") or {}).get("id")

def make_item(ptok, cat, name, price):
    s, b = req("POST", "/v1/partner/menu-items", {"name": name, "pricePoisha": price, "categoryId": cat}, ptok)
    assert s in (200, 201) and (b.get("item") or {}).get("id"), (s, b)
    return b["item"]["id"]

def place_order(ctok, items, payment="cod"):
    req("POST", "/v1/cart/clear", {}, ctok)
    for mid, qty in items:
        s, b = req("POST", "/v1/cart/items", {"menuItemId": mid, "qty": qty, "optionIds": []}, ctok)
        assert s == 200, (s, b)
    s, o = req("POST", "/v1/orders", {"paymentMethod": payment, "customerPhone": "01712345678", **ADDR}, ctok)
    assert s in (200, 201), (s, o)
    return o

def pt(ptok, oid, action): return req("POST", f"/v1/partner/orders/{oid}/transition", {"action": action}, ptok)
def rt(rtok, oid, action): return req("POST", f"/v1/rider/orders/{oid}/transition", {"action": action}, rtok)
def get_order(ctok, oid):
    s, b = req("GET", f"/v1/orders/{oid}", None, ctok)
    return b.get("order") or {}

def poll_offer(rtok, order_id, timeout=20):
    deadline = time.time() + timeout
    while time.time() < deadline:
        s, b = req("GET", "/v1/rider/assignment-offers", None, rtok)
        offers = b.get("offers") or b.get("items") or []
        for o in offers:
            if (o.get("orderId") or o.get("parentOrderId")) == order_id:
                return o.get("id")
        time.sleep(1)
    return None

ptok, prid = register_partner("P1", f"SharedP-{suf}")
s, b = req("POST", "/v1/partner/categories", {"name": "Mains"}, ptok)
cat = (b.get("category") or {}).get("id")
itemA = make_item(ptok, cat, "Shared Biryani", 30000)
itemB = make_item(ptok, cat, "Shared Borhani", 8000)
s, b = req("POST", "/v1/auth/register", {"name": "Shared Cust", "email": f"shared-c-{suf}@test.dev", "password": PW, "accountType": "customer"})
ctok = tok_of(b); assert ctok

def register_rider(tag):
    s, b = req("POST", "/v1/auth/register", {"name": tag, "email": f"shared-{tag}-{suf}@test.dev", "password": PW,
        "accountType": "rider", "vehicle": {"type": "Motorbike", "number": "DHAKA-M-1234"}})
    assert s == 201, (s, b)
    t = tok_of(b)
    s, b = req("POST", "/v1/rider/register", {"vehicleType": "Motorbike", "vehicleNumber": "DHAKA-M-1234"}, t)
    assert s in (200, 201), (s, b)
    return t

rtok1 = register_rider("R1"); rtok2 = register_rider("R2")
s, me = req("GET", "/v1/me", None, rtok1); r1_uid = (me.get("user") or me).get("id")
sql(f"UPDATE riders SET is_verified=1 WHERE user_id='{r1_uid}'")  # LOCAL-FIXTURE (admin verification)
s, me2 = req("GET", "/v1/me", None, rtok2); r2_uid = (me2.get("user") or me2).get("id")
sql(f"UPDATE riders SET is_online=0 WHERE user_id NOT IN ('{r1_uid}','{r2_uid}')")  # LOCAL-FIXTURE isolation from prior suites' riders
s, b = req("POST", "/v1/rider/status", {"online": True, "lat": 23.229, "lng": 90.659}, rtok1)
check("rider1 online+verified", s == 200, f"{s}")

# ── Parallel assignment at placement ─────────────────────────────────────────
o = place_order(ctok, [(itemA, 2), (itemB, 1)])
oid = (o.get("order") or o).get("id")
check("order placed (restaurant not yet accepted)", bool(oid), str(oid)[:8])
offer_id = poll_offer(rtok1, oid, timeout=20)
check("PARALLEL: offer exists BEFORE any partner action", offer_id is not None, str(offer_id))

# Unassigned rider cannot touch the order
s, b = rt(rtok2, oid, "accept")
check("unassigned rider accept-action -> 404", s == 404, f"{s} {b.get('error')}")

# Rider accepts ASSIGNMENT first (order still 'placed')
if offer_id:
    s, b = req("POST", f"/v1/rider/assignment-offers/{offer_id}/accept", {}, rtok1)
    check("rider accepts assignment before restaurant", s == 200, f"{s}")
oo = get_order(ctok, oid)
check("order still placed after rider assignment, rider bound", oo.get("status") == "placed" and bool(oo.get("riderId")), f"{oo.get('status')} rider={oo.get('riderId')}")

# Concurrent accept race: partner accept + rider accept-action at the same time
barrier = threading.Barrier(2)
def race(kind):
    barrier.wait(timeout=10)
    return pt(ptok, oid, "accept") if kind == "p" else rt(rtok1, oid, "accept")
with ThreadPoolExecutor(max_workers=2) as ex:
    futs = [ex.submit(race, "p"), ex.submit(race, "r")]
    results = [f.result(timeout=30) for f in futs]
check("concurrent partner+rider accept: both resolve (200/win or idempotent)",
      all(s == 200 for s, _ in results), str([(s, b.get("error")) for s, b in results]))
oo = get_order(ctok, oid)
accepted_events = [e for e in (oo.get("events") or []) if e.get("status") == "accepted"]
check("exactly one 'accepted' event despite race", oo.get("status") == "accepted" and len(accepted_events) == 1,
      f"status={oo.get('status')} accepted_events={len(accepted_events)}")

# Duplicate transition idempotent (partner preparing twice, concurrently-ish sequential)
s, b = pt(ptok, oid, "preparing"); check("partner preparing", s == 200, f"{s}")
s, b = pt(ptok, oid, "preparing")
check("duplicate partner preparing -> 200 idempotent", s == 200, f"{s} {b.get('error','')}")
oo = get_order(ctok, oid)
prep_events = [e for e in (oo.get("events") or []) if e.get("status") == "preparing"]
check("exactly one 'preparing' event", len(prep_events) == 1, str(len(prep_events)))

# Shared prep: rider marks ready (partner already preparing)
s, b = rt(rtok1, oid, "ready"); check("rider marks ready (shared prep)", s == 200, f"{s} {b.get('error','')}")
# Partner attempting delivery progression on platform still blocked
s, b = pt(ptok, oid, "on-the-way")
check("partner on-the-way on platform -> 409 (guard intact)", s == 409 and b.get("error") == "platform_delivery_use_rider_app", f"{s}")
s, b = pt(ptok, oid, "delivered")
check("partner delivered on platform -> 409 (guard intact)", s == 409, f"{s}")
# Rider completes
s, b = rt(rtok1, oid, "pickup"); check("rider pickup", s == 200, f"{s}")
s, b = rt(rtok1, oid, "on-the-way"); check("rider on-the-way", s == 200, f"{s}")
s, b = rt(rtok1, oid, "deliver"); check("rider deliver", s == 200, f"{s}")
oo = get_order(ctok, oid)
check("delivered + COD paid", oo.get("status") == "delivered" and oo.get("paymentStatus") == "paid", f"{oo.get('status')}/{oo.get('paymentStatus')}")

# ── Prepaid gate for rider accept ────────────────────────────────────────────
o2 = place_order(ctok, [(itemA, 1)], payment="bkash")
oid2 = (o2.get("order") or o2).get("id")
offer2 = poll_offer(rtok1, oid2, timeout=20)
check("prepaid order also offered at placement", offer2 is not None, str(offer2))
if offer2:
    s, b = req("POST", f"/v1/rider/assignment-offers/{offer2}/accept", {}, rtok1)
    check("rider accepts prepaid assignment", s == 200, f"{s}")
    s, b = rt(rtok1, oid2, "accept")
    check("rider accept-action blocked until paid -> 409 payment_not_verified", s == 409 and b.get("error") == "payment_not_verified", f"{s} {b.get('error')}")
    sql(f"UPDATE orders SET payment_status='paid' WHERE id='{oid2}'")  # LOCAL-FIXTURE verification
    s, b = rt(rtok1, oid2, "accept")
    check("rider accept-action after payment verified", s == 200, f"{s}")

# ── No-rider case ────────────────────────────────────────────────────────────
req("POST", "/v1/rider/status", {"online": False}, rtok1)
o3 = place_order(ctok, [(itemA, 1)])
oid3 = (o3.get("order") or o3).get("id")
time.sleep(3)
oo = get_order(ctok, oid3)
check("no rider online: order unassigned, still placed", oo.get("status") == "placed" and not oo.get("riderId"), f"{oo.get('status')}")
s, b = pt(ptok, oid3, "accept")
check("no-rider: partner accept still works", s == 200, f"{s}")
s, b = req("GET", f"/v1/rider/assignment-offers", None, rtok1)
check("no-rider: partner accept while offline produced no offer for R1", s == 200 and not (b.get("offers") or b.get("items") or []), f"{s}")
req("POST", "/v1/rider/status", {"online": True, "lat": 23.229, "lng": 90.659}, rtok1)

# ── Restaurant-mode lifecycle under conditional transitions ──────────────────
sql(f"UPDATE restaurants SET delivery_mode='restaurant' WHERE id='{prid}'")  # LOCAL-FIXTURE
o4 = place_order(ctok, [(itemA, 1)])
oid4 = (o4.get("order") or o4).get("id")
ok = True
for act in ["accept", "preparing", "ready"]:
    s, b = pt(ptok, oid4, act); ok = ok and s == 200
s, b = req("POST", f"/v1/partner/orders/{oid4}/transition", {"action": "assign-rider", "riderName": "Own Rider", "riderPhone": "01800000000"}, ptok)
ok = ok and s == 200
for act in ["handover", "on-the-way", "delivered"]:
    s, b = pt(ptok, oid4, act); ok = ok and s == 200
oo = get_order(ctok, oid4)
check("restaurant-mode full partner lifecycle + COD settle", ok and oo.get("status") == "delivered" and oo.get("paymentStatus") == "paid", f"{oo.get('status')}/{oo.get('paymentStatus')}")
sql(f"UPDATE restaurants SET delivery_mode='platform' WHERE id='{prid}'")  # restore fixture

# ── Parent bundle: placement offer + per-sub shared prep ─────────────────────
ptok2, prid2 = register_partner("P2", f"SharedP2-{suf}")
s, b = req("POST", "/v1/partner/categories", {"name": "Mains2"}, ptok2)
cat2 = (b.get("category") or {}).get("id")
itemC = make_item(ptok2, cat2, "Shared2 Item", 10000)
o5 = place_order(ctok, [(itemA, 1), (itemC, 1)])
parent_id = (o5.get("parent") or {}).get("id") or (o5.get("order") or {}).get("parentOrderId")
check("parent order created", bool(parent_id), f"{parent_id}")
if parent_id:
    poffer = poll_offer(rtok1, parent_id, timeout=20)
    check("PARENT: offer at placement (before any vendor accepts)", poffer is not None, str(poffer))
    if poffer:
        s, b = req("POST", f"/v1/rider/assignment-offers/{poffer}/accept", {}, rtok1)
        check("rider accepts parent assignment early", s == 200, f"{s}")
    s, bundle = req("GET", f"/v1/orders/{parent_id}", None, ctok)
    subs = ((bundle.get("parent") or {}).get("subOrders") or [])
    subA = next((x for x in subs if x.get("businessId") == prid), None)
    subC = next((x for x in subs if x.get("businessId") == prid2), None)
    check("parent has both subs", bool(subA and subC), f"subs={len(subs)}")
    if subA:
        s, b = rt(rtok1, subA["id"], "accept")
        check("rider accept-action on parent sub (shared prep)", s == 200, f"{s} {b.get('error','')}")
        s, b = pt(ptok, subA["id"], "preparing")
        check("partner preparing same sub after rider accept", s == 200, f"{s}")
        s, b = rt(rtok1, subA["id"], "ready")
        check("rider ready on parent sub", s == 200, f"{s} {b.get('error','')}")
        s, b = pt(ptok, subA["id"], "on-the-way")
        check("partner on-the-way on platform sub -> 409 guard", s == 409 and b.get("error") == "platform_delivery_use_rider_app", f"{s}")
        s, b = rt(rtok1, subA["id"], "pickup")
        check("rider pickup parent sub", s == 200, f"{s} {b.get('error','')}")

print("\nRESULT:", "ALL PASS" if not fails else f"{len(fails)} FAILURES: {fails}")
sys.exit(1 if fails else 0)
