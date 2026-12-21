import WalletFunding from "./WalletFunding";
import { useCallback, useEffect, useState } from "react";
import { api, API_BASE, fetchAdminSettlements, formatTaka, formatTime, friendlyError, type AdminSettlements } from "../api";
import { BanknoteIcon, BikeIcon, ClockIcon, PackageIcon, ShieldIcon } from "../icons";
import { StatusPill } from "../ui";
import SupportManagement from "./SupportManagement";
import OrderRoutingSettings from "./OrderRoutingSettings";

// eslint-disable-next-line @typescript-eslint/no-explicit-any
type AnyRow = any;

export default function AdminConsole() {
  const [stats, setStats] = useState<AnyRow>(null);
  const [claims, setClaims] = useState<AnyRow[]>([]);
  const [refundClaims, setRefundClaims] = useState<AnyRow[]>([]);
  const [orders, setOrders] = useState<AnyRow[]>([]);
  const [riders, setRiders] = useState<AnyRow[]>([]);
  const [restaurants, setRestaurants] = useState<AnyRow[]>([]);
  const [users, setUsers] = useState<AnyRow[]>([]);
  const [customerQuery, setCustomerQuery] = useState("");
  const [statusFilter, setStatusFilter] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [success, setSuccess] = useState<string | null>(null);
  const [busyId, setBusyId] = useState<string | null>(null);
  const [rcData, setRcData] = useState<AnyRow>(null);
  const [draftText, setDraftText] = useState("");
  const [rcNote, setRcNote] = useState("");
  const [bizList, setBizList] = useState<AnyRow[]>([]);
  const [bizTypeFilter, setBizTypeFilter] = useState("");
  const [bizStatusView, setBizStatusView] = useState("");
  const [bizSearch, setBizSearch] = useState("");
  const [bizDeleteFor, setBizDeleteFor] = useState<AnyRow>(null);
  const [bizConfirmName, setBizConfirmName] = useState("");
  const [rcPreviewSource, setRcPreviewSource] = useState<"draft" | "published">("draft");
  const [membershipPlans, setMembershipPlans] = useState<AnyRow[]>([]);
  const [membershipUsage, setMembershipUsage] = useState<AnyRow[]>([]);
  const [membershipDrafts, setMembershipDrafts] = useState<Record<string, Record<string, string>>>({});
  const [membershipBools, setMembershipBools] = useState<Record<string, Record<string, boolean>>>({});
  const [membershipBusy, setMembershipBusy] = useState(false);
  const [walletQuery, setWalletQuery] = useState("");
  const [walletData, setWalletData] = useState<AnyRow>(null);
  const [walletBusy, setWalletBusy] = useState(false);
  const [adjAmount, setAdjAmount] = useState("");
  const [adjSign, setAdjSign] = useState<"credit" | "debit">("credit");
  const [adjReason, setAdjReason] = useState("");
  const [rcDiscovery, setRcDiscovery] = useState<AnyRow[]>([]);
  const [settlements, setSettlements] = useState<AdminSettlements | null>(null);
  const [settlementsDays, setSettlementsDays] = useState<number | "all">(30);
  const [settlementsError, setSettlementsError] = useState<string | null>(null);
  const [settlementsLoading, setSettlementsLoading] = useState(false);

  const loadOrders = useCallback(async () => {
    const query = statusFilter ? `?status=${encodeURIComponent(statusFilter)}` : "";
    const data = await api.get(`/v1/admin/orders${query}`);
    setOrders(data.items ?? []);
  }, [statusFilter]);

  const loadAll = useCallback(async () => {
    setError(null);
    try {
      const [s, c, vc, o, r, rest] = await Promise.all([
        api.get("/v1/admin/stats"),
        api.get("/v1/admin/payment-claims?status=pending"),
        api.get("/v1/admin/payment-claims?status=verified").catch(() => ({ items: [] })),
        api.get("/v1/admin/orders"),
        api.get("/v1/admin/riders"),
        api.get("/v1/admin/restaurants"),
      ]);
      setStats(s);
      setClaims(c.items ?? []);
      setRefundClaims((vc.items ?? []).filter((x: AnyRow) => x.parentPaymentStatus === "refund_due"));
      setOrders(o.items ?? []);
      setRiders(r.items ?? []);
      setRestaurants(rest.items ?? []);
      try {
        const u = await api.get("/v1/admin/users");
        setUsers(u.items ?? []);
      } catch {
        setUsers([]);
      }
    } catch (e) {
      setError(friendlyError(e instanceof Error ? e.message : "load_failed"));
    }
  }, []);

  useEffect(() => {
    void loadAll();
  }, [loadAll]);

  const loadRemoteConfig = useCallback(async () => {
    try {
      const d = await api.get("/v1/admin/config");
      setRcData(d);
      const cfg = d.draft?.config ?? d.current?.config;
      if (cfg) setDraftText(JSON.stringify(cfg, null, 2));
      try {
        const disc = await api.get("/v1/discovery/home");
        setRcDiscovery(Array.isArray(disc.sections) ? disc.sections : []);
      } catch { setRcDiscovery([]); }
    } catch {
      setRcData(null);
    }
  }, []);

  useEffect(() => {
    void loadRemoteConfig();
  }, [loadRemoteConfig]);

  const loadBiz = useCallback(async () => {
    try {
      const params = new URLSearchParams();
      if (bizTypeFilter) params.set("type", bizTypeFilter);
      if (bizStatusView) params.set("status", bizStatusView);
      if (bizSearch.trim()) params.set("q", bizSearch.trim());
      const d = await api.get(`/v1/admin/businesses?${params.toString()}`);
      setBizList(d.items ?? []);
    } catch { setBizList([]); }
  }, [bizTypeFilter, bizSearch, bizStatusView]);

  useEffect(() => { void loadBiz(); }, [loadBiz]);

  useEffect(() => {
    void loadOrders().catch(() => undefined);
  }, [loadOrders]);

  const loadSettlements = useCallback(async () => {
    setSettlementsLoading(true);
    setSettlementsError(null);
    try {
      setSettlements(await fetchAdminSettlements(settlementsDays));
    } catch (e) {
      setSettlementsError(friendlyError(e instanceof Error ? e.message : "load_failed"));
    } finally {
      setSettlementsLoading(false);
    }
  }, [settlementsDays]);

  useEffect(() => {
    void loadSettlements();
  }, [loadSettlements]);

  async function act(id: string, run: () => Promise<unknown>, successText?: string) {
    setBusyId(id);
    setError(null);
    setSuccess(null);
    try {
      await run();
      if (successText) setSuccess(successText);
      await loadAll();
    } catch (e) {
      setError(friendlyError(e instanceof Error ? e.message : "action_failed"));
    } finally {
      setBusyId(null);
    }
  }

  const dayBuckets = Array.from({ length: 7 }, (_, i) => {
    const d = new Date();
    d.setHours(0, 0, 0, 0);
    d.setDate(d.getDate() - (6 - i));
    return d.getTime();
  });
  const dayCounts = dayBuckets.map((start) =>
    orders.filter((o) => {
      const d = new Date(o.placedAt);
      d.setHours(0, 0, 0, 0);
      return d.getTime() === start;
    }).length,
  );
  const maxDay = Math.max(1, ...dayCounts);
  const statusCounts: Array<[string, number]> = Object.entries(
    orders.reduce<Record<string, number>>((acc, o) => {
      const key = String(o.status);
      acc[key] = (acc[key] ?? 0) + 1;
      return acc;
    }, {}),
  );

  const draftObj: AnyRow = (() => {
    try { return draftText ? JSON.parse(draftText) : null; } catch { return null; }
  })();
  const previewCfg: AnyRow = rcPreviewSource === "draft" ? draftObj : rcData?.current?.config;
  const previewEntries: AnyRow[] = previewCfg ? previewApplied(previewCfg) : [];
  const previewTheme: AnyRow = previewCfg?.theme ?? {};

  function updateDraft(mutator: (cfg: AnyRow) => void) {
    if (!draftObj) { setError("Draft JSON is not valid yet."); return; }
    const next = JSON.parse(JSON.stringify(draftObj));
    mutator(next);
    setDraftText(JSON.stringify(next, null, 2));
  }

  function setCardField(idx: number, key: string, val: unknown) {
    updateDraft((cfg) => {
      const target = cfg.homepage.sections[idx];
      target.card = { ...(target.card ?? {}), [key]: val };
    });
  }

  function toLocalInput(ms: unknown): string {
    if (typeof ms !== "number" || !Number.isFinite(ms)) return "";
    const d = new Date(ms);
    const pad = (n: number) => String(n).padStart(2, "0");
    return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}`;
  }

  function fromLocalInput(v: string): number | null {
    if (!v) return null;
    const ms = Date.parse(v);
    return Number.isNaN(ms) ? null : ms;
  }

  async function uploadAnnouncementImage(file: File): Promise<string> {
    const token = localStorage.getItem("fb_access");
    const form = new FormData();
    form.append("image", file);
    const res = await fetch(`${API_BASE}/v1/admin/images`, {
      method: "POST",
      headers: token ? { Authorization: `Bearer ${token}` } : {},
      body: form,
    });
    const data = (await res.json().catch(() => ({}))) as AnyRow;
    if (!res.ok) throw new Error(typeof data.error === "string" ? data.error : "upload_failed");
    return String(data.url ?? "");
  }

  function rcImage(url: string | null | undefined): string | null {
    if (!url) return null;
    return url.startsWith("http") ? url : API_BASE + url;
  }

  // Mirror of Android applyRemoteConfig for the live preview.
  function previewApplied(cfg: AnyRow): AnyRow[] {
    if (!cfg) return [];
    if (cfg.features?.new_homepage === false) return rcDiscovery.map((disc) => ({ cfg: null, disc }));
    const feats: AnyRow = cfg.features ?? {};
    const gated = (d: AnyRow) =>
      (d.key === "featured_restaurants" && feats.featured_restaurants === false) ||
      (d.key === "featured_products" && feats.featured_products === false) ||
      (d.key === "promotional_collections" && feats.promotions === false) ||
      (d.type === "collection" && feats.time_collections === false);
    const matches = (c: AnyRow, d: AnyRow) =>
      c.id === "nearby" ? d.key === "restaurants_nearby"
      : c.id === "promotions" ? d.key === "promotional_collections"
      : c.id === "collections" ? d.type === "collection"
      : c.id === "featured_food" || c.id === "featured_products" ? d.key === "featured_products"
      : c.id === "fast" ? d.key === "fast_delivery"
      : d.key === c.id;
    const out: AnyRow[] = [];
    const used = new Set<string>();
    for (const c of cfg.homepage?.sections ?? []) {
      if (c.id === "categories") { if (c.visible !== false) out.push({ cfg: c, disc: null, categories: true }); continue; }
      if (c.visible === false) continue;
      for (const d of rcDiscovery) {
        if (used.has(d.key) || gated(d)) continue;
        if (matches(c, d)) { out.push({ cfg: c, disc: d }); used.add(d.key); }
      }
    }
    for (const d of rcDiscovery) if (!used.has(d.key) && !gated(d)) out.push({ cfg: null, disc: d });
    return out;
  }

  function parseDraftOrFail(): AnyRow | null {
    try { return JSON.parse(draftText); }
    catch { setError("Draft is not valid JSON — fix it before saving."); return null; }
  }

  return (
    <div>
      {error && <p className="error">{error}</p>}
      <OrderRoutingSettings />
      <SupportManagement />
      {success && <p className="success">{success}</p>}

      {stats && (
        <div className="stat-grid">
          <div className="stat-card">
            <div className="stat-icon"><PackageIcon size={21} /></div>
            <div><div className="stat-value">{stats.ordersToday}</div><div className="stat-label">Orders (24h)</div></div>
          </div>
          <div className="stat-card">
            <div className="stat-icon blue"><ClockIcon size={21} /></div>
            <div><div className="stat-value">{stats.activeOrders}</div><div className="stat-label">Active orders</div></div>
          </div>
          <div className="stat-card">
            <div className="stat-icon amber"><ShieldIcon size={21} /></div>
            <div><div className="stat-value">{stats.pendingClaims}</div><div className="stat-label">Payments to verify</div></div>
          </div>
          <div className="stat-card">
            <div className="stat-icon teal"><BikeIcon size={21} /></div>
            <div><div className="stat-value">{stats.ridersOnline}</div><div className="stat-label">Riders online</div></div>
          </div>
          <div className="stat-card">
            <div className="stat-icon green"><BanknoteIcon size={21} /></div>
            <div><div className="stat-value">{formatTaka(stats.paidRevenuePoisha)}</div><div className="stat-label">Paid revenue</div></div>
          </div>
          <div className="stat-card">
            <div className="stat-icon amber"><BanknoteIcon size={21} /></div>
            <div><div className="stat-value">{formatTaka(stats.codDuePoisha)}</div><div className="stat-label">COD outstanding</div></div>
          </div>
        </div>
      )}

      <div className="card">
        <h3>Orders Overview</h3>
        <p className="muted">Last 7 days from recent orders · status distribution</p>
        <div style={{ display: "flex", gap: 24, flexWrap: "wrap", alignItems: "flex-end", marginTop: 14 }}>
          <div style={{ display: "flex", alignItems: "flex-end", gap: 10, flex: "1 1 320px", height: 120, borderBottom: "1px solid var(--border)", paddingBottom: 0 }}>
            {dayCounts.map((count, i) => (
              <div key={dayBuckets[i]} style={{ flex: 1, textAlign: "center" }}>
                <div style={{ fontSize: 12, fontWeight: 700, color: "var(--muted)" }}>{count}</div>
                <div
                  style={{
                    height: `${Math.max(4, Math.round((count / maxDay) * 78))}px`,
                    background: "linear-gradient(180deg,#F4D58D,#C79A45)",
                    borderRadius: "8px 8px 0 0",
                    marginTop: 4,
                  }}
                />
                <div style={{ fontSize: 11, color: "var(--muted)", marginTop: 5 }}>
                  {new Date(dayBuckets[i]).getDate()}/{new Date(dayBuckets[i]).getMonth() + 1}
                </div>
              </div>
            ))}
          </div>
          <div style={{ minWidth: 190, flex: "0 1 240px" }}>
            {statusCounts.length === 0 && <p className="muted">No recent orders yet.</p>}
            {statusCounts
              .slice()
              .sort((a, b) => b[1] - a[1])
              .map(([status, count]) => (
                <div key={status} style={{ display: "flex", justifyContent: "space-between", padding: "5px 0", borderBottom: "1px solid var(--border)" }}>
                  <span style={{ textTransform: "capitalize" }}>{status.replace(/_/g, " ")}</span>
                  <strong>{count}</strong>
                </div>
              ))}
          </div>
        </div>
      </div>

      <div className="card">
        <div className="row" style={{ justifyContent: "space-between" }}>
          <h3 style={{ margin: 0 }}>Settlements &amp; COD</h3>
          <div className="row">
            {([7, 30, "all"] as Array<number | "all">).map((value) => (
              <button
                key={value}
                className="secondary small"
                disabled={settlementsDays === value}
                aria-pressed={settlementsDays === value}
                onClick={() => setSettlementsDays(value)}
              >
                {value === "all" ? "All" : `${value}d`}
              </button>
            ))}
          </div>
        </div>
        <p className="muted">
          Read-only reconciliation over the selected window ({settlementsDays === "all" ? "all time" : `last ${settlementsDays} days`}).
          Multi-store orders count once as platform deliveries. GMV and delivery fees cover delivered orders only;
          External prepaid gross includes verified bKash/Nagad claims (including terminal orders); completed Wallet refunds and outstanding refund due are shown separately, and net retained is gross minus both. Wallet tender is internal spend, not new cash receipt. COD due is cash still outstanding.
          {settlements ? <> Generated {formatTime(settlements.generatedAt)}.</> : null}
        </p>
        {settlementsLoading && <p className="muted">Loading settlements…</p>}
        {settlementsError && <p className="error">{settlementsError}</p>}
        {!settlementsLoading && !settlementsError && !settlements && <p className="muted">No settlement data loaded yet.</p>}
        {settlements && (
          <>
            <div className="table-scroll"><table>
              <thead>
                <tr>
                  <th>Delivery model</th>
                  <th>Orders</th>
                  <th>Delivered</th>
                  <th>GMV (delivered)</th>
                  <th>Delivery fees (delivered)</th>
                  <th>External prepaid gross</th>
                  <th>Refund credited</th>
                  <th>Refund due</th>
                  <th>Prepaid net retained</th>
                  <th>Wallet paid</th>
                  <th>Wallet reversed</th>
                  <th>COD collected</th>
                  <th>COD due</th>
                </tr>
              </thead>
              <tbody>
                {([["platform", settlements.byDeliveryModel.platform], ["restaurant", settlements.byDeliveryModel.restaurant]] as const).map(([label, m]) => (
                  <tr key={label}>
                    <td><strong style={{ textTransform: "capitalize" }}>{label}</strong></td>
                    <td>{m.orderCount}</td>
                    <td>{m.deliveredCount}</td>
                    <td>{formatTaka(m.gmvPoisha)}</td>
                    <td>{formatTaka(m.deliveryFeePoisha)}</td>
                    <td>{formatTaka(m.prepaidPaidPoisha)}</td>
                    <td>{formatTaka(m.prepaidRefundedPoisha)}</td>
                    <td>{formatTaka(m.refundDuePoisha)}</td>
                    <td>{formatTaka(m.prepaidNetRetainedPoisha)}</td>
                    <td>{formatTaka(m.walletPaidPoisha)}</td>
                    <td>{formatTaka(m.walletReversedPoisha)}</td>
                    <td>{formatTaka(m.codCollectedPoisha)}</td>
                    <td>{formatTaka(m.codDuePoisha)}</td>
                  </tr>
                ))}
              </tbody>
            </table></div>

            <h4 style={{ margin: "16px 0 8px" }}>Rider COD Reconciliation</h4>
            <div className="table-scroll"><table>
              <thead>
                <tr>
                  <th>Rider</th>
                  <th>Phone</th>
                  <th>Delivered COD orders</th>
                  <th>COD collected</th>
                  <th>Active COD orders</th>
                  <th>COD due</th>
                </tr>
              </thead>
              <tbody>
                {(settlements.riderCod ?? []).map((r) => (
                  <tr key={r.riderId}>
                    <td><strong>{r.riderName ?? r.riderId}</strong></td>
                    <td>{r.phone ?? "—"}</td>
                    <td>{r.deliveredCodOrders}</td>
                    <td>{formatTaka(r.codCollectedPoisha)}</td>
                    <td>{r.activeCodOrders}</td>
                    <td>{formatTaka(r.codDuePoisha)}</td>
                  </tr>
                ))}
              </tbody>
            </table></div>
            {(settlements.riderCod ?? []).length === 0 && <p className="muted">No rider COD activity in this period.</p>}
          </>
        )}
      </div>

      <div className="card">
        <h3>Payment verification queue (bKash / Nagad)</h3>
        <p className="muted">
          Verify each TrxID against the wallet statement, then tap Verify — the restaurant can then accept the order.
        </p>
        {claims.length === 0 && <p className="muted">Nothing waiting. 🎉</p>}
        {claims.map((claim) => (
          <div key={claim.id} style={{ borderTop: "1px solid var(--border)", padding: "10px 0" }}>
            <div className="row" style={{ justifyContent: "space-between" }}>
              <strong>
                {claim.orderCode} • {claim.method.toUpperCase()} • {formatTaka(claim.amountPoisha)}
              </strong>
              <span className="muted">{formatTime(claim.createdAt)}</span>
              {claim.slaOverdue && <span className="pill s-cancelled">Overdue {claim.ageMinutes}m</span>}
              {claim.duplicateTrx && <span className="pill s-cancelled">Duplicate TrxID</span>}
            </div>
            <p>
              TrxID: <code>{claim.trxId}</code> • From: {claim.senderNumber} • Customer: {claim.customerEmail} •{" "}
              {claim.restaurantName}
            </p>
            <div className="row">
              <button
                disabled={busyId === claim.id}
                onClick={() => void act(claim.id, () => api.post(`/v1/admin/payment-claims/${claim.id}/verify`, {}), "Payment verified.")}
              >
                Verify payment
              </button>
              <button
                className="danger"
                disabled={busyId === claim.id}
                onClick={() => {
                  const reason = window.prompt("Reject reason (shown to operations log)");
                  if (reason != null) {
                    void act(claim.id, () => api.post(`/v1/admin/payment-claims/${claim.id}/reject`, { reason: reason || "Could not verify" }), "Claim rejected; customer can re-submit.");
                  }
                }}
              >
                Reject
              </button>
            </div>
          </div>
        ))}
        {refundClaims.length > 0 && (
          <div style={{ marginTop: 14 }}>
            <h4 style={{ margin: "8px 0 4px" }}>Refunds due (multi-store overpayment)</h4>
            <p className="muted">
              A vendor left a prepaid multi-store order after payment was verified, so the customer paid more than the adjusted total. The delta is credited to the customer's FoodBuzz Wallet when you complete the refund.
            </p>
            {refundClaims.map((claim) => (
              <div key={claim.id} style={{ borderTop: "1px solid var(--border)", padding: "10px 0" }}>
                <div className="row" style={{ justifyContent: "space-between" }}>
                  <strong>
                    {claim.orderCode} • paid {formatTaka(claim.amountPoisha)} • adjusted total {formatTaka(claim.parentTotalPoisha ?? 0)} • refund {formatTaka(Math.max(0, (claim.amountPoisha ?? 0) - (claim.parentTotalPoisha ?? 0)))}
                  </strong>
                </div>
                <div className="row">
                  <button
                    className="secondary small"
                    disabled={busyId === claim.id}
                    onClick={() => { if (window.confirm("Credit the refund delta to the customer's wallet?")) void act(claim.id, async () => { await api.post(`/v1/admin/orders/${claim.parentOrderId}/refund-complete`, { note: "credited to wallet" }); await loadAll(); }, "Refund credited to wallet."); }}
                  >
                    Credit wallet refund
                  </button>
                </div>
              </div>
            ))}
          </div>
        )}
      </div>

      <div className="card">
        <div className="row" style={{ justifyContent: "space-between" }}>
          <h3 style={{ margin: 0 }}>Orders & dispatch</h3>
          <label className="field">
            Status filter
            <select value={statusFilter} onChange={(e) => setStatusFilter(e.target.value)}>
              <option value="">All</option>
              <option value="placed">Placed</option>
              <option value="accepted">Accepted</option>
              <option value="preparing">Preparing</option>
              <option value="ready">Ready</option>
              <option value="picked_up">Picked up</option>
              <option value="on_the_way">On the way</option>
              <option value="delivered">Delivered</option>
              <option value="cancelled">Cancelled</option>
            </select>
          </label>
        </div>
        <div className="table-scroll"><table>
          <thead>
            <tr>
              <th>Order</th>
              <th>Restaurant / customer</th>
              <th>Status</th>
              <th>Payment</th>
              <th>Delivery</th>
              <th>Total</th>
              <th>Actions</th>
            </tr>
          </thead>
          <tbody>
            {orders.map((order) => (
              <tr key={order.id}>
                <td>
                  <strong>{order.orderCode}</strong>
                  <div className="muted">{formatTime(order.placedAt)}</div>
                </td>
                <td>
                  {order.restaurantName}
                  <div className="muted">{order.customerPhone ?? ""}</div>
                </td>
                <td>
                  <StatusPill status={order.status} />
                  {order.routing?.intervention_at && !order.routing?.resolved_at ? <div className="error" style={{fontSize:12,marginTop:5}}>Admin intervention required</div> : order.routing?.admin_alert_sent_at && !order.routing?.resolved_at ? <div style={{fontSize:12,color:"#B7791F",marginTop:5}}>Restaurant response overdue</div> : null}
                </td>
                <td>
                  {order.paymentMethod.toUpperCase()} • {order.paymentStatus}
                </td>
                <td>
                  {order.deliveryType}
                  {order.riderId ? " • rider assigned" : order.restaurantRiderName ? ` • ${order.restaurantRiderName}` : ""}
                  {order.scheduledAt ? <div className="muted">Scheduled {formatTime(order.scheduledAt)}</div> : null}
                </td>
                <td>{formatTaka(order.totalPoisha)}</td>
                <td>
                  <div className="row">
                    {order.routing && !order.routing.resolved_at && order.status === "placed" && <button className="small secondary" disabled={busyId===order.id} onClick={()=>void act(order.id,()=>api.post(`/v1/admin/orders/${order.id}/routing/remind`,{}),"Restaurant reminder sent.")}>Remind restaurant</button>}
                    {order.routing?.intervention_at && !order.routing?.resolved_at && <button className="small" disabled={busyId===order.id} onClick={()=>void act(order.id,()=>api.post(`/v1/admin/orders/${order.id}/routing/resolve`,{note:"Reviewed by admin"}),"Intervention marked resolved.")}>Resolve alert</button>}
                    {order.deliveryType === "platform" &&
                      ["accepted", "preparing", "ready"].includes(order.status) &&
                      !order.riderId && (
                        <button
                          className="small"
                          disabled={busyId === order.id}
                          onClick={() => void act(order.id, () => api.post(`/v1/admin/orders/${order.id}/auto-dispatch`, {}), "Nearest rider assigned.")}
                        >
                          Auto-dispatch
                        </button>
                      )}
                    {!["delivered", "cancelled", "rejected"].includes(order.status) && (
                      <>
                        <button
                          className="small secondary"
                          disabled={busyId === order.id}
                          onClick={() => {
                            if (window.confirm(`Reset the delivery code for ${order.orderCode}? The customer will see the new code in their order details.`)) {
                              void act(order.id, async () => {
                                const data = await api.post(`/v1/admin/orders/${order.id}/delivery-otp/reset`, {});
                                window.alert(`New delivery code for ${order.orderCode}: ${data.deliveryOtp}`);
                              }, "Delivery code reset.");
                            }
                          }}
                        >
                          Reset delivery code
                        </button>
                        <button
                          className="danger small"
                          disabled={busyId === order.id}
                          onClick={() => {
                            if (window.confirm(`Cancel order ${order.orderCode}?`)) {
                              void act(order.id, () => api.post(`/v1/admin/orders/${order.id}/cancel`, {}), "Order cancelled.");
                            }
                          }}
                        >
                          Cancel
                        </button>
                      </>
                    )}
                  </div>
                </td>
              </tr>
            ))}
          </tbody>
        </table></div>
        {orders.length === 0 && <p className="muted">No orders match.</p>}
      </div>

      <div className="card">
        <h3>Riders</h3>
        <div className="table-scroll"><table>
          <thead>
            <tr>
              <th>Rider</th>
              <th>Vehicle</th>
              <th>Status</th>
              <th>Last location</th>
              <th>Actions</th>
            </tr>
          </thead>
          <tbody>
            {riders.map((rider) => (
              <tr key={rider.id}>
                <td>
                  <strong>{rider.name ?? rider.email}</strong>
                  <div className="muted">
                    {rider.email} • {rider.phone ?? ""}
                  </div>
                </td>
                <td>
                  {rider.vehicleType ?? "—"}
                  <div className="muted">{rider.vehicleNumber ?? ""}</div>
                </td>
                <td>
                  <span className={`pill ${rider.isOnline ? "s-delivered" : "neutral"}`}>
                    {rider.isOnline ? "Online" : "Offline"}
                  </span>{" "}
                  <span className={`pill ${rider.isVerified ? "s-delivered" : "s-pending_verification"}`}>
                    {rider.isVerified ? "Verified" : "Unverified"}
                  </span>{" "}
                  {!rider.isActive && <span className="pill s-cancelled">Inactive</span>}
                </td>
                <td className="muted">
                  {rider.currentLat != null && rider.currentLng != null
                    ? `${Number(rider.currentLat).toFixed(4)}, ${Number(rider.currentLng).toFixed(4)}`
                    : "—"}
                  {rider.lastSeenAt ? <div>{formatTime(rider.lastSeenAt)}</div> : null}
                </td>
                <td>
                  <div className="row">
                    <button
                      className="secondary small"
                      onClick={() =>
                        void act(rider.id, () => api.patch(`/v1/admin/riders/${rider.id}`, { isVerified: !rider.isVerified }))
                      }
                    >
                      {rider.isVerified ? "Unverify" : "Verify"}
                    </button>
                    <button
                      className="secondary small"
                      onClick={() =>
                        void act(rider.id, () => api.patch(`/v1/admin/riders/${rider.id}`, { isActive: !rider.isActive }))
                      }
                    >
                      {rider.isActive ? "Deactivate" : "Activate"}
                    </button>
                  </div>
                </td>
              </tr>
            ))}
          </tbody>
        </table></div>
        {riders.length === 0 && <p className="muted">No riders registered yet.</p>}
      </div>

      <div className="card">
        <h3>Customers</h3>
        <div className="row" style={{ marginBottom: 10 }}>
          <input
            value={customerQuery}
            onChange={(e) => setCustomerQuery(e.target.value)}
            placeholder="Search by name, email or phone"
            style={{ flex: 1, minWidth: 200 }}
          />
          <button
            className="secondary small"
            onClick={() =>
              void (async () => {
                try {
                  const u = await api.get(
                    `/v1/admin/users${customerQuery ? `?q=${encodeURIComponent(customerQuery)}` : ""}`,
                  );
                  setUsers(u.items ?? []);
                } catch (e) {
                  setError(friendlyError(e instanceof Error ? e.message : "load_failed"));
                }
              })()
            }
          >
            Search
          </button>
        </div>
        <div className="table-scroll">
          <div className="table-scroll"><table>
            <thead>
              <tr>
                <th>Customer</th>
                <th>Phone</th>
                <th>Role</th>
                <th>Email</th>
                <th>Status</th>
                <th>Joined</th>
              </tr>
            </thead>
            <tbody>
              {users.map((u) => (
                <tr key={u.id}>
                  <td>
                    <strong>{u.name ?? u.email}</strong>
                    <div className="muted">{u.email}</div>
                  </td>
                  <td>{u.phone ?? "—"}</td>
                  <td>{u.role}</td>
                  <td>{u.emailVerified ? <span className="pill s-delivered">Verified</span> : <span className="pill neutral">Not verified</span>}</td>
                  <td>{u.isActive ? <span className="pill s-delivered">Active</span> : <span className="pill s-cancelled">Inactive</span>}</td>
                  <td>{formatTime(u.createdAt)}</td>
                </tr>
              ))}
            </tbody>
          </table></div>
        </div>
        {users.length === 0 && <p className="muted">No customers found.</p>}
      </div>

      <WalletFunding />

      <div className="card">
        <h3>Customer Wallets</h3>
        <p className="muted" style={{ marginTop: 0 }}>
          Search by name, email, phone or user ID. Balances come from the immutable wallet ledger; corrections are new adjustment entries with a mandatory reason — balances are never edited directly.
        </p>
        <div className="row" style={{ marginBottom: 10 }}>
          <input
            value={walletQuery}
            onChange={(e) => setWalletQuery(e.target.value)}
            placeholder="Customer name, email, phone or user ID"
            style={{ flex: 1, minWidth: 220 }}
          />
          <button
            className="secondary small"
            disabled={walletBusy}
            onClick={() =>
              void (async () => {
                setWalletBusy(true);
                setError(null);
                try {
                  let userId = walletQuery.trim();
                  if (!/^[0-9a-f-]{36}$/i.test(userId)) {
                    const u = await api.get(`/v1/admin/users${userId ? `?q=${encodeURIComponent(userId)}` : ""}`);
                    const first = (u.items ?? [])[0];
                    if (!first) { setError("No customer found for that search."); setWalletBusy(false); return; }
                    userId = first.id;
                  }
                  const w = await api.get(`/v1/admin/wallet/${userId}`);
                  setWalletData(w);
                } catch (e) {
                  setError(friendlyError(e instanceof Error ? e.message : "load_failed"));
                } finally {
                  setWalletBusy(false);
                }
              })()
            }
          >
            Load wallet
          </button>
        </div>
        {walletData && (
          <div>
            <p style={{ margin: "4px 0" }}>
              <strong>{walletData.user?.email}</strong> ({walletData.user?.role}) — available{" "}
              <strong>{formatTaka(walletData.availablePoisha ?? 0)}</strong>
              {walletData.reservedPoisha > 0 && <> · reserved {formatTaka(walletData.reservedPoisha)}</>}
            </p>
            <div className="table-scroll"><table>
              <thead><tr><th>Type</th><th>Amount</th><th>Status</th><th>Order</th><th>When</th></tr></thead>
              <tbody>
                {(walletData.transactions ?? []).map((t: AnyRow) => (
                  <tr key={t.id}>
                    <td>{t.kind}</td>
                    <td>{t.amountPoisha >= 0 ? "+" : "−"}{formatTaka(Math.abs(t.amountPoisha))}</td>
                    <td><span className="pill neutral">{t.status}</span></td>
                    <td>{t.orderCode ?? (t.parentOrderId ? "multi-store" : "—")}</td>
                    <td>{formatTime(t.createdAt)}</td>
                  </tr>
                ))}
              </tbody>
            </table></div>
            {(walletData.transactions ?? []).length === 0 && <p className="muted">No wallet activity yet.</p>}
            <div className="row" style={{ marginTop: 12, flexWrap: "wrap" }}>
              <select value={adjSign} onChange={(e) => setAdjSign(e.target.value as "credit" | "debit")}>
                <option value="credit">Credit</option>
                <option value="debit">Debit</option>
              </select>
              <input
                value={adjAmount}
                onChange={(e) => setAdjAmount(e.target.value)}
                placeholder="Amount (৳)"
                inputMode="decimal"
                style={{ width: 130 }}
              />
              <input
                value={adjReason}
                onChange={(e) => setAdjReason(e.target.value)}
                placeholder="Reason (required)"
                style={{ flex: 1, minWidth: 200 }}
              />
              <button
                className="secondary small"
                disabled={walletBusy}
                onClick={() =>
                  void (async () => {
                    const taka = Number.parseFloat(adjAmount);
                    if (!Number.isFinite(taka) || taka <= 0 || adjReason.trim().length < 3) {
                      setError("Enter a positive amount and a reason (at least 3 characters).");
                      return;
                    }
                    setWalletBusy(true);
                    setError(null);
                    try {
                      const amountPoisha = Math.round(taka * 100) * (adjSign === "credit" ? 1 : -1);
                      await api.post(`/v1/admin/wallet/${walletData.user.id}/adjustments`, {
                        amountPoisha,
                        reason: adjReason.trim(),
                        idempotencyKey: crypto.randomUUID(),
                      });
                      setSuccess("Wallet adjustment applied.");
                      setAdjAmount("");
                      setAdjReason("");
                      const w = await api.get(`/v1/admin/wallet/${walletData.user.id}`);
                      setWalletData(w);
                    } catch (e) {
                      setError(friendlyError(e instanceof Error ? e.message : "adjustment_failed"));
                    } finally {
                      setWalletBusy(false);
                    }
                  })()
                }
              >
                Apply adjustment
              </button>
            </div>
          </div>
        )}
      </div>

      <div className="card">
        <h3>Membership plans (FoodBuzz Plus / Pro)</h3>
        <p className="muted">
          Benefit configuration is server-owned: checkout recomputes every discount from these
          values. Money fields are in taka; percentages are whole numbers (5 = 5%).
          Merchant participation for item discounts is toggled per restaurant below (“Member discount”).
        </p>
        <div className="row" style={{ flexWrap: "wrap" }}>
          <button
            className="secondary small"
            disabled={membershipBusy}
            onClick={() =>
              void (async () => {
                setMembershipBusy(true);
                setError(null);
                try {
                  const res = (await api.get("/v1/admin/subscription-plans")) as AnyRow;
                  const items: AnyRow[] = res.items ?? [];
                  setMembershipPlans(items);
                  const drafts: Record<string, Record<string, string>> = {};
                  const bools: Record<string, Record<string, boolean>> = {};
                  for (const plan of items) {
                    const b = plan.benefits ?? {};
                    drafts[plan.id] = {
                      pricePoisha: String((plan.pricePoisha ?? 0) / 100),
                      durationDays: String(plan.durationDays ?? 30),
                      earnMultiplierX100: String(plan.earnMultiplierX100 ?? 100),
                      restaurantDiscountPct: String(b.restaurantDiscountPct ?? 0),
                      restaurantDiscountCapPoisha: String((b.restaurantDiscountCapPoisha ?? 0) / 100),
                      restaurantMinOrderPoisha: String((b.restaurantMinOrderPoisha ?? 0) / 100),
                      groceryDiscountPct: String(b.groceryDiscountPct ?? 0),
                      groceryDiscountCapPoisha: String((b.groceryDiscountCapPoisha ?? 0) / 100),
                      deliveryDiscountCount: String(b.deliveryDiscountCount ?? 0),
                      deliveryDiscountCapPoisha: String((b.deliveryDiscountCapPoisha ?? 0) / 100),
                      monthlyVoucherCount: String(b.monthlyVoucherCount ?? 0),
                      voucherValuePoisha: String((b.voucherValuePoisha ?? 0) / 100),
                      voucherMinOrderPoisha: String((b.voucherMinOrderPoisha ?? 0) / 100),
                      birthdayRewardPoints: String(b.birthdayRewardPoints ?? 0),
                    };
                    bools[plan.id] = {
                      prioritySupport: b.prioritySupport === true,
                      memberDealsEnabled: b.memberDealsEnabled === true,
                      earlyAccessEnabled: b.earlyAccessEnabled === true,
                      freeDeliveryWaived: plan.freeDeliveryWaived === true,
                      isActive: plan.isActive !== false,
                    };
                  }
                  setMembershipDrafts(drafts);
                  setMembershipBools(bools);
                } catch (e) {
                  setError(friendlyError(e instanceof Error ? e.message : "load_failed"));
                } finally {
                  setMembershipBusy(false);
                }
              })()
            }
          >
            Load membership plans
          </button>
          <button
            className="secondary small"
            disabled={membershipBusy}
            onClick={() =>
              void (async () => {
                setMembershipBusy(true);
                setError(null);
                try {
                  const res = (await api.get("/v1/admin/membership/usage?limit=100")) as AnyRow;
                  setMembershipUsage(res.items ?? []);
                } catch (e) {
                  setError(friendlyError(e instanceof Error ? e.message : "load_failed"));
                } finally {
                  setMembershipBusy(false);
                }
              })()
            }
          >
            Load benefit usage
          </button>
        </div>
        {membershipPlans.map((plan: AnyRow) => {
          const draft = membershipDrafts[plan.id] ?? {};
          const bools = membershipBools[plan.id] ?? {};
          const moneyFields = new Set([
            "pricePoisha", "restaurantDiscountCapPoisha", "restaurantMinOrderPoisha",
            "groceryDiscountCapPoisha", "deliveryDiscountCapPoisha", "voucherValuePoisha", "voucherMinOrderPoisha",
          ]);
          const fields: Array<[string, string]> = [
            ["pricePoisha", "Price (৳)"],
            ["durationDays", "Duration (days)"],
            ["earnMultiplierX100", "Earn multiplier ×100"],
            ["restaurantDiscountPct", "Restaurant discount %"],
            ["restaurantDiscountCapPoisha", "Restaurant cap (৳)"],
            ["restaurantMinOrderPoisha", "Restaurant min order (৳)"],
            ["groceryDiscountPct", "Grocery discount %"],
            ["groceryDiscountCapPoisha", "Grocery cap (৳)"],
            ["deliveryDiscountCount", "Delivery discounts / period"],
            ["deliveryDiscountCapPoisha", "Delivery discount cap (৳)"],
            ["monthlyVoucherCount", "Vouchers / period"],
            ["voucherValuePoisha", "Voucher value (৳)"],
            ["voucherMinOrderPoisha", "Voucher min order (৳)"],
            ["birthdayRewardPoints", "Birthday reward (points)"],
          ];
          const boolFields: Array<[string, string]> = [
            ["prioritySupport", "Priority support"],
            ["memberDealsEnabled", "Member deals"],
            ["earlyAccessEnabled", "Early access"],
            ["freeDeliveryWaived", "Free delivery waived"],
            ["isActive", "Plan active"],
          ];
          return (
            <div key={plan.id} style={{ marginTop: 16, borderTop: "1px solid #eadfcf", paddingTop: 12 }}>
              <strong>{plan.name}</strong> <span className="muted">({plan.id})</span>
              <div style={{ display: "flex", flexWrap: "wrap", gap: 10, marginTop: 8 }}>
                {fields.map(([key, label]) => (
                  <label key={key} style={{ fontSize: 12, display: "flex", flexDirection: "column", gap: 4 }}>
                    {label}
                    <input
                      value={draft[key] ?? ""}
                      inputMode="decimal"
                      style={{ width: 130 }}
                      onChange={(e) =>
                        setMembershipDrafts((prev) => ({
                          ...prev,
                          [plan.id]: { ...(prev[plan.id] ?? {}), [key]: e.target.value },
                        }))
                      }
                    />
                  </label>
                ))}
              </div>
              <div style={{ display: "flex", flexWrap: "wrap", gap: 14, marginTop: 8 }}>
                {boolFields.map(([key, label]) => (
                  <label key={key} style={{ display: "flex", alignItems: "center", gap: 6, fontSize: 13 }}>
                    <input
                      type="checkbox"
                      checked={bools[key] === true}
                      onChange={(e) =>
                        setMembershipBools((prev) => ({
                          ...prev,
                          [plan.id]: { ...(prev[plan.id] ?? {}), [key]: e.target.checked },
                        }))
                      }
                    />
                    {label}
                  </label>
                ))}
              </div>
              <button
                className="secondary small"
                style={{ marginTop: 10 }}
                disabled={membershipBusy}
                onClick={() =>
                  void (async () => {
                    setMembershipBusy(true);
                    setError(null);
                    try {
                      const payload: Record<string, unknown> = {};
                      for (const [key] of fields) {
                        const raw = draft[key] ?? "";
                        const num = moneyFields.has(key) ? Math.round(Number.parseFloat(raw) * 100) : Number.parseInt(raw, 10);
                        if (!Number.isFinite(num)) throw new Error(`invalid_${key}`);
                        payload[key] = num;
                      }
                      for (const [key] of boolFields) payload[key] = bools[key] === true;
                      await api.patch(`/v1/admin/subscription-plans/${plan.id}`, payload);
                      setSuccess(`${plan.name} updated.`);
                    } catch (e) {
                      setError(friendlyError(e instanceof Error ? e.message : "save_failed"));
                    } finally {
                      setMembershipBusy(false);
                    }
                  })()
                }
              >
                Save {plan.name}
              </button>
            </div>
          );
        })}
        {membershipUsage.length > 0 && (
          <div style={{ marginTop: 16 }}>
            <strong>Recent benefit usage</strong>
            <div className="table-scroll"><table>
              <thead><tr><th>Kind</th><th>Customer</th><th>Plan</th><th>Discount</th><th>Points</th><th>Status</th><th>When</th></tr></thead>
              <tbody>
                {membershipUsage.map((u: AnyRow) => (
                  <tr key={u.id}>
                    <td>{u.kind}</td>
                    <td>{u.user_email ?? u.user_id}</td>
                    <td>{u.plan_id}</td>
                    <td>{formatTaka(u.discount_poisha ?? 0)}</td>
                    <td>{u.points ?? 0}</td>
                    <td><span className="pill neutral">{u.status}</span></td>
                    <td>{formatTime(u.created_at)}</td>
                  </tr>
                ))}
              </tbody>
            </table></div>
          </div>
        )}
      </div>

      <div className="card">
        <h3>Restaurants</h3>
        <div className="table-scroll"><table>
          <thead>
            <tr>
              <th>Restaurant</th>
              <th>Delivery</th>
              <th>Commission</th>
              <th>Open</th>
              <th>Actions</th>
            </tr>
          </thead>
          <tbody>
            {restaurants.map((r) => (
              <tr key={r.id}>
                <td>
                  <strong>{r.name}</strong>
                  <div className="muted">{r.ownerEmail ?? "No owner account"}</div>
                </td>
                <td>{r.deliveryMode}</td>
                <td>{r.commissionPercent}%</td>
                <td>{r.isOpen && r.isActive ? "Yes" : "No"}</td>
                <td>
                  <div className="row">
                    <button
                      className="secondary small"
                      onClick={() => {
                        const entered = window.prompt("Commission percent (0–50)", String(r.commissionPercent));
                        if (entered == null) return;
                        const value = parseFloat(entered);
                        if (Number.isNaN(value) || value < 0 || value > 50) {
                          setError("Commission must be between 0 and 50.");
                          return;
                        }
                        void act(r.id, () => api.patch(`/v1/admin/restaurants/${r.id}`, { commissionPercent: value }));
                      }}
                    >
                      Commission
                    </button>
                    <button
                      className="secondary small"
                      onClick={() => {
                        const entered = window.prompt("Restaurant name", r.name);
                        if (entered == null || !entered.trim()) return;
                        void act(r.id, () => api.patch(`/v1/admin/restaurants/${r.id}`, { name: entered.trim() }));
                      }}
                    >
                      Rename
                    </button>
                    <button
                      className="secondary small"
                      onClick={() => void act(r.id, () => api.patch(`/v1/admin/restaurants/${r.id}`, { deliveryMode: r.deliveryMode === "platform" ? "restaurant" : r.deliveryMode === "restaurant" ? "both" : "platform" }))}
                    >
                      Delivery: {r.deliveryMode}
                    </button>
                    <button
                      className="secondary small"
                      onClick={() => void act(r.id, () => api.patch(`/v1/admin/restaurants/${r.id}`, { isOpen: !r.isOpen }))}
                    >
                      {r.isOpen ? "Close" : "Open"}
                    </button>
                    <button
                      className="secondary small"
                      onClick={() => void act(r.id, () => api.patch(`/v1/admin/restaurants/${r.id}/member-discount`, { enabled: r.memberDiscountEnabled !== true }))}
                    >
                      Member discount: {r.memberDiscountEnabled ? "On" : "Off"}
                    </button>
                  </div>
                </td>
              </tr>
            ))}
          </tbody>
        </table></div>
      </div>

      <div className="card">
        <h3>Home Announcement</h3>
        <p className="muted">
          Homepage banner for the installed FoodBuzz app. Message, icon image, background
          color and schedule publish remotely (no APK). Text color, icon background color
          and native icon names are stored now and apply with the next approved app
          release — the installed app currently uses white text and the bell (or your
          uploaded icon image).
        </p>
        {!rcData && <p className="muted">Loading configuration…</p>}
        {rcData && (
          <>
            <label style={{ display: "flex", alignItems: "center", gap: 6 }}>
              <input
                type="checkbox"
                checked={draftObj?.homepage?.announcement?.visible === true}
                onChange={(e) => updateDraft((cfg) => { cfg.homepage.announcement = { ...(cfg.homepage.announcement ?? {}), visible: e.target.checked }; })}
              />
              Announce visible on homepage
            </label>

            <label style={{ display: "block", marginTop: 12, fontSize: 12 }}>
              Message ({String(draftObj?.homepage?.announcement?.message ?? "").length}/200)
              <input
                type="text"
                placeholder="e.g. Welcome to FoodBuzz"
                value={draftObj?.homepage?.announcement?.message ?? ""}
                onChange={(e) => updateDraft((cfg) => { cfg.homepage.announcement = { ...(cfg.homepage.announcement ?? {}), message: e.target.value.slice(0, 200) }; })}
                style={{ display: "block", width: "100%", maxWidth: 560, marginTop: 4 }}
              />
            </label>

            <div style={{ display: "flex", flexWrap: "wrap", gap: 14, alignItems: "end", marginTop: 12 }}>
              <label style={{ display: "flex", flexDirection: "column", gap: 4, fontSize: 12 }}>
                Background color
                <input
                  type="color"
                  value={String(draftObj?.theme?.announcement_color ?? "#780020").toLowerCase()}
                  onChange={(e) => updateDraft((cfg) => { cfg.theme = { ...(cfg.theme ?? {}), announcement_color: e.target.value }; })}
                />
              </label>
              <label style={{ display: "flex", flexDirection: "column", gap: 4, fontSize: 12 }}>
                Text color (next app release)
                <input
                  type="color"
                  value={String(draftObj?.homepage?.announcement?.textColor ?? "#FFFFFF").toLowerCase()}
                  onChange={(e) => updateDraft((cfg) => { cfg.homepage.announcement = { ...(cfg.homepage.announcement ?? {}), textColor: e.target.value }; })}
                />
              </label>
              <label style={{ display: "flex", flexDirection: "column", gap: 4, fontSize: 12 }}>
                Icon background (next app release)
                <input
                  type="color"
                  value={String(draftObj?.homepage?.announcement?.iconBgColor ?? "#FFFFFF").toLowerCase()}
                  onChange={(e) => updateDraft((cfg) => { cfg.homepage.announcement = { ...(cfg.homepage.announcement ?? {}), iconBgColor: e.target.value }; })}
                />
              </label>
              <label style={{ display: "flex", flexDirection: "column", gap: 4, fontSize: 12 }}>
                Icon (next app release; installed app shows uploaded image or bell)
                <select
                  value={draftObj?.homepage?.announcement?.icon ?? "bell"}
                  onChange={(e) => updateDraft((cfg) => { cfg.homepage.announcement = { ...(cfg.homepage.announcement ?? {}), icon: e.target.value }; })}
                >
                  <option value="bell">Bell</option>
                  <option value="star">Star</option>
                  <option value="tag">Tag</option>
                  <option value="gift">Gift</option>
                  <option value="clock">Clock</option>
                  <option value="percent">Percent</option>
                </select>
              </label>
            </div>

            <div style={{ display: "flex", flexWrap: "wrap", gap: 10, alignItems: "center", marginTop: 12 }}>
              <span style={{ fontSize: 12 }}>Icon image (optional — replaces bell in installed app):</span>
              {rcImage(draftObj?.homepage?.announcement?.imageUrl) && (
                <img src={rcImage(draftObj?.homepage?.announcement?.imageUrl) ?? ""} alt="" style={{ width: 36, height: 36, borderRadius: 10, objectFit: "cover" }} />
              )}
              <input
                type="file"
                accept="image/png,image/jpeg,image/webp"
                onChange={(e) => {
                  const file = e.target.files?.[0];
                  e.target.value = "";
                  if (!file) return;
                  void act("announce-image", async () => {
                    const url = await uploadAnnouncementImage(file);
                    updateDraft((cfg) => { cfg.homepage.announcement = { ...(cfg.homepage.announcement ?? {}), imageUrl: url }; });
                  }, "Icon image uploaded — Save draft or Publish to apply");
                }}
              />
              <input
                type="text"
                placeholder="…or paste image URL"
                value={draftObj?.homepage?.announcement?.imageUrl ?? ""}
                onChange={(e) => updateDraft((cfg) => { cfg.homepage.announcement = { ...(cfg.homepage.announcement ?? {}), imageUrl: e.target.value || null }; })}
                style={{ width: 260 }}
              />
              {draftObj?.homepage?.announcement?.imageUrl && (
                <button
                  className="secondary small"
                  onClick={() => updateDraft((cfg) => { cfg.homepage.announcement = { ...(cfg.homepage.announcement ?? {}), imageUrl: null }; })}
                >
                  Clear image (use bell)
                </button>
              )}
            </div>

            <div style={{ display: "flex", flexWrap: "wrap", gap: 14, marginTop: 12 }}>
              <label style={{ display: "flex", flexDirection: "column", gap: 4, fontSize: 12 }}>
                Start (optional)
                <input
                  type="datetime-local"
                  value={toLocalInput(draftObj?.homepage?.announcement?.startAt)}
                  onChange={(e) => updateDraft((cfg) => {
                    const v = fromLocalInput(e.target.value);
                    cfg.homepage.announcement = { ...(cfg.homepage.announcement ?? {}) };
                    if (v === null) delete cfg.homepage.announcement.startAt; else cfg.homepage.announcement.startAt = v;
                  })}
                />
              </label>
              <label style={{ display: "flex", flexDirection: "column", gap: 4, fontSize: 12 }}>
                Expiry (optional)
                <input
                  type="datetime-local"
                  value={toLocalInput(draftObj?.homepage?.announcement?.endAt)}
                  onChange={(e) => updateDraft((cfg) => {
                    const v = fromLocalInput(e.target.value);
                    cfg.homepage.announcement = { ...(cfg.homepage.announcement ?? {}) };
                    if (v === null) delete cfg.homepage.announcement.endAt; else cfg.homepage.announcement.endAt = v;
                  })}
                />
              </label>
            </div>
            <p className="muted">Times are interpreted in your browser’s timezone and enforced by the server — outside the window the app automatically hides the announcement. Leave empty for no schedule.</p>

            <div style={{ display: "flex", gap: 8, marginTop: 12, flexWrap: "wrap" }}>
              <button
                className="secondary small"
                disabled={busyId === "announce"}
                onClick={() => updateDraft((cfg) => {
                  const pub = rcData.current?.config;
                  cfg.homepage.announcement = JSON.parse(JSON.stringify(pub?.homepage?.announcement ?? { visible: false, message: "", imageUrl: null }));
                  cfg.theme = { ...(cfg.theme ?? {}), announcement_color: pub?.theme?.announcement_color ?? "#780020" };
                })}
              >
                Restore published announcement to draft
              </button>
              <button
                className="secondary small"
                disabled={busyId === "announce" || !draftObj}
                onClick={() => { const cfg = parseDraftOrFail(); if (cfg) void act("announce", async () => { await api.put("/v1/admin/config/draft", { config: cfg, note: "home announcement draft" }); await loadRemoteConfig(); }, "Announcement draft saved"); }}
              >
                Save draft
              </button>
              <button
                className="small"
                disabled={busyId === "announce" || !rcData.draft}
                onClick={() => void act("announce", async () => { await api.post("/v1/admin/config/publish", {}); await loadRemoteConfig(); }, "Published — installed apps pick it up on next refresh")}
              >
                Publish announcement
              </button>
            </div>
            <p className="muted" style={{ marginTop: 6 }}>
              Publishing applies the whole configuration draft. Use the live mobile preview
              in Remote Configuration below to check the result before publishing.
            </p>
          </>
        )}
      </div>

      <div className="card">
        <h3>Delivery Pricing</h3>
        <p className="muted">
          One shared backend pricing engine for Android + Web Admin. Amounts in BDT
          (stored as poisha). When the engine is OFF, single-vendor orders keep zone
          fees; multi-vendor orders always use this formula. Save the draft, then
          Publish to apply everywhere. Previous versions and rollback stay available
          in Remote Configuration history below.
        </p>
        {!rcData && <p className="muted">Loading configuration…</p>}
        {rcData && (() => {
          const dp: AnyRow = draftObj?.deliveryPricing ?? {};
          const feeVal = (key: string, fallback: number) => Number(dp[key] ?? fallback) / 100;
          const setFee = (key: string) => (e: React.ChangeEvent<HTMLInputElement>) => {
            const v = parseFloat(e.target.value);
            if (!Number.isFinite(v) || v < 0) return;
            updateDraft((cfg) => { cfg.deliveryPricing = { ...(cfg.deliveryPricing ?? {}), [key]: Math.round(v * 100) }; });
          };
          const feeField = (label: string, key: string, fallback: number) => (
            <label key={key} style={{ display: "block", fontSize: 12, flex: "1 1 200px" }}>
              {label}
              <input type="number" min="0" step="0.01" value={feeVal(key, fallback).toFixed(2)} onChange={setFee(key)} style={{ display: "block", width: "100%", marginTop: 4 }} />
            </label>
          );
          const previewFee = (() => {
            const base = Number(dp.baseFeePoisha ?? 3000), perKm = Number(dp.perKmPoisha ?? 1200);
            const rest = Number(dp.restaurantPickupFeePoisha ?? 0), mixed = Number(dp.mixedPickupFeePoisha ?? 0);
            const minF = Number(dp.minFeePoisha ?? 3000), maxF = dp.maxFeePoisha == null ? null : Number(dp.maxFeePoisha);
            let fee = base + Math.round(perKm * 5.4) + rest + mixed;
            fee = Math.max(minF, fee);
            if (maxF != null) fee = Math.min(maxF, fee);
            return fee;
          })();
          const maxInvalid = dp.maxFeePoisha != null && Number(dp.maxFeePoisha) < Number(dp.minFeePoisha ?? 3000);
          return (
            <>
              <label style={{ display: "flex", alignItems: "center", gap: 6 }}>
                <input
                  type="checkbox"
                  checked={dp.enabled === true}
                  onChange={(e) => updateDraft((cfg) => { cfg.deliveryPricing = { ...(cfg.deliveryPricing ?? {}), enabled: e.target.checked }; })}
                />
                Pricing engine enabled (off = legacy zone fees for single-vendor orders)
              </label>
              <div style={{ display: "flex", flexWrap: "wrap", gap: 14, alignItems: "end", marginTop: 12 }}>
                {feeField("Base delivery fee (৳)", "baseFeePoisha", 3000)}
                {feeField("Per-kilometre fee (৳)", "perKmPoisha", 1200)}
                {feeField("Extra restaurant pickup (৳)", "restaurantPickupFeePoisha", 0)}
                {feeField("Extra grocery pickup (৳)", "groceryPickupFeePoisha", 0)}
                {feeField("Mixed restaurant+grocery fee (৳)", "mixedPickupFeePoisha", 0)}
                {feeField("Minimum delivery fee (৳)", "minFeePoisha", 3000)}
                <label style={{ display: "block", fontSize: 12, flex: "1 1 200px" }}>
                  Maximum delivery fee (৳) — blank = no maximum
                  <input
                    type="number" min="0" step="0.01" placeholder="No maximum"
                    value={dp.maxFeePoisha == null ? "" : (Number(dp.maxFeePoisha) / 100).toFixed(2)}
                    onChange={(e) => { const raw = e.target.value.trim(); updateDraft((cfg) => { cfg.deliveryPricing = { ...(cfg.deliveryPricing ?? {}), maxFeePoisha: raw === "" ? null : Math.round(parseFloat(raw) * 100) }; }); }}
                    style={{ display: "block", width: "100%", marginTop: 4 }}
                  />
                </label>
              </div>
              {maxInvalid && <p style={{ color: "#B4232E", fontSize: 12, marginTop: 6 }}>Maximum fee cannot be below the minimum fee — the server will reject publishing until fixed.</p>}
              <div style={{ marginTop: 12, display: "flex", flexDirection: "column", gap: 6 }}>
                {([["multiVendorEnabled", "Multi-vendor checkout"], ["restaurantMultiPickupEnabled", "Multiple restaurant pickups"], ["groceryMultiPickupEnabled", "Multiple grocery pickups"], ["mixedOrdersEnabled", "Mixed restaurant + grocery orders"]] as Array<[string, string]>).map(([key, label]) => (
                  <label key={key} style={{ display: "flex", alignItems: "center", gap: 6 }}>
                    <input
                      type="checkbox"
                      checked={dp[key] !== false}
                      onChange={(e) => updateDraft((cfg) => { cfg.deliveryPricing = { ...(cfg.deliveryPricing ?? {}), [key]: e.target.checked }; })}
                    />
                    {label}
                  </label>
                ))}
              </div>
              <p className="muted" style={{ marginTop: 10 }}>
                Preview example (2 restaurants + 1 grocery shop, 5.4 km route): ৳{(previewFee / 100).toFixed(2)} — the backend calculates the real fee at checkout.
                Formula: base + per-km × route distance + extra pickup fees + mixed fee, clamped by min/max.
                Route distance is a straight-line estimate (×1.35 road factor), not road routing.
              </p>
              <div style={{ display: "flex", gap: 8, marginTop: 12, flexWrap: "wrap" }}>
                <button
                  className="secondary small"
                  disabled={busyId === "pricing" || !draftObj}
                  onClick={() => void act("pricing", async () => { const fresh = await api.get("/v1/admin/config"); const base: AnyRow = JSON.parse(JSON.stringify(fresh.draft?.config ?? fresh.current?.config ?? {})); base.deliveryPricing = JSON.parse(JSON.stringify(dp)); await api.put("/v1/admin/config/draft", { config: base, note: "delivery pricing draft" }); await loadRemoteConfig(); }, "Pricing draft saved")}
                >
                  Save draft
                </button>
                <button
                  className="small"
                  disabled={busyId === "pricing" || !rcData.draft}
                  onClick={() => void act("pricing", async () => { await api.post("/v1/admin/config/publish", {}); await loadRemoteConfig(); }, "Published — pricing applies at next checkout")}
                >
                  Publish pricing
                </button>
              </div>
            </>
          );
        })()}
      </div>

      <div className="card">
        <h3>Business Management</h3>
        <p className="muted">All partner businesses — restaurants and grocery shops. Type labels and statuses are live; business type changes and deletion are admin-only and audited.</p>
        <div style={{ display: "flex", gap: 8, flexWrap: "wrap", alignItems: "center", marginTop: 8 }}>
          {([["", "All"], ["restaurant", "Restaurants"], ["grocery", "Grocery Shops"]] as Array<[string, string]>).map(([v, label]) => (
            <button key={v} className="secondary small" disabled={bizTypeFilter === v} onClick={() => setBizTypeFilter(v)}>{label}</button>
          ))}
          <button className="secondary small" disabled={bizStatusView === "deleted"} onClick={() => setBizStatusView("deleted")}>Deleted businesses</button>
          {bizStatusView === "deleted" && (
            <button className="secondary small" onClick={() => setBizStatusView("")}>Back to active businesses</button>
          )}
          <input type="text" placeholder="Search name, slug, address…" value={bizSearch} onChange={(e) => setBizSearch(e.target.value)} style={{ flex: "1 1 220px" }} />
        </div>
        <div className="table-scroll" style={{ marginTop: 10 }}><table>
          <thead><tr><th>Business</th><th>Type</th><th>Status</th><th>Owner</th><th>Products</th><th>Orders</th><th>Actions</th></tr></thead>
          <tbody>
            {bizList.map((biz: AnyRow) => (
              <tr key={biz.id}>
                <td><strong>{biz.name}</strong><div className="muted" style={{ fontSize: 11 }}>{biz.addressText ?? ""}</div></td>
                <td>
                  <select
                    value={biz.businessType}
                    disabled={biz.status === "deleted"}
                    onChange={(e) => void act(biz.id, async () => { await api.patch(`/v1/admin/businesses/${biz.id}`, { businessType: e.target.value }); await loadBiz(); }, "Business type updated")}
                  >
                    <option value="restaurant">Restaurant</option>
                    <option value="grocery">Grocery Shop</option>
                  </select>
                </td>
                <td>{biz.status === "deleted" ? "Deleted" : biz.isActive ? (biz.isOpen ? "Active · Open" : "Active · Closed") : "Suspended"}</td>
                <td>{biz.ownerName ?? biz.ownerEmail ?? "—"}<div className="muted" style={{ fontSize: 11 }}>{biz.ownerEmail ?? ""}</div></td>
                <td>{biz.productsCount}</td>
                <td>{biz.ordersCount}</td>
                <td>
                  <div style={{ display: "flex", gap: 6, flexWrap: "wrap" }}>
                    {biz.status !== "deleted" && (
                      <button className="secondary small" disabled={busyId === biz.id} onClick={() => void act(biz.id, async () => { await api.patch(`/v1/admin/businesses/${biz.id}`, { isActive: !biz.isActive }); await loadBiz(); }, biz.isActive ? "Business suspended" : "Business reactivated")}>
                        {biz.isActive ? "Suspend" : "Reactivate"}
                      </button>
                    )}
                    {biz.status !== "deleted" && (
                      <button
                        className="secondary small"
                        disabled={busyId === biz.id}
                        onClick={() => void (async () => {
                          setError(null);
                          try {
                            const d = await api.get(`/v1/admin/businesses/${biz.id}`);
                            setBizDeleteFor(d);
                            setBizConfirmName("");
                          } catch { setError("Could not load deletion details"); }
                        })()}
                      >
                        Delete…
                      </button>
                    )}
                  </div>
                </td>
              </tr>
            ))}
          </tbody>
        </table></div>
        {bizList.length === 0 && <p className="muted">No businesses match.</p>}
        {bizDeleteFor && (
          <div style={{ border: "1px solid #f0c9c9", background: "#FFF7F7", borderRadius: 14, padding: 14, marginTop: 12 }}>
            <strong>Delete business — explicit confirmation required</strong>
            <p style={{ margin: "8px 0" }}>
              Business: <strong>{bizDeleteFor.business?.name}</strong> ({bizDeleteFor.business?.businessType === "grocery" ? "Grocery Shop" : "Restaurant"})<br />
              Products: {bizDeleteFor.counts?.products} total ({bizDeleteFor.counts?.deletableProducts} will be deleted, {bizDeleteFor.counts?.referencedProducts} referenced by past orders will be hidden and preserved)<br />
              Active orders: {bizDeleteFor.counts?.activeOrders} · Total orders: {bizDeleteFor.counts?.totalOrders}<br />
              Active menu/products and merchandising will be removed; the business record is soft-deleted. <strong>Historical orders, order items, payments and financial records are preserved.</strong>
            </p>
            {bizDeleteFor.counts?.activeOrders > 0 && (
              <p className="error">This business has active orders and cannot be deleted yet (409 until they complete or are cancelled).</p>
            )}
            <label style={{ display: "block", fontSize: 12 }}>
              Type the business name exactly to confirm:
              <input type="text" value={bizConfirmName} onChange={(e) => setBizConfirmName(e.target.value)} style={{ display: "block", width: "100%", maxWidth: 360, marginTop: 4 }} />
            </label>
            <div style={{ display: "flex", gap: 8, marginTop: 10 }}>
              <button className="secondary small" onClick={() => { setBizDeleteFor(null); setBizConfirmName(""); }}>Cancel</button>
              <button
                className="small"
                disabled={busyId === String(bizDeleteFor.business?.id) || bizConfirmName !== bizDeleteFor.business?.name || (bizDeleteFor.counts?.activeOrders ?? 0) > 0}
                onClick={() => void act(String(bizDeleteFor.business.id), async () => {
                  await api.delete(`/v1/admin/businesses/${bizDeleteFor.business.id}`, { confirmName: bizConfirmName });
                  setBizDeleteFor(null);
                  setBizConfirmName("");
                  await loadBiz();
                }, "Business deleted (soft) — history preserved")}
              >
                Delete business
              </button>
            </div>
          </div>
        )}
      </div>

      <div className="card">
        <h3>Remote Configuration (FoodBuzz Next)</h3>
        <p className="muted">
          Server-published configuration for the Next app: feature toggles, homepage section
          order/titles/limits and announcements apply on next app launch — no APK needed.
          New native component types still require an app release.
        </p>
        {!rcData && <p className="muted">Loading configuration…</p>}
        {rcData && (
          <>
            <p className="muted">
              Environment: <strong>{rcData.environment}</strong> · Published:{" "}
              <strong>v{rcData.current?.version ?? "—"}</strong>
              {rcData.current?.etag ? " · ETag " + rcData.current.etag : ""}
              {rcData.current?.publishedAt ? " · " + formatTime(rcData.current.publishedAt) : ""}
              {rcData.draft ? " · Draft v" + rcData.draft.version + " waiting" : ""}
            </p>

            <h4 style={{ marginTop: 16 }}>Features</h4>
            <div style={{ display: "flex", flexWrap: "wrap", gap: 16 }}>
              {["featured_restaurants", "featured_products", "promotions", "customer_reviews", "time_collections", "explore_filters", "new_homepage", "announcements"].map((f) => (
                <label key={f} style={{ display: "flex", alignItems: "center", gap: 6 }}>
                  <input
                    type="checkbox"
                    checked={draftObj?.features?.[f] !== false}
                    onChange={(e) => updateDraft((cfg) => { cfg.features = cfg.features ?? {}; cfg.features[f] = e.target.checked; })}
                  />
                  {f}
                </label>
              ))}
            </div>

            <p className="muted">The homepage announcement is managed in the <strong>Home Announcement</strong> section above.</p>

            <h4 style={{ marginTop: 16 }}>Design tokens (theme)</h4>
            <div style={{ display: "flex", flexWrap: "wrap", gap: 14, alignItems: "end" }}>
              {["primary_color", "secondary_color", "orange_color", "gold_color", "cream_color", "announcement_color"].map((tk) => (
                <label key={tk} style={{ display: "flex", flexDirection: "column", gap: 4, fontSize: 12 }}>
                  {tk}
                  <input
                    type="color"
                    value={String(draftObj?.theme?.[tk] ?? "#780020").toLowerCase()}
                    onChange={(e) => updateDraft((cfg) => { cfg.theme = { ...(cfg.theme ?? {}), [tk]: e.target.value }; })}
                  />
                </label>
              ))}
              {([["card_radius_dp", 18], ["section_spacing_dp", 12], ["card_spacing_dp", 12]] as Array<[string, number]>).map(([tk, def]) => (
                <label key={tk} style={{ display: "flex", flexDirection: "column", gap: 4, fontSize: 12 }}>
                  {tk}
                  <input
                    type="number"
                    style={{ width: 90 }}
                    value={draftObj?.theme?.[tk] ?? def}
                    onChange={(e) => updateDraft((cfg) => { const v = Number(e.target.value); if (Number.isInteger(v)) cfg.theme = { ...(cfg.theme ?? {}), [tk]: v }; })}
                  />
                </label>
              ))}
              {([["section_title_sp", 17], ["card_title_sp", 15]] as Array<[string, number]>).map(([tk, def]) => (
                <label key={tk} style={{ display: "flex", flexDirection: "column", gap: 4, fontSize: 12 }}>
                  {tk}
                  <input
                    type="number"
                    style={{ width: 90 }}
                    value={draftObj?.theme?.typography?.[tk] ?? def}
                    onChange={(e) => updateDraft((cfg) => { const v = Number(e.target.value); if (Number.isInteger(v)) cfg.theme = { ...(cfg.theme ?? {}), typography: { ...(cfg.theme?.typography ?? {}), [tk]: v } }; })}
                  />
                </label>
              ))}
            </div>
            <p className="muted">Defaults match current FoodBuzz branding. Rating row is always shown (brand rule) — it cannot be disabled remotely.</p>

            <h4 style={{ marginTop: 16 }}>Homepage sections (order, visibility, title, limit)</h4>
            {(draftObj?.homepage?.sections ?? []).map((sec: AnyRow, idx: number) => (
              <div key={sec.id ?? idx} style={{ display: "flex", alignItems: "center", gap: 8, flexWrap: "wrap", marginTop: 6 }}>
                <label style={{ display: "flex", alignItems: "center", gap: 4, minWidth: 220 }}>
                  <input
                    type="checkbox"
                    checked={sec.visible !== false}
                    onChange={(e) => updateDraft((cfg) => { cfg.homepage.sections[idx].visible = e.target.checked; })}
                  />
                  <strong>{sec.id}</strong> <span className="muted">({sec.type})</span>
                </label>
                <input
                  type="text"
                  placeholder="Title override"
                  value={sec.title ?? ""}
                  onChange={(e) => updateDraft((cfg) => { if (e.target.value) cfg.homepage.sections[idx].title = e.target.value; else delete cfg.homepage.sections[idx].title; })}
                  style={{ width: 200 }}
                />
                <input
                  type="number"
                  min={1}
                  max={50}
                  placeholder="Limit"
                  value={sec.limit ?? ""}
                  onChange={(e) => updateDraft((cfg) => { const v = Number(e.target.value); if (Number.isInteger(v) && v >= 1 && v <= 50) cfg.homepage.sections[idx].limit = v; else delete cfg.homepage.sections[idx].limit; })}
                  style={{ width: 80 }}
                />
                <button
                  className="secondary small"
                  disabled={idx === 0}
                  onClick={() => updateDraft((cfg) => { const a = cfg.homepage.sections; const t = a[idx - 1]; a[idx - 1] = a[idx]; a[idx] = t; })}
                >
                  ↑
                </button>
                <button
                  className="secondary small"
                  disabled={idx === (draftObj.homepage.sections.length - 1)}
                  onClick={() => updateDraft((cfg) => { const a = cfg.homepage.sections; const t = a[idx + 1]; a[idx + 1] = a[idx]; a[idx] = t; })}
                >
                  ↓
                </button>
                <div style={{ flexBasis: "100%", display: "flex", flexWrap: "wrap", gap: 10, alignItems: "center", marginTop: 2 }}>
                  <label>Layout
                    <select value={sec.layout ?? "carousel"} onChange={(e) => updateDraft((cfg) => { cfg.homepage.sections[idx].layout = e.target.value; })}>
                      <option value="carousel">Carousel</option>
                      <option value="grid">Grid</option>
                    </select>
                  </label>
                  <label>Empty
                    <select value={sec.empty_behavior ?? "hide"} onChange={(e) => updateDraft((cfg) => { cfg.homepage.sections[idx].empty_behavior = e.target.value; })}>
                      <option value="hide">Hide</option>
                      <option value="placeholder">Placeholder</option>
                    </select>
                  </label>
                  <label style={{ display: "flex", alignItems: "center", gap: 4 }}>
                    <input type="checkbox" checked={sec.see_all !== false} onChange={(e) => updateDraft((cfg) => { cfg.homepage.sections[idx].see_all = e.target.checked; })} /> See All
                  </label>
                  <label>Card variant
                    <select value={sec.card?.variant ?? "standard"} onChange={(e) => setCardField(idx, "variant", e.target.value)}>
                      <option value="standard">Standard</option>
                      <option value="compact">Compact</option>
                      <option value="wide">Wide</option>
                    </select>
                  </label>
                  <label>Density
                    <select value={sec.card?.density ?? "comfortable"} onChange={(e) => setCardField(idx, "density", e.target.value)}>
                      <option value="comfortable">Comfortable</option>
                      <option value="compact">Compact</option>
                    </select>
                  </label>
                  <label>Image
                    <select value={sec.card?.image_aspect ?? "standard"} onChange={(e) => setCardField(idx, "image_aspect", e.target.value)}>
                      <option value="standard">Standard</option>
                      <option value="wide">Wide 16:9</option>
                      <option value="square">Square</option>
                      <option value="portrait">Portrait</option>
                    </select>
                  </label>
                  {([["show_review_count", "Review count"], ["show_delivery_time", "Delivery time"], ["show_min_order", "Min order"], ["show_offer", "Offer badge"]] as Array<[string, string]>).map(([k, label]) => (
                    <label key={k} style={{ display: "flex", alignItems: "center", gap: 4 }}>
                      <input
                        type="checkbox"
                        checked={(sec.card?.[k] ?? true) !== false}
                        onChange={(e) => setCardField(idx, k, e.target.checked)}
                      /> {label}
                    </label>
                  ))}
                  <input
                    type="text"
                    placeholder="Banner image URL (collections)"
                    value={sec.imageUrl ?? ""}
                    onChange={(e) => updateDraft((cfg) => { if (e.target.value) cfg.homepage.sections[idx].imageUrl = e.target.value; else delete cfg.homepage.sections[idx].imageUrl; })}
                    style={{ width: 240 }}
                  />
                  {sec.imageUrl && <img src={rcImage(sec.imageUrl) ?? ""} alt="" style={{ height: 28, borderRadius: 6, objectFit: "cover" }} />}
                  {sec.id === "categories" && (
                    <>
                      <label style={{ display: "flex", alignItems: "center", gap: 4 }}>
                        <input type="checkbox" checked={sec.show_more !== false} onChange={(e) => updateDraft((cfg) => { cfg.homepage.sections[idx].show_more = e.target.checked; })} /> More button
                      </label>
                      <label>Icon style
                        <select value={sec.icon_style ?? "tile"} onChange={(e) => updateDraft((cfg) => { cfg.homepage.sections[idx].icon_style = e.target.value; })}>
                          <option value="tile">Tile</option>
                          <option value="circle">Circle</option>
                          <option value="plain">Plain</option>
                        </select>
                      </label>
                    </>
                  )}
                </div>
              </div>
            ))}


            <h4 style={{ marginTop: 20 }}>Live preview (mobile)</h4>
            <div style={{ display: "flex", gap: 8, marginBottom: 8 }}>
              <button className="secondary small" disabled={rcPreviewSource === "draft"} onClick={() => setRcPreviewSource("draft")}>Draft</button>
              <button className="secondary small" disabled={rcPreviewSource === "published"} onClick={() => setRcPreviewSource("published")}>Published</button>
              <span className="muted">Showing {rcPreviewSource} configuration with live discovery data</span>
            </div>
            {!draftObj && rcPreviewSource === "draft" && <p className="error">Draft JSON is invalid — preview unavailable for draft.</p>}
            <div style={{
              width: 390, maxWidth: "100%", border: "1px solid var(--border)", borderRadius: 28,
              background: String(previewTheme.cream_color ?? "#FFF9F2"), padding: 14, overflow: "hidden",
            }}>
              {previewCfg?.features?.announcements !== false && previewCfg?.homepage?.announcement?.visible && previewCfg?.homepage?.announcement?.message && (
                <div style={{
                  background: String(previewTheme.announcement_color ?? previewTheme.primary_color ?? "#780020"),
                  color: "#fff", borderRadius: 14, padding: "10px 12px", fontSize: 13, marginBottom: 12,
                  display: "flex", alignItems: "center", gap: 8,
                }}>
                  {rcImage(previewCfg.homepage.announcement.imageUrl) && (
                    <img src={rcImage(previewCfg.homepage.announcement.imageUrl) ?? ""} alt="" style={{ width: 36, height: 36, borderRadius: 10, objectFit: "cover" }} />
                  )}
                  <span>{previewCfg.homepage.announcement.message}</span>
                </div>
              )}
              {previewEntries.map((entry, ei) => {
                const csec: AnyRow = entry.cfg;
                const disc: AnyRow = entry.disc;
                const card: AnyRow = csec?.card ?? {};
                const theme: AnyRow = previewTheme;
                const radius = Number(card.radius_dp ?? theme.card_radius_dp ?? 18);
                const imgH = Number(card.image_height_dp ?? (card.image_aspect === "wide" ? 84 : card.image_aspect === "square" ? 120 : card.image_aspect === "portrait" ? 150 : 84));
                const title = csec?.title ?? disc?.title ?? (entry.categories ? "Shop by category" : "");
                const limit = Number(csec?.limit ?? 50);
                const rests: AnyRow[] = ((disc?.items ?? disc?.restaurants ?? []) as AnyRow[]).slice(0, limit);
                const prods: AnyRow[] = ((disc?.products ?? []) as AnyRow[]).slice(0, limit);
                const promos: AnyRow[] = ((disc?.items ?? []) as AnyRow[]).slice(0, limit);
                const isEmpty = !entry.categories && rests.length === 0 && prods.length === 0 && promos.length === 0;
                const catLabels = ["Biryani", "Grill & Kebab", "Burgers", "Pizza", "Bengali", "Haleem", "Tea & Coffee", "Healthy", "Drinks", "Desserts", "Chicken", "Beef", "Fish", "Snacks"];
                const catKeys = ["biryani", "kebab", "burger", "pizza", "bengali", "haleem", "tea", "salad", "drink", "dessert", "chicken", "beef", "fish", "snacks"];
                const orderedCats = catLabels.map((label, i) => ({ label, key: catKeys[i] }))
                  .sort((a, b) => {
                    const ord: string[] = csec?.order ?? [];
                    const ia = ord.indexOf(a.key); const ib = ord.indexOf(b.key);
                    return (ia < 0 ? 999 : ia) - (ib < 0 ? 999 : ib);
                  })
                  .slice(0, Number(csec?.limit ?? 4));
                const restCard = (r: AnyRow) => (
                  <div key={r.id} style={{ background: "#fff", borderRadius: radius, overflow: "hidden", boxShadow: "0 1px 3px rgba(0,0,0,.08)", flex: "0 0 auto", width: csec?.layout === "grid" ? "100%" : 200 }}>
                    {r.imageUrl
                      ? <img src={r.imageUrl} alt="" style={{ width: "100%", height: imgH, objectFit: "cover", display: "block" }} />
                      : <div style={{ height: imgH, background: "#F8EFD9", display: "flex", alignItems: "center", justifyContent: "center", color: "#780020", fontWeight: 800 }}>FB</div>}
                    <div style={{ padding: card.density === "compact" ? 8 : 10 }}>
                      <div style={{ fontWeight: 700, fontSize: Number(theme.card_title_sp ?? 15), color: "#24132F", whiteSpace: "nowrap", overflow: "hidden", textOverflow: "ellipsis" }}>{r.name}</div>
                      <div style={{ fontSize: 12, color: "#756B78", marginTop: 3 }}>
                        <span style={{ color: String(theme.gold_color ?? "#FFB629"), fontWeight: 700 }}>★</span>{" "}
                        {Number(r.ratingAvg ?? 0).toFixed(1)}{card.show_review_count !== false ? ` (${r.ratingCount ?? 0} reviews)` : ""}
                        {card.show_delivery_time !== false && r.etaMinutes ? ` · ~${r.etaMinutes} min` : ""}
                        {card.show_min_order !== false ? ` · Min ${formatTaka(r.minOrderPoisha ?? 0)}` : ""}
                      </div>
                    </div>
                  </div>
                );
                const promoCard = (pr: AnyRow) => (
                  <div key={pr.id} style={{
                    borderRadius: radius, color: "#fff", padding: 14, flex: "0 0 auto", width: csec?.layout === "grid" ? "100%" : 220,
                    background: pr.type === "free_delivery" ? String(theme.orange_color ?? "#FF7100") : String(theme.primary_color ?? "#780020"),
                  }}>
                    <div style={{ fontWeight: 800, fontStyle: "italic" }}>
                      {pr.type === "percent" ? `${pr.value}% OFF` : pr.type === "flat" ? `${formatTaka(pr.value)} OFF` : "Free delivery"}
                    </div>
                    <div style={{ fontSize: 12, opacity: 0.9 }}>{pr.code}</div>
                  </div>
                );
                const prodCard = (pr: AnyRow) => (
                  <div key={pr.id} style={{ background: "#fff", borderRadius: radius, overflow: "hidden", flex: "0 0 auto", width: 150 }}>
                    {pr.imageUrl
                      ? <img src={pr.imageUrl} alt="" style={{ width: "100%", height: 80, objectFit: "cover", display: "block" }} />
                      : <div style={{ height: 80, background: "#F8EFD9" }} />}
                    <div style={{ padding: 8, fontSize: 12 }}>
                      <div style={{ fontWeight: 600, whiteSpace: "nowrap", overflow: "hidden", textOverflow: "ellipsis" }}>{pr.name}</div>
                      <div>{formatTaka(pr.pricePoisha ?? 0)}</div>
                    </div>
                  </div>
                );
                return (
                  <div key={ei} style={{ marginBottom: Number(theme.section_spacing_dp ?? 12) }}>
                    <div style={{ display: "flex", alignItems: "baseline", justifyContent: "space-between" }}>
                      <div style={{ fontWeight: 800, fontSize: Number(theme.section_title_sp ?? 17), color: "#24132F" }}>{title}</div>
                      {!entry.categories && csec?.see_all !== false && disc?.type !== "promo_carousel" && disc?.type !== "product_carousel" && (
                        <span style={{ color: String(theme.primary_color ?? "#780020"), fontSize: 13, fontWeight: 700 }}>See All</span>
                      )}
                    </div>
                    {csec?.description && <div style={{ fontSize: 12, color: "#756B78", marginTop: 2 }}>{csec.description}</div>}
                    {entry.categories ? (
                      <div style={{ display: "flex", flexWrap: "wrap", gap: 8, marginTop: 8 }}>
                        {orderedCats.map((c) => (
                          <span key={c.key} style={{
                            padding: "6px 10px", fontSize: 12, fontWeight: 600, background: "#fff",
                            borderRadius: csec?.icon_style === "circle" ? 999 : 10, border: "1px solid #F3E4D8",
                          }}>{c.label}</span>
                        ))}
                        {csec?.show_more !== false && <span style={{ padding: "6px 10px", fontSize: 12, fontWeight: 700, color: String(theme.orange_color ?? "#FF7100") }}>More</span>}
                      </div>
                    ) : isEmpty ? (
                      csec?.empty_behavior === "placeholder" && (
                        <div style={{ marginTop: 8, border: "1px dashed #E9D9C6", borderRadius: radius, padding: 14, textAlign: "center", color: "#756B78", fontSize: 13 }}>
                          Nothing here right now
                        </div>
                      )
                    ) : disc?.type === "collection" ? (
                      <div style={{ marginTop: 8 }}>
                        {(rcImage(csec?.imageUrl ?? disc?.bannerImageUrl)) && (
                          <img src={rcImage(csec?.imageUrl ?? disc?.bannerImageUrl) ?? ""} alt="" style={{ width: "100%", borderRadius: radius, display: "block", marginBottom: 8 }} />
                        )}
                        {prods.length > 0 && <div style={{ display: "flex", gap: Number(theme.card_spacing_dp ?? 12), overflowX: "auto" }}>{prods.map(prodCard)}</div>}
                        {rests.length > 0 && <div style={{ display: "flex", gap: Number(theme.card_spacing_dp ?? 12), overflowX: "auto", marginTop: 8 }}>{rests.map(restCard)}</div>}
                      </div>
                    ) : disc?.type === "promo_carousel" ? (
                      csec?.layout === "grid"
                        ? <div style={{ display: "flex", flexDirection: "column", gap: Number(theme.card_spacing_dp ?? 12), marginTop: 8 }}>{promos.map(promoCard)}</div>
                        : <div style={{ display: "flex", gap: Number(theme.card_spacing_dp ?? 12), overflowX: "auto", marginTop: 8 }}>{promos.map(promoCard)}</div>
                    ) : disc?.type === "product_carousel" ? (
                      csec?.layout === "grid"
                        ? <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr", gap: Number(theme.card_spacing_dp ?? 12), marginTop: 8 }}>{prods.map(prodCard)}</div>
                        : <div style={{ display: "flex", gap: Number(theme.card_spacing_dp ?? 12), overflowX: "auto", marginTop: 8 }}>{prods.map(prodCard)}</div>
                    ) : csec?.layout === "grid" ? (
                      <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr", gap: Number(theme.card_spacing_dp ?? 12), marginTop: 8 }}>{rests.map(restCard)}</div>
                    ) : (
                      <div style={{ display: "flex", gap: Number(theme.card_spacing_dp ?? 12), overflowX: "auto", marginTop: 8 }}>{rests.map(restCard)}</div>
                    )}
                  </div>
                );
              })}
              {previewEntries.length === 0 && <p className="muted">No sections to preview (discovery returned none, or config hides all).</p>}
            </div>

            <div style={{ marginTop: 16 }}>
              <label className="muted">Draft JSON (full preview — edits above update this)</label>
              <textarea
                value={draftText}
                onChange={(e) => setDraftText(e.target.value)}
                rows={14}
                spellCheck={false}
                style={{ display: "block", width: "100%", fontFamily: "monospace", fontSize: 12, marginTop: 6 }}
              />
              {!draftObj && <p className="error">Draft JSON invalid — publishing is blocked until it parses and validates.</p>}
              <input
                type="text"
                placeholder="Note for this draft (optional)"
                value={rcNote}
                onChange={(e) => setRcNote(e.target.value)}
                style={{ display: "block", width: "100%", maxWidth: 420, marginTop: 8 }}
              />
              <div style={{ display: "flex", gap: 8, marginTop: 10 }}>
                <button
                  className="secondary small"
                  disabled={busyId === "config" || !draftObj}
                  onClick={() => { const cfg = parseDraftOrFail(); if (cfg) void act("config", async () => { await api.put("/v1/admin/config/draft", { config: cfg, note: rcNote || null }); await loadRemoteConfig(); }, "Draft saved"); }}
                >
                  Save draft
                </button>
                <button
                  className="small"
                  disabled={busyId === "config" || !rcData.draft}
                  onClick={() => void act("config", async () => { await api.post("/v1/admin/config/publish", {}); await loadRemoteConfig(); }, "Configuration published — Next apps pick it up on next launch")}
                >
                  Publish draft (v{rcData.draft?.version ?? "—"})
                </button>
              </div>
              <p className="muted" style={{ marginTop: 6 }}>
                Validation is enforced by the API (whitelisted features/types, limits 1–50, hex theme tokens). Invalid drafts are rejected with reasons.
              </p>
            </div>

            <h4 style={{ marginTop: 20 }}>Version history & rollback</h4>
            <div className="table-scroll"><table>
              <thead><tr><th>Version</th><th>Status</th><th>Note</th><th>Created</th><th></th></tr></thead>
              <tbody>
                {(rcData.history ?? []).map((hrow: AnyRow) => (
                  <tr key={hrow.id ?? hrow.version}>
                    <td>v{hrow.version}</td>
                    <td>{hrow.status}</td>
                    <td>{hrow.note ?? "—"}</td>
                    <td>{hrow.created_at ? formatTime(hrow.created_at) : "—"}</td>
                    <td>
                      {hrow.status !== "draft" && hrow.version !== rcData.current?.version && (
                        <button
                          className="secondary small"
                          disabled={busyId === "config"}
                          onClick={() => { if (window.confirm("Roll back to v" + hrow.version + "? This publishes it as a new version.")) void act("config", async () => { await api.post("/v1/admin/config/rollback", { version: hrow.version }); await loadRemoteConfig(); }, "Rolled back"); }}
                        >
                          Roll back
                        </button>
                      )}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table></div>

            <h4 style={{ marginTop: 16 }}>Recent changes (audit)</h4>
            {(rcData.audit ?? []).map((arow: AnyRow) => (
              <p key={arow.id} className="muted" style={{ margin: "2px 0" }}>
                {formatTime(arow.created_at)} · {arow.action} · v{arow.version ?? "—"}{arow.detail ? " · " + arow.detail : ""}
              </p>
            ))}
          </>
        )}
      </div>

    </div>
  );
}
