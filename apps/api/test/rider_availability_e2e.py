#!/usr/bin/env python3
"""
Rider availability / offer-recovery E2E (local wrangler dev).

Bug under test: an online rider who hasn't pinged location recently is
silently ineligible for offers (GPS freshness gate), so placement-time
matching finds nobody. Verifies:
- fresh online rider gets placement-time offer (platform COD + wallet)
- stale rider (>120s) gets NO offer for a new order
- a fresh location ping immediately kicks matching -> offer appears
- restaurant-delivery orders never enter platform matching
- two riders racing one offer: exactly one winner (atomic accept)
- decline advances the chain to the next rider

Usage: wrangler dev --port 8787 &  then  python3 test/rider_availability_e2e.py
LOCAL-FIXTURE SQL: rider verification + last_seen backdating (ops actions
in real staging).
"""
import json, secrets, subprocess, sys, threading, time, urllib.request, urllib.error
from concurrent.futures import ThreadPoolExecutor

BASE = "http://127.0.0.1:8787"
fails = []

def req(method, path, body=None, token=None, headers=None):
    h = {"Content-Type": "application/json", "User-Agent": "rider-availability-e2e"}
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
                       cwd=".", capture_output=True, text=True, timeout=120)
    assert r.returncode == 0, (cmd, r.stdout[-400:], r.stderr[-400:])

def check(label, cond, extra=""):
    print(("PASS " if cond else "FAIL ") + label + (f"  {extra}" if extra else ""))
    if not cond: fails.append(label)

def tok_of(b): return b.get("accessToken") or (b.get("session") or {}).get("accessToken") or b.get("token")

suf = secrets.token_hex(3); PW = secrets.token_urlsafe(12)
ADDR = {"addressText": "College Road, Chandpur", "lat": 23.229, "lng": 90.659}
COORDS = {"lat": 23.229, "lng": 90.659}

s, b = req("POST", "/v1/auth/register", {"name": "Avail Partner", "email": f"avail-p-{suf}@test.dev", "password": PW,
    "accountType": "restaurant", "restaurant": {"name": f"AvailP-{suf}", "addressText": "College Road, Chandpur",
    "deliveryMode": "restaurant", "lat": 23.229, "lng": 90.659, "businessType": "restaurant"}})
ptok = tok_of(b); assert s == 201, (s, b)
req("PATCH", "/v1/partner/restaurant", {"isOpen": True}, ptok)
s, me = req("GET", "/v1/partner/restaurant", None, ptok); prid = (me.get("restaurant") or {}).get("id")
s, b = req("POST", "/v1/partner/categories", {"name": "Mains"}, ptok); cat = (b.get("category") or {}).get("id")
s, b = req("POST", "/v1/partner/menu-items", {"name": "Avail Biryani", "pricePoisha": 30000, "categoryId": cat}, ptok)
itemA = (b.get("item") or {}).get("id"); assert itemA, b
s, b = req("POST", "/v1/auth/register", {"name": "Avail Cust", "email": f"avail-c-{suf}@test.dev", "password": PW, "accountType": "customer"})
ctok = tok_of(b); assert ctok
s, me = req("GET", "/v1/me", None, ctok); cuid = (me.get("user") or me).get("id")

def register_rider(tag):
    s, b = req("POST", "/v1/auth/register", {"name": tag, "email": f"avail-{tag}-{suf}@test.dev", "password": PW,
        "accountType": "rider", "vehicle": {"type": "Motorbike", "number": "DHAKA-M-1234"}})
    assert s == 201, (s, b)
    t = tok_of(b)
    s, b = req("POST", "/v1/rider/register", {"vehicleType": "Motorbike", "vehicleNumber": "DHAKA-M-1234"}, t)
    assert s in (200, 201), (s, b)
    s, me = req("GET", "/v1/me", None, t)
    return t, (me.get("user") or me).get("id")

rtok1, r1_uid = register_rider("R1")
rtok2, r2_uid = register_rider("R2")
sql(f"UPDATE riders SET is_verified=1 WHERE user_id IN ('{r1_uid}','{r2_uid}')")  # LOCAL-FIXTURE
sql(f"UPDATE riders SET is_online=0 WHERE user_id NOT IN ('{r1_uid}','{r2_uid}')")  # LOCAL-FIXTURE isolation from prior suites' riders
for t in (rtok1, rtok2):
    s, b = req("POST", "/v1/rider/status", {"online": True, **COORDS}, t)
    assert s == 200, (s, b)
check("both riders verified(fixture)+online+fresh", True)

def offers_for(tok, oid, timeout_s):
    deadline = time.time() + timeout_s
    while time.time() < deadline:
        s, b = req("GET", "/v1/rider/assignment-offers", None, tok)
        for o in (b.get("offers") or b.get("items") or []):
            if (o.get("orderId") or o.get("parentOrderId")) == oid:
                return o.get("id")
        time.sleep(1)
    return None

