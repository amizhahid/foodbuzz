#!/usr/bin/env python3
"""
FoodBuzz Wallet E2E (local wrangler dev): admin funding, wallet checkout,
insufficient-balance gate, cancel/reject reversals, parent delta reversal,
prepaid refund_due -> refund-complete wallet credit, reservation expiry,
concurrent spends, cross-customer isolation.

Usage:
  cd apps/api
  npx wrangler d1 migrations apply foodbuzz-db --local
  npx wrangler d1 execute foodbuzz-db --local --file=seed/seed_demo.sql
  npx wrangler dev --port 8787 &
  python3 test/wallet_e2e.py
"""
import json, secrets, subprocess, sys, threading, time, urllib.request, urllib.error
from concurrent.futures import ThreadPoolExecutor

BASE = "http://127.0.0.1:8787"
fails = []

def req(method, path, body=None, token=None, headers=None):
    h = {"Content-Type": "application/json", "User-Agent": "wallet-e2e"}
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

def register_partner(tag, biz):
    s, b = req("POST", "/v1/auth/register", {"name": tag, "email": f"wal-{tag}-{suf}@test.dev", "password": PW,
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

def wallet(tok):
    s, b = req("GET", "/v1/wallet", None, tok)
    assert s == 200, (s, b)
    return b

def txns(tok, limit=100):
    s, b = req("GET", f"/v1/wallet/transactions?limit={limit}", None, tok)
    assert s == 200, (s, b)
    return b.get("transactions") or []

def place(ctok, items, payment="cod", key=None):
    req("POST", "/v1/cart/clear", {}, ctok)
    for mid, qty in items:
        s, b = req("POST", "/v1/cart/items", {"menuItemId": mid, "qty": qty, "optionIds": []}, ctok)
        assert s == 200, (s, b)
    headers = {"Idempotency-Key": key} if key else None
    return req("POST", "/v1/orders", {"paymentMethod": payment, "customerPhone": "01712345678", **ADDR}, ctok, headers)

ptok, prid = register_partner("P1", f"WalletP-{suf}")
ptok2, prid2 = register_partner("P2", f"WalletP2-{suf}")
s, b = req("POST", "/v1/partner/categories", {"name": "Mains"}, ptok); cat = (b.get("category") or {}).get("id")
s, b = req("POST", "/v1/partner/categories", {"name": "Mains2"}, ptok2); cat2 = (b.get("category") or {}).get("id")
itemA = make_item(ptok, cat, "Wallet Biryani", 30000)
itemB = make_item(ptok, cat, "Wallet Borhani", 8000)
itemC = make_item(ptok2, cat2, "Wallet Item2", 10000)

s, b = req("POST", "/v1/auth/register", {"name": "Wallet Cust", "email": f"wal-c-{suf}@test.dev", "password": PW, "accountType": "customer"})
ctok = tok_of(b); assert ctok
s, me = req("GET", "/v1/me", None, ctok); cuid = (me.get("user") or me).get("id")
s, b = req("POST", "/v1/auth/register", {"name": "Wallet Cust2", "email": f"wal-c2-{suf}@test.dev", "password": PW, "accountType": "customer"})
ctok2 = tok_of(b)
s, b = req("POST", "/v1/auth/register", {"name": "Wallet Admin", "email": f"wal-admin-{suf}@test.dev", "password": PW, "accountType": "customer"})
atok = tok_of(b)
s, me = req("GET", "/v1/me", None, atok); auid = (me.get("user") or me).get("id")
sql(f"UPDATE users SET role='admin' WHERE id='{auid}'")  # LOCAL-FIXTURE promotion

w = wallet(ctok)
check("fresh wallet zero", w.get("availablePoisha") == 0 and w.get("reservedPoisha") == 0, str(w))

# Admin adjustment gates
s, b = req("POST", f"/v1/admin/wallet/{cuid}/adjustments", {"amountPoisha": 1000, "reason": "nope", "idempotencyKey": "adj-nope-0001"}, ctok)
check("non-admin adjustment -> 403", s == 403, f"{s}")
s, b = req("POST", f"/v1/admin/wallet/{cuid}/adjustments", {"amountPoisha": 100000, "reason": "", "idempotencyKey": "adj-seed-0001"}, atok)
check("adjustment without reason -> 400", s == 400, f"{s}")
s, b = req("POST", f"/v1/admin/wallet/{cuid}/adjustments", {"amountPoisha": 0, "reason": "zero amount", "idempotencyKey": "adj-zero-0001"}, atok)
check("zero adjustment -> 400", s == 400, f"{s}")
s, b = req("POST", f"/v1/admin/wallet/{cuid}/adjustments", {"amountPoisha": 100000, "reason": "E2E seed credit", "idempotencyKey": "adj-seed-0001"}, atok)
check("admin seed credit +100000", s == 200 and b.get("availablePoisha") == 100000, f"{s} {b}")
s, b = req("POST", f"/v1/admin/wallet/{cuid}/adjustments", {"amountPoisha": 100000, "reason": "E2E seed credit", "idempotencyKey": "adj-seed-0001"}, atok)
check("adjustment replay no double-credit", s == 200 and b.get("replayed") is True and b.get("availablePoisha") == 100000, f"{s} {b}")
s, b = req("POST", f"/v1/admin/wallet/{cuid}/adjustments", {"amountPoisha": -200000, "reason": "too much", "idempotencyKey": "adj-neg-00001"}, atok)
check("negative beyond balance -> 409", s == 409, f"{s}")
s, b = req("GET", f"/v1/wallet/transactions/{txns(ctok)[0]['id']}", None, ctok2)
check("other customer txn detail -> 404", s == 404, f"{s}")
check("other customer wallet is own (0)", wallet(ctok2).get("availablePoisha") == 0)

# Wallet checkout (single)
s, o = place(ctok, [(itemA, 1)], payment="wallet", key="wk-order-0001")
order1 = o.get("order") or o
total1 = order1.get("totalPoisha")
check("wallet checkout placed+paid", s in (200, 201) and order1.get("paymentMethod") == "wallet" and order1.get("paymentStatus") == "paid", f"{s} {order1.get('paymentMethod')}/{order1.get('paymentStatus')}")
w = wallet(ctok)
check("balance debited by total, reserved 0", w.get("availablePoisha") == 100000 - total1 and w.get("reservedPoisha") == 0, f"avail={w.get('availablePoisha')} total={total1}")
kinds = [t["kind"] for t in txns(ctok)]
check("ledger has reservation+debit", "reservation" in kinds and "debit" in kinds, str(kinds))

# Insufficient balance gate (cart must survive)
s, b = place(ctok, [(itemA, 3)], payment="wallet", key="wk-order-0002")
check("insufficient wallet -> 409", s == 409 and b.get("error") == "insufficient_wallet_balance", f"{s} {b.get('error')}")
s, cart = req("GET", "/v1/cart", None, ctok)
check("cart intact after insufficient", (cart.get("itemCount") or 0) == 3, str(cart.get("itemCount")))

# Customer cancel wallet order -> reversal
oid1 = order1.get("id")
s, b = req("POST", f"/v1/orders/{oid1}/cancel", {}, ctok)
check("customer cancels wallet order", s == 200, f"{s} {b.get('error','')}")
w = wallet(ctok)
check("cancel reversal restores balance", w.get("availablePoisha") == 100000, str(w))
s, b = req("GET", f"/v1/orders/{oid1}", None, ctok)
check("cancelled wallet order paymentStatus=refunded", ((b.get("order") or {}).get("paymentStatus") == "refunded"), str((b.get('order') or {}).get('paymentStatus')))
check("reversal txn present", any(t["kind"] == "reversal" for t in txns(ctok)))

# Partner reject wallet order -> reversal
s, o = place(ctok, [(itemB, 1)], payment="wallet", key="wk-order-0003")
oid2 = (o.get("order") or o).get("id"); total2 = (o.get("order") or o).get("totalPoisha")
before = wallet(ctok)["availablePoisha"]
s, b = req("POST", f"/v1/partner/orders/{oid2}/transition", {"action": "reject"}, ptok)
check("partner rejects wallet order", s == 200, f"{s}")
w = wallet(ctok)
check("reject reversal restores balance", w.get("availablePoisha") == before + total2, f"before={before} after={w.get('availablePoisha')} total={total2}")

# COD regression: cod order + customer cancel still works, wallet untouched
s, o = place(ctok, [(itemB, 1)], payment="cod", key="wk-cod-00001")
oidc = (o.get("order") or o).get("id")
cand_before = wallet(ctok)["availablePoisha"]
s, b = req("POST", f"/v1/orders/{oidc}/cancel", {}, ctok)
check("COD order cancel still works, wallet untouched", s == 200 and wallet(ctok)["availablePoisha"] == cand_before, f"{s}")

# Parent wallet order + sub reject delta reversal
s, o = place(ctok, [(itemA, 1), (itemC, 1)], payment="wallet", key="wk-parent-001")
parent = o.get("parent") or {}
pid = parent.get("id")
check("parent wallet order placed", s in (200, 201) and bool(pid), f"{s} pid={pid}")
if pid:
    s, bundle = req("GET", f"/v1/orders/{pid}", None, ctok)
    ptotal_before = (bundle.get("parent") or {}).get("totalPoisha")
    subs = ((bundle.get("parent") or {}).get("subOrders") or [])
    sub2 = next((x for x in subs if x.get("businessId") == prid2), None)
    bal_before = wallet(ctok)["availablePoisha"]
    s, b = req("POST", f"/v1/partner/orders/{sub2['id']}/transition", {"action": "reject"}, ptok2)
    check("vendor2 rejects wallet parent sub", s == 200, f"{s}")
    s, bundle2 = req("GET", f"/v1/orders/{pid}", None, ctok)
    ptotal_after = (bundle2.get("parent") or {}).get("totalPoisha")
    bal_after = wallet(ctok)["availablePoisha"]
    check("parent delta reversal credited (debited-newTotal)", bal_after - bal_before == (ptotal_before - ptotal_after) and ptotal_after < ptotal_before,
          f"delta={bal_after-bal_before} expected={ptotal_before-ptotal_after}")

# Prepaid parent refund_due -> refund-complete credits wallet exactly once
s, o = place(ctok, [(itemA, 1), (itemC, 1)], payment="bkash", key="wk-pp-000001")
ppid = (o.get("parent") or {}).get("id")
check("prepaid parent placed", bool(ppid), f"{s}")
if ppid:
    s, bundle = req("GET", f"/v1/orders/{ppid}", None, ctok)
    ptotal = (bundle.get("parent") or {}).get("totalPoisha")
    s, claim = req("POST", f"/v1/orders/{ppid}/payment/claim", {"method": "bkash", "trxId": f"TRX{suf.upper()}", "senderNumber": "01712345678"}, ctok)
    claim_id = (claim.get("claim") or {}).get("id")
    check("parent claim pending", s in (200, 201) and bool(claim_id), f"{s} {claim}")
    s, b = req("POST", f"/v1/admin/payment-claims/{claim_id}/verify", {}, atok)
    check("admin verifies claim", s == 200, f"{s} {b.get('error','')}")
    subs = ((bundle.get("parent") or {}).get("subOrders") or [])
    sub2 = next((x for x in subs if x.get("businessId") == prid2), None)
    s, b = req("POST", f"/v1/partner/orders/{sub2['id']}/transition", {"action": "reject"}, ptok2)
    check("vendor2 rejects prepaid sub", s == 200, f"{s}")
    s, bundle2 = req("GET", f"/v1/orders/{ppid}", None, ctok)
    pnow = bundle2.get("parent") or {}
    check("parent flagged refund_due", pnow.get("paymentStatus") == "refund_due", str(pnow.get("paymentStatus")))
    bal_before = wallet(ctok)["availablePoisha"]
    expected_delta = ptotal - pnow.get("totalPoisha", ptotal)
    s, b = req("POST", f"/v1/admin/orders/{ppid}/refund-complete", {"note": "E2E wallet refund"}, atok)
    bal_after = wallet(ctok)["availablePoisha"]
    check("refund-complete credits wallet delta once", s == 200 and bal_after - bal_before == expected_delta and expected_delta > 0,
          f"s={s} balDelta={bal_after-bal_before} expected={expected_delta} resp={b.get('walletCreditedPoisha')}")
    s, b2 = req("POST", f"/v1/admin/orders/{ppid}/refund-complete", {"note": "again"}, atok)
    check("second refund-complete -> 409, no double credit", s == 409 and wallet(ctok)["availablePoisha"] == bal_after, f"{s}")
    rc = [t for t in txns(ctok) if t["kind"] == "refund_credit"]
    check("refund_credit txn present", len(rc) == 1 and rc[0]["amountPoisha"] == expected_delta, str(rc))
    if rc:
        s, det = req("GET", f"/v1/wallet/transactions/{rc[0]['id']}", None, ctok)
        refund = det.get("transaction") and det.get("refund")
        check("txn detail links wallet refund row", bool(refund) and refund.get("method") == "wallet" and refund.get("status") == "completed", str(refund))

# Reservation expiry (lazy): backdated orphan reservation releases on read
bal0 = wallet(ctok)["availablePoisha"]
sql(f"INSERT INTO wallet_ledger (id, user_id, kind, amount_poisha, source_key, created_at) VALUES ('exp-res-{suf}', '{cuid}', 'reservation', 7000, 'wallet-reservation:exp-1', {int(time.time()*1000) - 31*60*1000})")
w = wallet(ctok)
check("stale reservation lazy-released (balance restored)", w.get("availablePoisha") == bal0 and w.get("reservedPoisha") == 0, f"bal0={bal0} now={w}")
check("expiry release txn present", any(t["kind"] == "release" for t in txns(ctok)))

# Concurrent spends cannot overspend
s, o = place(ctok, [(itemA, 1)], payment="cod", key="wk-conc-seed")
unit_total_probe = (o.get("order") or o).get("totalPoisha")
target = unit_total_probe * 2  # exactly two orders affordable
cur = wallet(ctok)["availablePoisha"]
diff = target - cur
if diff > 0:
    s, b = req("POST", f"/v1/admin/wallet/{cuid}/adjustments", {"amountPoisha": diff, "reason": "Concurrency top-up", "idempotencyKey": "adj-conc-0001"}, atok)
    assert s == 200, (s, b)
bal_before_conc = wallet(ctok)["availablePoisha"]
expected_successes = bal_before_conc // unit_total_probe
check("concurrency setup balance affords >=2 orders", expected_successes >= 2, f"bal={bal_before_conc} unit={unit_total_probe} expected={expected_successes}")

def spend(i):
    # Shared-cart races (another thread clears mid-flight) surface as
    # cart errors BEFORE any wallet reservation — retry those; wallet
    # outcomes (200 / insufficient) are terminal per attempt.
    last = ("cart_race", 0)
    for attempt in range(8):
        req("POST", "/v1/cart/clear", {}, ctok)
        s1, _ = req("POST", "/v1/cart/items", {"menuItemId": itemA, "qty": 1, "optionIds": []}, ctok)
        if s1 != 200:
            last = ("cart", s1); continue
        s2, b2 = req("POST", "/v1/orders", {"paymentMethod": "wallet", "customerPhone": "01712345678", **ADDR}, ctok, {"Idempotency-Key": f"wk-conc-{i}-{attempt}"})
        if s2 in (200, 201): return ("ok", (b2.get("order") or {}).get("totalPoisha") or 0)
        if b2.get("error") == "insufficient_wallet_balance": return ("insufficient_wallet_balance", s2)
        last = (b2.get("error") or s2, s2)
    return last

with ThreadPoolExecutor(max_workers=6) as ex:
    outs = list(ex.map(spend, range(6)))
oks = [o for o in outs if o[0] == "ok"]
final_bal = wallet(ctok)["availablePoisha"]
spent = sum(o[1] for o in oks)
check("concurrent spends: exactly-once debits, balance never negative",
      len(oks) >= 1 and final_bal == bal_before_conc - spent and final_bal >= 0,
      f"outs={outs} final={final_bal} spent={spent} bal_before={bal_before_conc}")

print("\nRESULT:", "ALL PASS" if not fails else f"{len(fails)} FAILURES: {fails}")
sys.exit(1 if fails else 0)
