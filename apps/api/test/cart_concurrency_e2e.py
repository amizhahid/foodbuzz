#!/usr/bin/env python3
"""
Cart concurrency integrity E2E (local wrangler dev):
- 20 concurrent adds of the SAME product merge to one row, qty exact
- 10 different products added rapidly all persist (no lost overwrites)
- mixed restaurant + grocery adds coexist
- migration 0025 dedupes pre-existing duplicate lines + unique index
  keeps concurrent inserts merging (insert-conflict retry path)

Usage: wrangler dev --port 8787 &  then  python3 test/cart_concurrency_e2e.py
"""
import json, secrets, subprocess, sys, threading, urllib.request, urllib.error
from concurrent.futures import ThreadPoolExecutor

BASE = "http://127.0.0.1:8787"
fails = []

def req(method, path, body=None, token=None, headers=None):
    h = {"Content-Type": "application/json", "User-Agent": "cart-concurrency-e2e"}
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
    assert r.returncode == 0, (cmd, r.stdout[-500:], r.stderr[-300:])
    return r.stdout

def check(label, cond, extra=""):
    print(("PASS " if cond else "FAIL ") + label + (f"  {extra}" if extra else ""))
    if not cond: fails.append(label)

def tok_of(b): return b.get("accessToken") or (b.get("session") or {}).get("accessToken") or b.get("token")

suf = secrets.token_hex(3); PW = secrets.token_urlsafe(12)
s, b = req("POST", "/v1/auth/register", {"name": "Cart Conc Cust", "email": f"cartconc-{suf}@test.dev", "password": PW, "accountType": "customer"})
ctok = tok_of(b); assert s == 201 and ctok, (s, b)
s, me = req("GET", "/v1/me", None, ctok); cuid = (me.get("user") or me).get("id")

sql("UPDATE menu_items SET is_available=1, stock_quantity=NULL WHERE id IN ('item-kl1','item-kl2','item-kl3','item-kd1','item-kd2','item-kd3','item-taj1','item-taj2','item-taj3','item-ban1')")
sql("UPDATE restaurants SET is_open=1, is_active=1 WHERE id IN (SELECT id FROM restaurants WHERE slug IN ('kacchi-lovers','kacchi-dine-chandpur','taj-hotel-restaurant','bangaliana-restaurant'))")

def cart():
    s, b = req("GET", "/v1/cart", None, ctok)
    assert s == 200, (s, b)
    return b

def add(mid, qty=1):
    return req("POST", "/v1/cart/items", {"menuItemId": mid, "qty": qty, "optionIds": []}, ctok)

# ── Dedupe migration proof (fixture duplicates, then apply 0025) ──
s, b = add("item-kl1", 2); assert s == 200, (s, b)
sql(f"INSERT INTO cart_items (id, cart_id, menu_item_id, qty, note, modifiers_json, unit_price_poisha, created_at) "
    f"SELECT 'dup-row-{suf}', cart_id, menu_item_id, 5, note, modifiers_json, unit_price_poisha, created_at FROM cart_items WHERE cart_id=(SELECT id FROM carts WHERE user_id='{cuid}') AND menu_item_id='item-kl1'")
r = subprocess.run(["npx", "wrangler", "d1", "migrations", "apply", "foodbuzz-db", "--local"], cwd=".", capture_output=True, text=True, timeout=300)
check("migration 0025 applies", r.returncode == 0, (r.stdout + r.stderr)[-200:])
c = cart()
rows = [i for i in (c.get("items") or []) if i.get("menuItemId") == "item-kl1"]
check("duplicate lines merged by migration (qty 2+5=7, one row)",
      len(rows) == 1 and rows[0]["qty"] == 7, str(rows))
req("POST", "/v1/cart/clear", {}, ctok)

# ── Same product x20 concurrent ──
barrier = threading.Barrier(20)
def add_same(_):
    barrier.wait(timeout=15)
    return add("item-kl1", 1)
with ThreadPoolExecutor(max_workers=20) as ex:
    results = list(ex.map(add_same, range(20)))
codes = [s for s, _ in results]
c = cart()
rows = [i for i in (c.get("items") or []) if i.get("menuItemId") == "item-kl1"]
check("20 concurrent same-product adds: all 200, one row qty=20",
      all(s == 200 for s in codes) and len(rows) == 1 and rows[0]["qty"] == 20, f"codes={codes} rows={rows}")

# Cap: one more add must 422 qty_limit_exceeded, qty stays 20
s, b = add("item-kl1", 1)
check("21st add rejected qty_limit_exceeded", s == 422 and b.get("error") == "qty_limit_exceeded", f"{s} {b.get('error')}")
c = cart()
rows = [i for i in (c.get("items") or []) if i.get("menuItemId") == "item-kl1"]
check("qty unchanged at cap", len(rows) == 1 and rows[0]["qty"] == 20, str(rows))
req("POST", "/v1/cart/clear", {}, ctok)