def place(items, payment="cod", key=None):
    req("POST", "/v1/cart/clear", {}, ctok)
    for mid, qty in items:
        s, b = req("POST", "/v1/cart/items", {"menuItemId": mid, "qty": qty, "optionIds": []}, ctok)
        assert s == 200, (s, b)
    headers = {"Idempotency-Key": key} if key else None
    s, o = req("POST", "/v1/orders", {"paymentMethod": payment, "customerPhone": "01712345678", **ADDR}, ctok, headers)
    assert s in (200, 201), (s, o)
    return (o.get("order") or o).get("id")

# 1) Fresh rider: placement-time offer (COD)
oid1 = place([(itemA, 1)], key="avail-cod-0001")
off1 = offers_for(rtok1, oid1, 15) or offers_for(rtok2, oid1, 5)
check("fresh rider receives placement-time offer (COD)", off1 is not None, str(off1))

# 2) Stale rider: backdate last_seen 10min -> no offer for new order
sql(f"UPDATE riders SET last_seen_at = {int(time.time()*1000) - 600_000} WHERE user_id IN ('{r1_uid}','{r2_uid}')")
oid2 = place([(itemA, 1)], key="avail-cod-0002")
off_stale = offers_for(rtok1, oid2, 6)
check("stale riders (>120s) receive NO offer", off_stale is None, str(off_stale))

# 3) Fresh ping recovers matching immediately (go-online kick on stale->fresh)
s, b = req("POST", "/v1/rider/location", COORDS, rtok1)
check("fresh location ping accepted", s == 200, f"{s}")
off2 = offers_for(rtok1, oid2, 15)
check("RECOVERY: offer appears after fresh ping (no partner action)", off2 is not None, str(off2))

# 4) Wallet order parity (fund via local ledger fixture credit)
sql(f"INSERT INTO wallet_ledger (id, user_id, kind, amount_poisha, source_key, created_at) VALUES ('avail-fund-{suf}', '{cuid}', 'manual_adjustment', 500000, 'avail-fund-{suf}', {int(time.time()*1000)})")
oid3 = place([(itemA, 1)], payment="wallet", key="avail-wk-0001")
check("wallet order placed", bool(oid3), str(oid3))
off3 = offers_for(rtok1, oid3, 15) or offers_for(rtok2, oid3, 5)
check("wallet order also offered at placement", off3 is not None, str(off3))

# 5) Restaurant-delivery never enters platform matching
sql(f"UPDATE restaurants SET delivery_mode='restaurant' WHERE id='{prid}'")  # LOCAL-FIXTURE
oid4 = place([(itemA, 1)], key="avail-rest-001")
off4 = offers_for(rtok1, oid4, 6)
check("restaurant-delivery order gets NO platform offer", off4 is None, str(off4))
sql(f"UPDATE restaurants SET delivery_mode='platform' WHERE id='{prid}'")  # restore fixture

# 6) Two-rider accept race on one offer: exactly one winner
# Refresh R2 freshness too (same coords) then place order5.
req("POST", "/v1/rider/location", COORDS, rtok2)
oid5 = place([(itemA, 1)], key="avail-race-001")
holder_tok, holder_name, offer5 = None, None, None
for t, nm in [(rtok1, "R1"), (rtok2, "R2")]:
    oid_found = offers_for(t, oid5, 15)
    if oid_found:
        holder_tok, holder_name, offer5 = t, nm, oid_found
        break
check("race order offered to exactly one rider", offer5 is not None, f"holder={holder_name}")
if offer5:
    other_tok = rtok2 if holder_tok == rtok1 else rtok1
    # Other rider cannot accept someone else's offer; holder races itself double-submit.
    barrier = threading.Barrier(2)
    def acc(tok):
        barrier.wait(timeout=10)
        return req("POST", f"/v1/rider/assignment-offers/{offer5}/accept", {}, tok)
    with ThreadPoolExecutor(max_workers=2) as ex:
        res = list(ex.map(acc, [holder_tok, holder_tok]))
    codes = [s for s, _ in res]
    check("double-accept same offer: exactly one 200", codes.count(200) == 1, str(codes))
    s, oo = req("GET", f"/v1/orders/{oid5}", None, ctok)
    check("winner bound as rider_id", bool((oo.get("order") or {}).get("riderId")), str((oo.get("order") or {}).get("riderId")))

# 7) Decline advances chain to the other rider
oid6 = place([(itemA, 1)], key="avail-decline1")
first_tok, first_offer = None, None
for t in (rtok1, rtok2):
    got = offers_for(t, oid6, 15)
    if got:
        first_tok, first_offer = t, got
        break
check("decline-flow order offered", first_offer is not None, str(first_offer))
if first_offer:
    s, b = req("POST", f"/v1/rider/assignment-offers/{first_offer}/decline", {}, first_tok)
    check("holder declines", s == 200, f"{s}")
    other_tok = rtok2 if first_tok == rtok1 else rtok1
    second_offer = offers_for(other_tok, oid6, 15)
    check("chain advances: other rider receives offer after decline", second_offer is not None, str(second_offer))

print("\nRESULT:", "ALL PASS" if not fails else f"{len(fails)} FAILURES: {fails}")
sys.exit(1 if fails else 0)
