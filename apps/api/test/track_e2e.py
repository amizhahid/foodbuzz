#!/usr/bin/env python3
"""Order-tracking endpoint E2E (local wrangler dev, default env):
GET /v1/orders/:id/track across the full lifecycle + parent + authz.
Usage: wrangler dev --port 8787 &  then  python3 track_e2e.py"""
import json, secrets, subprocess, sys, time, urllib.request, urllib.error

BASE = "http://127.0.0.1:8787"
fails = []

def req(method, path, body=None, token=None, headers=None):
    h = {"Content-Type": "application/json", "User-Agent": "track-e2e"}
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
    return r.stdout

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
    t = register(name, f"trk-{btype}-{suf}@test.dev", accountType="restaurant",
                 restaurant={"name": name, "addressText": "College Road, Chandpur", "deliveryMode": "restaurant",
                             "lat": 23.229, "lng": 90.659, "businessType": btype})
    req("PATCH", "/v1/partner/restaurant", {"isOpen": True}, t)
    s, b = req("POST", "/v1/partner/categories", {"name": "Mains"}, t); cat = (b.get("category") or {}).get("id")
    s, b = req("POST", "/v1/partner/menu-items", {"name": f"Item-{btype}", "pricePoisha": 30000, "categoryId": cat}, t)
    return t, (b.get("item") or {}).get("id")

ptok1, item1 = partner(f"TrkRest-{suf}", "restaurant")
ptok2, item2 = partner(f"TrkGroc-{suf}", "grocery")
ctok = register("Trk Cust", f"trk-c-{suf}@test.dev", accountType="customer")
ctok2 = register("Trk Other", f"trk-c2-{suf}@test.dev", accountType="customer")
atok = register("Trk Admin", f"trk-admin-{suf}@test.dev", accountType="customer")
s, me = req("GET", "/v1/me", None, atok); admin_uid = (me.get("user") or {}).get("id")
sql(f"UPDATE users SET role='admin' WHERE id='{admin_uid}'")  # LOCAL-FIXTURE

rtok = register("Trk Rider", f"trk-r-{suf}@test.dev", accountType="rider",
                vehicle={"type": "Motorbike", "number": "DHAKA-M-1234"})
req("POST", "/v1/rider/register", {"vehicleType": "Motorbike", "vehicleNumber": "DHAKA-M-1234"}, rtok)
s, me = req("GET", "/v1/me", None, rtok); r_uid = (me.get("user") or {}).get("id")
sql(f"UPDATE riders SET is_verified=1 WHERE user_id='{r_uid}'")  # LOCAL-FIXTURE
sql(f"UPDATE riders SET is_online=0 WHERE user_id != '{r_uid}'")  # LOCAL-FIXTURE isolation
req("POST", "/v1/rider/status", {"online": True, **COORDS}, rtok)

def track(oid, token=ctok):
    return req("GET", f"/v1/orders/{oid}/track", None, token)

def place(items, key):
    req("POST", "/v1/cart/clear", {}, ctok)
    for mid, q in items:
        s, b = req("POST", "/v1/cart/items", {"menuItemId": mid, "qty": q, "optionIds": []}, ctok)
        assert s == 200, (s, b)
    s, o = req("POST", "/v1/orders", {"paymentMethod": "cod", "customerPhone": "01712345678", **ADDR}, ctok, {"Idempotency-Key": key})
    assert s in (200, 201) and (o.get("order") or o.get("parent")), (s, o)
    return o

def poll_offer(target_id, timeout_s=25):
    deadline = time.time() + timeout_s
    while time.time() < deadline:
        s, b = req("GET", "/v1/rider/assignment-offers", None, rtok)
        for o in (b.get("offers") or b.get("items") or []):
            if (o.get("orderId") or o.get("parentOrderId")) == target_id:
                return o.get("id")
        time.sleep(2)
    return None

def pt(tok_, oid, action): return req("POST", f"/v1/partner/orders/{oid}/transition", {"action": action}, tok_)
def rt(oid, action): return req("POST", f"/v1/rider/orders/{oid}/transition", {"action": action}, rtok)

