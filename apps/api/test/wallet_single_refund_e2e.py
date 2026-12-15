#!/usr/bin/env python3
"""
Single prepaid refund lifecycle E2E (local wrangler dev):
bkash order -> claim -> admin verify -> partner reject (refund_due)
-> admin refund-complete credits wallet exactly once (incl. concurrent
completions); invalid completions rejected; unpaid rejects never flag.

Usage: wrangler dev --port 8787 &  then  python3 test/wallet_single_refund_e2e.py
"""
import json, secrets, subprocess, sys, threading, urllib.request, urllib.error
from concurrent.futures import ThreadPoolExecutor

BASE = "http://127.0.0.1:8787"
fails = []

def req(method, path, body=None, token=None, headers=None):
    h = {"Content-Type": "application/json", "User-Agent": "wallet-single-refund-e2e"}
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

s, b = req("POST", "/v1/auth/register", {"name": "SR Partner", "email": f"sr-p-{suf}@test.dev", "password": PW,
    "accountType": "restaurant", "restaurant": {"name": f"SingleRefund-{suf}", "addressText": "College Road, Chandpur",
    "deliveryMode": "restaurant", "lat": 23.229, "lng": 90.659, "businessType": "restaurant"}})
ptok = tok_of(b); assert s == 201, (s, b)
req("PATCH", "/v1/partner/restaurant", {"isOpen": True}, ptok)
s, b = req("POST", "/v1/partner/categories", {"name": "Mains"}, ptok); cat = (b.get("category") or {}).get("id")
s, b = req("POST", "/v1/partner/menu-items", {"name": "SR Biryani", "pricePoisha": 30000, "categoryId": cat}, ptok)
itemA = (b.get("item") or {}).get("id"); assert itemA, b

s, b = req("POST", "/v1/auth/register", {"name": "SR Cust", "email": f"sr-c-{suf}@test.dev", "password": PW, "accountType": "customer"})
ctok = tok_of(b)
s, b = req("POST", "/v1/auth/register", {"name": "SR Admin", "email": f"sr-admin-{suf}@test.dev", "password": PW, "accountType": "customer"})
atok = tok_of(b)
s, me = req("GET", "/v1/me", None, atok); auid = (me.get("user") or me).get("id")
sql(f"UPDATE users SET role='admin' WHERE id='{auid}'")  # LOCAL-FIXTURE

def wallet_bal():
    s, b = req("GET", "/v1/wallet", None, ctok)
    return b.get("availablePoisha")

def place_bkash(key):
    req("POST", "/v1/cart/clear", {}, ctok)
    s, b = req("POST", "/v1/cart/items", {"menuItemId": itemA, "qty": 1, "optionIds": []}, ctok); assert s == 200, (s, b)
    s, o = req("POST", "/v1/orders", {"paymentMethod": "bkash", "customerPhone": "01712345678", **ADDR}, ctok, {"Idempotency-Key": key})
    assert s in (200, 201), (s, o)
    return (o.get("order") or o)

_trx_n = 0
def claim_and_verify(oid):
    global _trx_n; _trx_n += 1
    s, b = req("POST", f"/v1/orders/{oid}/payment/claim", {"method": "bkash", "trxId": f"TRX{suf.upper()}{_trx_n}", "senderNumber": "01712345678"}, ctok)
    assert s in (200, 201), (s, b)
    cid = (b.get("claim") or {}).get("id")
    s, b = req("POST", f"/v1/admin/payment-claims/{cid}/verify", {}, atok)
    assert s == 200, (s, b)
    return cid

def get_order(oid):
    s, b = req("GET", f"/v1/orders/{oid}", None, ctok)
    return b.get("order") or {}

# ── Reject-after-verify -> refund_due -> credit once (concurrent completes) ──
o1 = place_bkash("sr-ord-00001")
claim_and_verify(o1["id"])
oo = get_order(o1["id"])
check("verified prepaid single is paid", oo.get("paymentStatus") == "paid", str(oo.get("paymentStatus")))
bal0 = wallet_bal()
s, b = req("POST", f"/v1/partner/orders/{o1['id']}/transition", {"action": "reject"}, ptok)
check("partner rejects paid prepaid single", s == 200, f"{s}")
oo = get_order(o1["id"])
ev = [e for e in (oo.get("events") or []) if "Refund due" in (e.get("note") or "")]
check("rejected prepaid: obligation derived (paid + refund-due event)", oo.get("status") == "rejected" and oo.get("paymentStatus") == "paid" and len(ev) == 1, f"{oo.get('status')}/{oo.get('paymentStatus')} events={len(ev)}")

