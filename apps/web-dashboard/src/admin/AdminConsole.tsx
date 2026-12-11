import { useCallback, useEffect, useState } from "react";
import { api, formatTaka, formatTime, friendlyError } from "../api";
import { BanknoteIcon, BikeIcon, ClockIcon, PackageIcon, ShieldIcon } from "../icons";
import { StatusPill } from "../ui";

// eslint-disable-next-line @typescript-eslint/no-explicit-any
type AnyRow = any;

export default function AdminConsole() {
  const [stats, setStats] = useState<AnyRow>(null);
  const [claims, setClaims] = useState<AnyRow[]>([]);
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

  const loadOrders = useCallback(async () => {
    const query = statusFilter ? `?status=${encodeURIComponent(statusFilter)}` : "";
    const data = await api.get(`/v1/admin/orders${query}`);
    setOrders(data.items ?? []);
  }, [statusFilter]);

  const loadAll = useCallback(async () => {
    setError(null);
    try {
      const [s, c, o, r, rest] = await Promise.all([
        api.get("/v1/admin/stats"),
        api.get("/v1/admin/payment-claims?status=pending"),
        api.get("/v1/admin/orders"),
        api.get("/v1/admin/riders"),
        api.get("/v1/admin/restaurants"),
      ]);
      setStats(s);
      setClaims(c.items ?? []);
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
    } catch {
      setRcData(null);
    }
  }, []);

  useEffect(() => {
    void loadRemoteConfig();
  }, [loadRemoteConfig]);

  useEffect(() => {
    void loadOrders().catch(() => undefined);
  }, [loadOrders]);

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

  function updateDraft(mutator: (cfg: AnyRow) => void) {
    if (!draftObj) { setError("Draft JSON is not valid yet."); return; }
    const next = JSON.parse(JSON.stringify(draftObj));
    mutator(next);
    setDraftText(JSON.stringify(next, null, 2));
  }

  function parseDraftOrFail(): AnyRow | null {
    try { return JSON.parse(draftText); }
    catch { setError("Draft is not valid JSON — fix it before saving."); return null; }
  }

  return (
    <div>
      {error && <p className="error">{error}</p>}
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
                  </div>
                </td>
              </tr>
            ))}
          </tbody>
        </table></div>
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
              {["featured_restaurants", "customer_reviews", "time_collections", "new_homepage", "announcements"].map((f) => (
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

            <h4 style={{ marginTop: 16 }}>Announcement</h4>
            <label style={{ display: "flex", alignItems: "center", gap: 6 }}>
              <input
                type="checkbox"
                checked={draftObj?.homepage?.announcement?.visible === true}
                onChange={(e) => updateDraft((cfg) => { cfg.homepage.announcement = { ...(cfg.homepage.announcement ?? {}), visible: e.target.checked }; })}
              />
              Visible
            </label>
            <input
              type="text"
              placeholder="Announcement message (max 200 chars)"
              value={draftObj?.homepage?.announcement?.message ?? ""}
              onChange={(e) => updateDraft((cfg) => { cfg.homepage.announcement = { ...(cfg.homepage.announcement ?? {}), message: e.target.value }; })}
              style={{ display: "block", width: "100%", maxWidth: 560, marginTop: 8 }}
            />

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
              </div>
            ))}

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