# ── Single order lifecycle ──
o = place([(item1, 1)], f"trk-single-{suf}")
oid = (o.get("order") or {}).get("id")
check("single order placed", bool(oid), str(oid)[:8])
s, tr = track(oid); check("track@placed 200 available:false status=placed", s == 200 and tr.get("available") is False and tr.get("status") == "placed", f"{s} {tr}")
s, b = pt(ptok1, oid, "accept");  check("partner accept", s == 200, f"{s}")
s, tr = track(oid); check("track@accepted", s == 200 and tr.get("status") == "accepted", f"{tr}")
s, b = pt(ptok1, oid, "preparing"); check("partner preparing", s == 200, f"{s}")
s, tr = track(oid); check("track@preparing", s == 200 and tr.get("status") == "preparing", f"{tr}")
s, b = pt(ptok1, oid, "ready"); check("partner ready", s == 200, f"{s}")
s, tr = track(oid); check("track@ready (no GPS yet)", s == 200 and tr.get("status") == "ready" and tr.get("available") is False, f"{tr}")

off = poll_offer(oid)
check("rider offered (placement-time matching)", off is not None, str(off))
if off:
    s, b = req("POST", f"/v1/rider/assignment-offers/{off}/accept", {}, rtok)
    check("rider accepts assignment", s == 200, f"{s}")
s, tr = track(oid); check("track@rider-assigned (still no customer GPS pre-departure)", s == 200 and tr.get("status") in ("ready", "placed", "accepted", "preparing"), f"{tr.get('status')} avail={tr.get('available')}")
s, b = rt(oid, "pickup"); check("rider pickup", s == 200, f"{s} {b.get('error','')}")
s, tr = track(oid); check("track@picked_up", s == 200 and tr.get("status") == "picked_up", f"{tr}")
s, b = rt(oid, "on-the-way"); check("rider on-the-way", s == 200, f"{s}")
s, b = req("POST", "/v1/rider/location", {**COORDS, "orderId": oid}, rtok)
check("rider posts delivery location", s == 200, f"{s}")
s, tr = track(oid)
check("track@on_the_way available:true with coords+distance",
      s == 200 and tr.get("available") is True and tr.get("status") == "on_the_way"
      and abs((tr.get("lat") or 0) - 23.229) < 1e-6 and tr.get("distanceKm") is not None,
      f"{tr}")
s, b = rt(oid, "deliver"); check("rider deliver", s == 200, f"{s}")
s, tr = track(oid); check("track@delivered status=delivered (no 500)", s == 200 and tr.get("status") == "delivered", f"{tr}")

# ── Parent / multi-vendor ──
o = place([(item1, 1), (item2, 2)], f"trk-parent-{suf}")
parent = o.get("parent") or {}
pid = parent.get("id") or (o.get("order") or {}).get("parentOrderId") or (o.get("order") or {}).get("id")
subs = o.get("subOrders") or []
check("parent order created with 2 subs", bool(pid) and len(subs) == 2, f"pid={pid} subs={len(subs)}")
s, tr = track(pid)
check("track@parent placed 200 available:false", s == 200 and tr.get("available") is False and tr.get("status") == "placed", f"{s} {tr}")
sub0 = (subs[0] or {}).get("id")
if sub0:
    s, trs = track(sub0)
    check("track@sub-order 200 (owner)", s == 200 and "status" in trs, f"{s} {trs}")
poff = poll_offer(pid)
check("rider offered parent at placement", poff is not None, str(poff))
if poff:
    s, b = req("POST", f"/v1/rider/assignment-offers/{poff}/accept", {}, rtok)
    check("rider accepts parent assignment", s == 200, f"{s}")
s, tr = track(pid)
check("track@parent assigned (no 500, status sane)", s == 200 and tr.get("status") in ("placed", "accepted", "preparing", "ready"), f"{tr}")

# ── Authorization / edge cases ──
s, b = req("GET", f"/v1/orders/{oid}/track")
check("track no token -> 401", s == 401, f"{s}")
s, b = track(oid, ctok2)
check("track other customer -> 404 (no leak)", s == 404 and b.get("error") == "order_not_found", f"{s} {b}")
s, b = track(pid, ctok2)
check("track parent other customer -> 404", s == 404, f"{s}")
s, b = track(oid, atok)
check("track admin -> 200", s == 200 and b.get("status") == "delivered", f"{s} {b}")
s, b = track("does-not-exist")
check("track nonexistent -> 404", s == 404, f"{s}")
s, b = track("!!!&*%")
check("track garbage id -> 404 (no 500)", s == 404, f"{s}")

print("\nRESULT:", "ALL PASS" if not fails else f"{len(fails)} FAILURES: {fails}")
sys.exit(1 if fails else 0)