# ── Ten different products rapid ──
ids = ["item-kl1","item-kl2","item-kl3","item-kd1","item-kd2","item-kd3","item-taj1","item-taj2","item-taj3","item-ban1"]
barrier = threading.Barrier(len(ids))
def add_diff(mid):
    barrier.wait(timeout=15)
    return add(mid, 1)
with ThreadPoolExecutor(max_workers=len(ids)) as ex:
    results = list(ex.map(add_diff, ids))
codes = [s for s, _ in results]
c = cart()
got = {i["menuItemId"] for i in (c.get("items") or [])}
check("10 different products all persist exactly once",
      all(s == 200 for s in codes) and got == set(ids) and all(i["qty"] == 1 for i in c["items"]),
      f"codes={codes} missing={set(ids)-got}")
req("POST", "/v1/cart/clear", {}, ctok)

# ── Mixed restaurant + grocery ──
s, b = req("POST", "/v1/auth/register", {"name": "Cart Conc Grocery", "email": f"cartconc-g-{suf}@test.dev", "password": PW,
    "accountType": "restaurant", "restaurant": {"name": f"CartConcGrocer-{suf}", "addressText": "College Road, Chandpur",
    "deliveryMode": "restaurant", "lat": 23.229, "lng": 90.659, "businessType": "grocery"}})
gtok = tok_of(b); assert s == 201, (s, b)
req("PATCH", "/v1/partner/restaurant", {"isOpen": True}, gtok)
s, b = req("POST", "/v1/partner/categories", {"name": "Staples"}, gtok); gcat = (b.get("category") or {}).get("id")
s, b = req("POST", "/v1/partner/menu-items", {"name": "Conc Rice", "pricePoisha": 5000, "categoryId": gcat, "unit": "Kg", "stockQuantity": 50}, gtok)
gitem = (b.get("item") or {}).get("id"); assert gitem, b
mixed = [("item-kl1", 1)] * 3 + [(gitem, 2)] * 3
barrier = threading.Barrier(len(mixed))
def add_mixed(pair):
    barrier.wait(timeout=15)
    return add(pair[0], pair[1])
with ThreadPoolExecutor(max_workers=len(mixed)) as ex:
    results = list(ex.map(add_mixed, mixed))
codes = [s for s, _ in results]
c = cart()
by_menu = {i["menuItemId"]: i["qty"] for i in (c.get("items") or [])}
biz_types = {b.get("businessType") for b in (c.get("businesses") or [])}
check("mixed restaurant+grocery concurrent adds merge correctly",
      all(s == 200 for s in codes) and by_menu.get("item-kl1") == 3 and by_menu.get(gitem) == 6,
      f"codes={codes} byMenu={by_menu}")
check("cart remains multi-vendor grouped", len(c.get("businesses") or []) >= 2, str(biz_types))

# ── Idempotent adds (lost-response retry must not double-apply) ──
def add_key(mid, qty, key):
    return req("POST", "/v1/cart/items", {"menuItemId": mid, "qty": qty, "optionIds": []}, ctok, {"Idempotency-Key": key})

req("POST", "/v1/cart/clear", {}, ctok)
k1 = f"idem-seq-{suf}"
s1, _ = add_key("item-kl1", 3, k1)
s2, _ = add_key("item-kl1", 3, k1)  # retry after lost response
c = cart()
rows = [i for i in (c.get("items") or []) if i.get("menuItemId") == "item-kl1"]
check("same Idempotency-Key replayed: qty applied exactly once (3, not 6)",
      s1 == 200 and s2 == 200 and len(rows) == 1 and rows[0]["qty"] == 3, f"s1={s1} s2={s2} rows={rows}")
s3, _ = add_key("item-kl1", 2, f"idem-seq2-{suf}")  # distinct key = distinct operation
c = cart()
rows = [i for i in (c.get("items") or []) if i.get("menuItemId") == "item-kl1"]
check("distinct key applies normally (3+2=5)", s3 == 200 and len(rows) == 1 and rows[0]["qty"] == 5, f"s3={s3} rows={rows}")

req("POST", "/v1/cart/clear", {}, ctok)
k_race = f"idem-race-{suf}"
barrier = threading.Barrier(10)
def add_race(_):
    barrier.wait(timeout=15)
    return add_key("item-kl1", 2, k_race)
with ThreadPoolExecutor(max_workers=10) as ex:
    results = list(ex.map(add_race, range(10)))
codes = [s for s, _ in results]
c = cart()
rows = [i for i in (c.get("items") or []) if i.get("menuItemId") == "item-kl1"]
check("10 concurrent same-key adds: all 200, applied exactly once (qty=2)",
      all(s == 200 for s in codes) and len(rows) == 1 and rows[0]["qty"] == 2, f"codes={codes} rows={rows}")

print("\nRESULT:", "ALL PASS" if not fails else f"{len(fails)} FAILURES: {fails}")
sys.exit(1 if fails else 0)
