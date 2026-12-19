#!/usr/bin/env python3
"""
Rider-first preparation E2E (local wrangler dev): shared-prep transition
rules — rider may prepare from `placed` once assigned; partner accept
from `preparing` is a no-regression acknowledgment; concurrency,
idempotency, parent/subs, unassigned-rider rejection, pickup gating,
prepaid gate, COD settlement.

Usage: wrangler dev --port 8787 &  then  python3 test/rider_first_prep_e2e.py
"""
import json, secrets, subprocess, sys, threading, time, urllib.request, urllib.error
from concurrent.futures import ThreadPoolExecutor

BASE = "http://127.0.0.1:8787"
fails = []

def req(method, path, body=None, token=None, headers=None):
    h = {"Content-Type": "application/json", "User-Agent": "rider-first-prep-e2e"}
    if token: h["Authorization"] = f"Bearer {token}"
    if headers: h.update(headers)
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
                       cwd=".", capture_output=True, text=True, timeout=180)
    assert r.returncode == 0, (cmd, r.stdout[-400:], r.stderr[-200:])

def check(label, cond, extra=""):
    print(("PASS " if cond else "FAIL ") + label + (f"  {extra}" if extra else ""))
    if not cond: fails.append(label)

def tok_of(b): return b.get("accessToken") or (b.get("session") or {}).get("accessToken") or b.get("token")

suf = secrets.token_hex(3); PW = secrets.token_urlsafe(16)
ADDR = {"addressText": "College Road, Chandpur", "lat": 23.229, "lng": 90.659}
COORDS = {"lat": 23.229, "lng": 90.659}

def register(name, email, **kw):
    s, b = req("POST", "/v1/auth/register", {"name": name, "email": email, "password": PW, **kw})
    assert s == 201 and tok_of(b), (s, b)
    return tok_of(b)

def partner(name, btype):
    t = register(name, f"rfp-{btype}-{suf}@test.dev", accountType="restaurant",
                 restaurant={"name": name, "addressText": "College Road, Chandpur", "deliveryMode": "restaurant",
                             "lat": 23.229, "lng": 90.659, "businessType": btype})
    req("PATCH", "/v1/partner/restaurant", {"isOpen": True}, t)
    s, b = req("POST", "/v1/partner/categories", {"name": "Mains"}, t); cat = (b.get("category") or {}).get("id")
    s, b = req("POST", "/v1/partner/menu-items", {"name": f"Item-{btype}", "pricePoisha": 30000, "categoryId": cat}, t)
    return t, (b.get("item") or {}).get("id")

ptok1, item1 = partner(f"RfpRest-{suf}", "restaurant")
ptok2, item2 = partner(f"RfpGroc-{suf}", "grocery")
ctok = register("Rfp Cust", f"rfp-c-{suf}@test.dev", accountType="customer")

def make_rider(tag):
    t = register(f"Rfp Rider{tag}", f"rfp-r{tag}-{suf}@test.dev", accountType="rider",
                 vehicle={"type": "Motorbike", "number": "DHAKA-M-1234"})
    req("POST", "/v1/rider/register", {"vehicleType": "Motorbike", "vehicleNumber": "DHAKA-M-1234"}, t)
    s, me = req("GET", "/v1/me", None, t); uid = (me.get("user") or {}).get("id")
    sql(f"UPDATE riders SET is_verified=1 WHERE user_id='{uid}'")  # LOCAL-FIXTURE
    return t, uid

rtok, r_uid = make_rider("1")
rtok2, r2_uid = make_rider("2")
sql(f"UPDATE riders SET is_online=0 WHERE user_id NOT IN ('{r_uid}','{r2_uid}')")  # LOCAL-FIXTURE isolation
req("POST", "/v1/rider/status", {"online": True, **COORDS}, rtok)

def get_order(oid, token=ctok):
    s, b = req("GET", f"/v1/orders/{oid}", None, token); return s, (b.get("order") or {})