barrier = threading.Barrier(4)
def complete():
    barrier.wait(timeout=10)
    return req("POST", f"/v1/admin/orders/{o1['id']}/refund-complete", {"note": "e2e"}, atok)
with ThreadPoolExecutor(max_workers=4) as ex:
    results = list(ex.map(lambda _: complete(), range(4)))
codes = [s for s, _ in results]
bal1 = wallet_bal()
check("concurrent refund-complete: exactly one 200, rest 409",
      codes.count(200) == 1 and codes.count(409) == 3, str(codes))
check("wallet credited exactly claim amount once", bal1 - bal0 == o1.get("totalPoisha"), f"delta={bal1-bal0} total={o1.get('totalPoisha')}")
s, tx = req("GET", "/v1/wallet/transactions?limit=20", None, ctok)
rc = [t for t in (tx.get("transactions") or []) if t["kind"] == "refund_credit" and t.get("orderId") == o1["id"]]
check("exactly one refund_credit entry", len(rc) == 1, str(rc))
if rc:
    s, det = req("GET", f"/v1/wallet/transactions/{rc[0]['id']}", None, ctok)
    check("credit links wallet refunds row", (det.get("refund") or {}).get("method") == "wallet" and (det.get("refund") or {}).get("status") == "completed", str(det.get("refund")))
s, b = req("POST", f"/v1/admin/orders/{o1['id']}/refund-complete", {"note": "again"}, atok)
check("repeat refund-complete after completion -> 409", s == 409 and wallet_bal() == bal1, f"{s}")
oo = get_order(o1["id"])
check("single order payment settled to refunded", oo.get("paymentStatus") == "refunded", str(oo.get("paymentStatus")))

# ── Admin-cancel path ─────────────────────────────────────────────────────────
o2 = place_bkash("sr-ord-00002")
claim_and_verify(o2["id"])
bal2 = wallet_bal()
s, b = req("POST", f"/v1/admin/orders/{o2['id']}/cancel", {"reason": "e2e admin cancel"}, atok)
check("admin cancels paid prepaid single", s == 200, f"{s}")
oo = get_order(o2["id"])
check("admin-cancelled prepaid: obligation derived (still paid pre-complete)", oo.get("paymentStatus") == "paid", str(oo.get("paymentStatus")))
s, b = req("POST", f"/v1/admin/orders/{o2['id']}/refund-complete", {}, atok)
check("admin-cancel refund credited", s == 200 and wallet_bal() - bal2 == o2.get("totalPoisha"), f"{s} delta={wallet_bal()-bal2} total={o2.get('totalPoisha')}")

# ── Invalid completions ───────────────────────────────────────────────────────
o3 = place_bkash("sr-ord-00003")  # unpaid, no claim
s, b = req("POST", f"/v1/admin/orders/{o3['id']}/refund-complete", {}, atok)
check("refund-complete on non-refund_due -> 409", s == 409 and b.get("error") == "payment_not_refund_due", f"{s} {b.get('error')}")
# (order id captured above is o3 from place_bkash scope)
s, b = req("POST", "/v1/admin/orders/00000000-0000-0000-0000-000000000000/refund-complete", {}, atok)
check("refund-complete unknown order -> 404", s == 404, f"{s}")

# ── Unpaid prepaid reject never flags ─────────────────────────────────────────
s, b = req("POST", f"/v1/partner/orders/{o3['id']}/transition", {"action": "reject"}, ptok)
check("partner rejects unpaid prepaid single", s == 200, f"{s}")
oo = get_order(o3["id"])
check("unpaid reject: no refund_due flag", oo.get("status") == "rejected" and oo.get("paymentStatus") == "unpaid", f"{oo.get('status')}/{oo.get('paymentStatus')}")

print("\nRESULT:", "ALL PASS" if not fails else f"{len(fails)} FAILURES: {fails}")
sys.exit(1 if fails else 0)
