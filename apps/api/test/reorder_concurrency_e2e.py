#!/usr/bin/env python3
"""
True-concurrency test for POST /v1/orders/:id/reorder idempotency.

Fires N simultaneous reorder requests carrying the SAME Idempotency-Key
and asserts the order's lines are applied to the cart EXACTLY ONCE
(claim-first + per-line atomic D1 batch progress markers), then repeats
with a fresh key to show per-key (not per-order) dedupe semantics.

Usage (local dev only):
  cd apps/api
  npx wrangler d1 migrations apply foodbuzz-db --local
  npx wrangler d1 execute foodbuzz-db --local --file=seed/seed_demo.sql
  npx wrangler dev --port 8787 &
  python3 test/reorder_concurrency_e2e.py
"""
import json, secrets, subprocess, sys, threading, urllib.request, urllib.error
from concurrent.futures import ThreadPoolExecutor

BASE = "http://127.0.0.1:8787"
API = "."  # run from apps/api
fails = []

def req(method, path, body=None, token=None):
    h = {"Content-Type": "application/json", "User-Agent": "reorder-concurrency-e2e"}
    if token: h["Authorization"] = f"Bearer {token}"
    r = urllib.request.Request(BASE + path, data=json.dumps(body).encode() if body is not None else None, headers=h, method=method)
    try:
        with urllib.request.urlopen(r, timeout=60) as x:
            return x.status, json.loads(x.read() or b"{}")
    except urllib.error.HTTPError as e:
        raw = e.read()
        try: return e.code, json.loads(raw or b"{}")
        except Exception: return e.code, {"raw": raw[:200]}

def sql(cmd):
    r = subprocess.run(["npx", "wrangler", "d1", "execute", "foodbuzz-db", "--local", "--command", cmd],
                       cwd=API, capture_output=True, text=True, timeout=120)
    if r.returncode != 0:
        print("SQL FAILED:", cmd, r.stdout[-400:], r.stderr[-400:]); sys.exit(1)

def check(label, cond, extra=""):
    print(("PASS " if cond else "FAIL ") + label + (f"  {extra}" if extra else ""))
    if not cond: fails.append(label)

suf = secrets.token_hex(3)
PW = secrets.token_urlsafe(12)
s, b = req("POST", "/v1/auth/register", {"name": "Conc Cust", "email": f"conc-{suf}@test.dev", "password": PW, "accountType": "customer"})
assert s == 201, (s, b)
tok = b.get("accessToken") or (b.get("session") or {}).get("accessToken") or b.get("token")
assert tok

sql("UPDATE menu_items SET price_poisha=35000, is_available=1 WHERE id='item-kl1'")
sql("UPDATE menu_items SET is_available=1 WHERE id='item-kl3'")
sql("INSERT OR IGNORE INTO modifier_groups (id, menu_item_id, name, min_select, max_select, sort_order) VALUES ('e2eg1', 'item-kl1', 'Add extras', 0, 3, 1)")
sql("INSERT OR IGNORE INTO modifier_options (id, group_id, name, price_delta_poisha, is_available) VALUES ('e2eo1', 'e2eg1', 'Extra meat', 5000, 1)")

s, b = req("POST", "/v1/cart/items", {"menuItemId": "item-kl1", "qty": 2, "optionIds": ["e2eo1"]}, tok); assert s == 200, (s, b)
s, b = req("POST", "/v1/cart/items", {"menuItemId": "item-kl3", "qty": 1, "optionIds": []}, tok); assert s == 200, (s, b)
s, order = req("POST", "/v1/orders", {"paymentMethod": "cod", "customerPhone": "01712345678",
                                      "addressText": "College Road, Chandpur", "lat": 23.229, "lng": 90.659}, tok)
assert s in (200, 201), (s, order)
oid = (order.get("order") or order).get("id")
sql(f"UPDATE orders SET status='delivered' WHERE id='{oid}'")
sql("UPDATE menu_items SET price_poisha=37000 WHERE id='item-kl1'")
sql("UPDATE menu_items SET is_available=0 WHERE id='item-kl3'")
s, b = req("POST", "/v1/cart/items", {"menuItemId": "item-kl1", "qty": 1, "optionIds": ["e2eo1"]}, tok)
assert s == 200, (s, b)
check("setup: delivered order + pre-added kl1 x1 @42000", True, str(oid)[:8])

def fire_concurrent(key, n=8):
    barrier = threading.Barrier(n)
    def worker():
        barrier.wait(timeout=30)
        return req("POST", f"/v1/orders/{oid}/reorder", {"idempotencyKey": key}, tok)
    with ThreadPoolExecutor(max_workers=n) as ex:
        return list(ex.map(lambda _: worker(), range(n)))

results = fire_concurrent("conc-key-0001", 8)
statuses = [s for s, _ in results]
check("8 concurrent same-key calls all 200", all(s == 200 for s in statuses), str(statuses))
carts = [b.get("cart") or {} for _, b in results]
final = carts[-1]
kl1_rows = [i for i in (final.get("items") or []) if i.get("menuItemId") == "item-kl1"]
check("exactly-once: kl1 qty is 1+2=3 (not 3+2*(n-1))",
      len(kl1_rows) == 1 and kl1_rows[0]["qty"] == 3 and final.get("subtotalPoisha") == 126000,
      f"rows={kl1_rows} subtotal={final.get('subtotalPoisha')}")
check("every concurrent response reports the kl1 add",
      all(any(a.get("menuItemId") == "item-kl1" and a.get("qty") == 2 for a in (b.get("added") or [])) for _, b in results))
check("every concurrent response reports kl3 skip",
      all(any(x.get("reason") == "product_unavailable" for x in (b.get("skipped") or [])) for _, b in results))

results2 = fire_concurrent("conc-key-0002", 4)
final2 = results2[-1][1].get("cart") or {}
kl1_rows2 = [i for i in (final2.get("items") or []) if i.get("menuItemId") == "item-kl1"]
check("fresh key concurrent x4 applies exactly once more (qty 5)",
      all(s == 200 for s, _ in results2) and len(kl1_rows2) == 1 and kl1_rows2[0]["qty"] == 5,
      f"rows={kl1_rows2}")

print("\nRESULT:", "ALL PASS" if not fails else f"{len(fails)} FAILURES: {fails}")
sys.exit(1 if fails else 0)