def prep_events(order):
    return [e for e in (order.get("events") or []) if e.get("status") == "preparing"]

def place(items, key, payment="cod"):
    req("POST", "/v1/cart/clear", {}, ctok)
    for mid, q in items:
        s, b = req("POST", "/v1/cart/items", {"menuItemId": mid, "qty": q, "optionIds": []}, ctok)
        assert s == 200, (s, b)
    s, o = req("POST", "/v1/orders", {"paymentMethod": payment, "customerPhone": "01712345678", **ADDR}, ctok, {"Idempotency-Key": key})
    assert s in (200, 201) and (o.get("order") or o.get("parent")), (s, o)
    return o

def poll_offer(target, timeout_s=30, token=None):
    token = token or rtok
    deadline = time.time() + timeout_s
    while time.time() < deadline:
        s, b = req("GET", "/v1/rider/assignment-offers", None, token)
        for o in (b.get("offers") or b.get("items") or []):
            if (o.get("orderId") or o.get("parentOrderId")) == target:
                return o.get("id")
        time.sleep(2)
    return None

def accept_offer(off, token):
    return req("POST", f"/v1/rider/assignment-offers/{off}/accept", {}, token)

def pt(tok_, oid, action): return req("POST", f"/v1/partner/orders/{oid}/transition", {"action": action}, tok_)
def rt(oid, action, token=None): return req("POST", f"/v1/rider/orders/{oid}/transition", {"action": action}, token or rtok)

# ── S1: restaurant-first sanity ──
o = place([(item1, 1)], f"rfp-s1-{suf}")
oid = (o.get("order") or {}).get("id")
s, b = pt(ptok1, oid, "accept"); check("S1 partner accept first", s == 200, f"{s}")
s, b = pt(ptok1, oid, "preparing"); check("S1 partner preparing", s == 200, f"{s}")
off = poll_offer(oid)
s, b = accept_offer(off, rtok) if off else (None, {})
check("S1 rider accepts assignment", off is not None and s == 200, f"{s}")
s, b = rt(oid, "preparing"); check("S1 rider preparing duplicate = 200 idempotent", s == 200, f"{s}")
s, b = pt(ptok1, oid, "ready"); check("S1 partner ready", s == 200, f"{s}")
s, b = rt(oid, "pickup"); check("S1 rider pickup at ready", s == 200, f"{s}")
rt(oid, "on-the-way")
req("POST", "/v1/rider/location", {**COORDS, "orderId": oid}, rtok)
s, b = rt(oid, "deliver")
s2, oo = get_order(oid)
check("S1 delivered + COD paid", s == 200 and oo.get("status") == "delivered" and oo.get("paymentStatus") == "paid", f"pay={oo.get('paymentStatus')}")

# ── S2/S3/S4: rider-first preparation while restaurant at placed ──
o = place([(item1, 1)], f"rfp-s2-{suf}")
oid = (o.get("order") or {}).get("id")
off = poll_offer(oid)
s, b = accept_offer(off, rtok) if off else (None, {})
check("S2 rider accepts assignment at placed (partner silent)", off is not None and s == 200, f"{s}")
s, b = rt(oid, "pickup")
check("S10 pickup before readiness at placed -> 409", s == 409, f"{s} {b.get('error')}")
s, b = rt(oid, "preparing")
s2, oo = get_order(oid)
check("S3 rider preparing at placed -> 200, status preparing", s == 200 and oo.get("status") == "preparing", f"http={s} err={b.get('error')} status={oo.get('status')}")
s, b = rt(oid, "pickup")
check("S10 pickup at preparing (not ready) -> 409", s == 409, f"{s}")
s, b = rt(oid, "preparing"); s2, b2 = rt(oid, "preparing")
s3, oo = get_order(oid)
check("S6 repeated rider preparing x2 more: 200s, still exactly 1 preparing event", s == 200 and s2 == 200 and len(prep_events(oo)) == 1, f"events={len(prep_events(oo))}")
s_pre, oo_pre = get_order(oid)
events_before = len(oo_pre.get("events") or [])
s, b = pt(ptok1, oid, "accept")
s2, oo = get_order(oid)
events_after = len(oo.get("events") or [])
check("S4 partner accept after rider prep: 200 no-op, status stays preparing, no new event", s == 200 and oo.get("status") == "preparing" and events_after == events_before, f"http={s} status={oo.get('status')} events {events_before}->{events_after}")
s, b = pt(ptok1, oid, "preparing")
check("S4 partner preparing duplicate = 200", s == 200, f"{s}")
s, b = pt(ptok1, oid, "ready")
s, b = rt(oid, "pickup")
check("S4 pickup after partner ready", s == 200, f"{s}")
rt(oid, "on-the-way"); req("POST", "/v1/rider/location", {**COORDS, "orderId": oid}, rtok)
s, b = rt(oid, "deliver")
s2, oo = get_order(oid)
check("S2/S4 rider-first order delivered + COD paid", s == 200 and oo.get("status") == "delivered" and oo.get("paymentStatus") == "paid", f"pay={oo.get('paymentStatus')}")

# ── S5: concurrent preparation from accepted ──
o = place([(item1, 1)], f"rfp-s5-{suf}")
oid = (o.get("order") or {}).get("id")
pt(ptok1, oid, "accept")
off = poll_offer(oid)
if off: accept_offer(off, rtok)
barrier = threading.Barrier(2)
def conc(fn):
    barrier.wait(timeout=15)
    return fn()
with ThreadPoolExecutor(max_workers=2) as ex:
    f1 = ex.submit(conc, lambda: pt(ptok1, oid, "preparing"))
    f2 = ex.submit(conc, lambda: rt(oid, "preparing"))
    r1 = f1.result(); r2 = f2.result()
s, oo = get_order(oid)
check("S5 concurrent partner+rider preparing: both 200, exactly 1 preparing event", r1[0] == 200 and r2[0] == 200 and len(prep_events(oo)) == 1 and oo.get("status") == "preparing", f"partner={r1[0]} rider={r2[0]} events={len(prep_events(oo))}")
pt(ptok1, oid, "ready"); rt(oid, "pickup"); rt(oid, "on-the-way"); rt(oid, "deliver")

# ── S9/S8: unauthorized + unassigned ──
o = place([(item1, 1)], f"rfp-s9-{suf}")
oid9 = (o.get("order") or {}).get("id")
off9 = poll_offer(oid9)
if off9: accept_offer(off9, rtok)
s, b = rt(oid9, "preparing", token=rtok2)
check("S8 unassigned (other) rider preparing -> 404", s == 404, f"{s} {b.get('error')}")
s, b = rt(oid9, "preparing", token=ctok)
check("S9 customer token on rider transition -> 404", s == 404, f"{s} {b.get('error')}")
s, b = req("POST", f"/v1/partner/orders/{oid9}/transition", {"action": "preparing"}, rtok)
check("S9 rider token on partner transition -> 401/404", s in (401, 404), f"{s} {b.get('error')}")
s, b = rt(oid9, "preparing")
check("S8 assigned rider preparing from placed (control) -> 200", s == 200, f"{s}")
pt(ptok1, oid9, "accept"); pt(ptok1, oid9, "ready"); rt(oid9, "pickup"); rt(oid9, "on-the-way"); rt(oid9, "deliver")

# ── S11: prepaid (bkash unpaid) rider-prep gate ──
o = place([(item1, 1)], f"rfp-s11-{suf}", payment="bkash")
oid11 = (o.get("order") or {}).get("id")
s2, oo = get_order(oid11)
off11 = poll_offer(oid11, timeout_s=10)
prep_code = None
if off11:
    accept_offer(off11, rtok)
    s, b = rt(oid11, "preparing"); prep_code = s
s3, oo = get_order(oid11)
check("S11 bkash-unpaid: rider preparing NOT allowed (409 gate or no assignment), status stays placed", oo.get("status") == "placed" and prep_code != 200, f"offer={off11} prep_http={prep_code} status={oo.get('status')}")

# ── S7: parent — rider prep on sub at placed, partner accept no-op, full delivery ──
o = place([(item1, 1), (item2, 1)], f"rfp-par-{suf}")
pid = (o.get("parent") or {}).get("id"); subs = o.get("subOrders") or []
check("S7 parent placed w/ 2 subs", bool(pid) and len(subs) == 2, f"pid={pid}")
s, bundle = req("GET", f"/v1/orders/{pid}", None, ctok)
bsubs = bundle.get("subOrders") or subs
def owner_tok(sub):
    return ptok1 if sub.get("restaurantId") == (bsubs[0].get("restaurantId") if sub is bsubs[0] else None) else None
# identify owners via partner order lists
def sub_owner(sub_id):
    for tok_, tag in ((ptok1, "P1"), (ptok2, "P2")):
        s, lst = req("GET", "/v1/partner/orders", None, tok_)
        if sub_id in [x.get("id") for x in (lst.get("orders") or lst.get("items") or [])]:
            return tok_, tag
    return None, "?"
owners = {sub.get("id"): sub_owner(sub.get("id")) for sub in bsubs}
offp = poll_offer(pid)
s, b = (accept_offer(offp, rtok) if offp else (None, {}))
check("S7 rider accepts parent assignment at placed", offp is not None and s == 200, f"{s}")
sub0 = bsubs[0]; sid0 = sub0.get("id"); stok0, tag0 = owners[sid0]
s, b = rt(sid0, "preparing")
s2, so0 = get_order(sid0)
check("S7 rider preparing on SUB at placed -> 200 sub preparing", s == 200 and so0.get("status") == "preparing", f"http={s} err={b.get('error')} sub_status={so0.get('status')}")
s, b = pt(stok0, sid0, "accept")
s2, so0 = get_order(sid0)
check("S7 partner accept sub after rider prep: 200 no-op, sub stays preparing", s == 200 and so0.get("status") == "preparing", f"http={s} sub={so0.get('status')}")
allseq = True
for sub in bsubs:
    sid = sub.get("id"); stok, tag = owners[sid]
    for a in ("accept", "preparing", "ready"):
        s2, b2 = pt(stok, sid, a)
        if s2 != 200: allseq = False; print(f"  sub {sid[:8]} {a}={s2} {b2.get('error')}", flush=True)
check("S7 both subs complete partner sequence", allseq, "")
s, bundle = req("GET", f"/v1/orders/{pid}", None, ctok)
check("S7 parent ready after subs", (bundle.get("parent") or {}).get("status") == "ready", f"{(bundle.get('parent') or {}).get('status')}")
seq = []
for sub in bsubs:
    s2, b2 = rt(sub.get("id"), "pickup"); seq.append(s2)
s, b = rt(pid, "on-the-way")
req("POST", "/v1/rider/location", {**COORDS, "orderId": pid}, rtok)
s2, trk = req("GET", f"/v1/orders/{pid}/track", None, ctok)
check("S7 per-sub pickups + parent on-the-way + GPS", all(x == 200 for x in seq) and s == 200 and trk.get("available") is True, f"pickups={seq} otw={s}")
s, b = rt(pid, "deliver")
s2, bundle2 = req("GET", f"/v1/orders/{pid}", None, ctok)
par2 = bundle2.get("parent") or {}; subs2 = bundle2.get("subOrders") or []
check("S7 parent delivered; subs delivered + COD paid", s == 200 and par2.get("status") == "delivered" and all(x.get("status") == "delivered" and x.get("paymentStatus") == "paid" for x in subs2), f"parent={par2.get('status')} subs={[(x.get('status'), x.get('paymentStatus')) for x in subs2]}")

print("\nRESULT:", "ALL PASS" if not fails else f"{len(fails)} FAILURES: {fails}")
sys.exit(1 if fails else 0)
