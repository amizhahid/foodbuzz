import { LaunchNotice, Metric, useResource } from "../shared";
import PartnerWallet from "../PartnerWallet";
import { Wallet, ShoppingBag, Store, Star } from "lucide-react";
import { useCallback, useEffect, useRef, useState } from "react";
import { api, formatTaka, formatTime, friendlyError } from "../api";
import { PaymentPill, StatusPill } from "../ui";

// Orders arrive in the API's camelCase serializer shape (see apps/api/src/routes/orders.ts).
// eslint-disable-next-line @typescript-eslint/no-explicit-any
type AnyOrder = any;
// eslint-disable-next-line @typescript-eslint/no-explicit-any
type AnyRow = any;

/** "+12.5%" / "-3.0%" vs previous period, or "—" without a baseline. */
function deltaText(current: number, previous: number): string {
  if (!previous) return "—";
  const pct = Math.round(((current - previous) / previous) * 1000) / 10;
  return `${pct > 0 ? "+" : ""}${pct}%`;
}

export default function PartnerDashboard({
  page,
  search,
}: {
  page: string;
  search: string;
}) {
  const board = page === "overview" || page === "live";
  const [term, setTerm] = useState(search);
  const [days, setDays] = useState(page === "overview" ? 1 : 30);
  const report = useResource<any>(
    page === "overview" || page === "earnings"
      ? `/v1/partner/reports?days=${days}`
      : null,
  );
  const [restaurant, setRestaurant] = useState<AnyRow>(null);
  const [orders, setOrders] = useState<AnyOrder[]>([]);
  const [view, setView] = useState<"active" | "history">("active");
  const [categories, setCategories] = useState<AnyRow[]>([]);
  const [menuItems, setMenuItems] = useState<AnyRow[]>([]);
  const [error, setError] = useState<string | null>(null);
  const [success, setSuccess] = useState<string | null>(null);
  const [busyId, setBusyId] = useState<string | null>(null);
  const [riderInputs, setRiderInputs] = useState<
    Record<string, { name: string; phone: string }>
  >({});
  const [trackingLinks, setTrackingLinks] = useState<Record<string, string>>(
    {},
  );
  const [newCategory, setNewCategory] = useState("");
  const [itemName, setItemName] = useState("");
  const [itemPriceTaka, setItemPriceTaka] = useState("");
  const [itemCategoryId, setItemCategoryId] = useState("");
  const [itemVeg, setItemVeg] = useState(false);
  const [itemDescription, setItemDescription] = useState("");
  const [nowTick, setNowTick] = useState(() => Date.now());

  const loadRestaurant = useCallback(async () => {
    const data = await api.get("/v1/partner/restaurant");
    setRestaurant(data.restaurant);
  }, []);

  const requestNumber = useRef(0);
  const [refreshError, setRefreshError] = useState(false);
  const loadOrders = useCallback(async () => {
    const request = ++requestNumber.current;
    const data = await api.get(`/v1/partner/orders?filter=${view}`);
    if (request !== requestNumber.current) return;
    setRefreshError(false);
    setOrders(data.items ?? []);
  }, [view]);

  const loadMenu = useCallback(async () => {
    const data = await api.get("/v1/partner/menu");
    setCategories(data.categories ?? []);
    setMenuItems(data.items ?? []);
  }, []);

  const loadAll = useCallback(async () => {
    setError(null);
    try {
      await Promise.all([
        ["overview", "store"].includes(page) && loadRestaurant(),
        board && loadOrders(),
        page === "menu" && loadMenu(),
      ]);
    } catch (e) {
      setError(friendlyError(e instanceof Error ? e.message : "load_failed"));
    }
  }, [loadRestaurant, loadOrders, loadMenu, page, board]);

  useEffect(() => {
    void loadAll();
  }, [loadAll]);

  // Light polling for new orders (free-tier friendly; WebSocket push is a later upgrade).
  useEffect(() => {
    if (!board || view !== "active") return;
    const timer = setInterval(() => {
      if (!document.hidden && !busyId)
        void loadOrders().catch(() => setRefreshError(true));
    }, 15000);
    return () => clearInterval(timer);
  }, [loadOrders, board, view, busyId]);

  // Busy-mode countdown tick (re-render only; no extra requests).
  useEffect(() => {
    const timer = setInterval(() => setNowTick(Date.now()), 30000);
    return () => clearInterval(timer);
  }, []);

  async function act(
    orderId: string,
    body: Record<string, unknown>,
    successText?: string,
  ) {
    setBusyId(orderId);
    setError(null);
    setSuccess(null);
    try {
      await api.post(`/v1/partner/orders/${orderId}/transition`, body);
      if (successText) setSuccess(successText);
      await loadOrders();
    } catch (e) {
      setError(friendlyError(e instanceof Error ? e.message : "action_failed"));
    } finally {
      setBusyId(null);
    }
  }

  async function deliverWithOtp(order: AnyOrder) {
    if (order.deliveryOtpRequired) {
      const code = window.prompt("Enter the customer's 6-digit delivery code:");
      if (code === null) return;
      const trimmed = code.trim();
      if (!/^\d{6}$/.test(trimmed)) {
        setError(
          "Enter the 6-digit delivery code shown in the customer's order details.",
        );
        return;
      }
      await act(order.id, { action: "delivered", deliveryOtp: trimmed });
      return;
    }
    await act(order.id, { action: "delivered" });
  }

  async function makeTrackingLink(orderId: string) {
    setError(null);
    try {
      const data = await api.post(
        `/v1/partner/orders/${orderId}/tracking-link`,
        {},
      );
      setTrackingLinks((prev) => ({ ...prev, [orderId]: data.path as string }));
    } catch (e) {
      setError(friendlyError(e instanceof Error ? e.message : "link_failed"));
    }
  }

  async function toggleOpen() {
    if (!restaurant) return;
    setError(null);
    try {
      const data = await api.patch("/v1/partner/restaurant", {
        isOpen: !restaurant.isOpen,
      });
      setRestaurant(data.restaurant);
    } catch (e) {
      setError(friendlyError(e instanceof Error ? e.message : "update_failed"));
    }
  }

  async function setBusyMode(durationMinutes: number | null) {
    if (!restaurant) return;
    setBusyId("busy-mode");
    setError(null);
    setSuccess(null);
    try {
      const data =
        durationMinutes == null
          ? await api.post("/v1/partner/busy", { enabled: false })
          : await api.post("/v1/partner/busy", {
              durationMinutes,
              boostMinutes: 15,
            });
      setRestaurant(data.restaurant);
      setSuccess(
        durationMinutes == null
          ? "Busy mode ended — prep times back to normal."
          : `Busy mode on for ${durationMinutes} minutes (+15 min prep). It resumes automatically.`,
      );
    } catch (e) {
      setError(friendlyError(e instanceof Error ? e.message : "update_failed"));
    } finally {
      setBusyId(null);
    }
  }

  async function addCategory() {
    setError(null);
    try {
      await api.post("/v1/partner/categories", { name: newCategory.trim() });
      setNewCategory("");
      await loadMenu();
    } catch (e) {
      setError(friendlyError(e instanceof Error ? e.message : "add_failed"));
    }
  }

  async function addItem() {
    setError(null);
    const pricePoisha = Math.round(parseFloat(itemPriceTaka) * 100);
    if (!itemName.trim() || !(pricePoisha > 0)) {
      setError("Item name and a valid price (in taka) are required.");
      return;
    }
    try {
      await api.post("/v1/partner/menu-items", {
        name: itemName.trim(),
        description: itemDescription.trim() || null,
        pricePoisha,
        categoryId: itemCategoryId || null,
        isVeg: itemVeg,
      });
      setItemName("");
      setItemPriceTaka("");
      setItemDescription("");
      setItemVeg(false);
      await loadMenu();
    } catch (e) {
      setError(friendlyError(e instanceof Error ? e.message : "add_failed"));
    }
  }

  async function patchItem(id: string, body: Record<string, unknown>) {
    setError(null);
    try {
      await api.patch(`/v1/partner/menu-items/${id}`, body);
      await loadMenu();
    } catch (e) {
      setError(friendlyError(e instanceof Error ? e.message : "update_failed"));
    }
  }

  function editPrice(item: AnyRow) {
    const entered = window.prompt(
      `New price in taka for "${item.name}"`,
      String(item.price_poisha / 100),
    );
    if (entered == null) return;
    const poisha = Math.round(parseFloat(entered) * 100);
    if (!(poisha > 0)) {
      setError("Please enter a valid price in taka, e.g. 350 or 349.50.");
      return;
    }
    void patchItem(item.id, { pricePoisha: poisha });
  }

  function renderActions(order: AnyOrder) {
    const busy = busyId === order.id;
    const awaitingPayment =
      order.paymentMethod !== "cod" && order.paymentStatus !== "paid";
    const buttons = [];
    if (order.status === "placed") {
      buttons.push(
        <button
          key="accept"
          disabled={busy || awaitingPayment}
          onClick={() =>
            void act(order.id, { action: "accept", prepTimeMin: 25 })
          }
        >
          Accept
        </button>,
      );
      buttons.push(
        <button
          key="reject"
          className="danger"
          disabled={busy}
          onClick={() => {
            if (
              window.confirm(
                "Reject this order? The customer will be notified.",
              )
            ) {
              void act(order.id, { action: "reject" });
            }
          }}
        >
          Reject
        </button>,
      );
      if (awaitingPayment) {
        buttons.push(
          <span key="wait" className="pill s-pending_verification">
            Waiting for {order.paymentMethod.toUpperCase()} verification by
            admin
          </span>,
        );
      }
    }
    if (order.status === "accepted") {
      buttons.push(
        <button
          key="preparing"
          disabled={busy}
          onClick={() => void act(order.id, { action: "preparing" })}
        >
          Start preparing
        </button>,
      );
    }
    if (order.status === "preparing") {
      buttons.push(
        <button
          key="ready"
          disabled={busy}
          onClick={() => void act(order.id, { action: "ready" })}
        >
          Mark ready
        </button>,
      );
    }
    if (order.status === "picked_up") {
      buttons.push(
        <button
          key="otw"
          disabled={busy}
          onClick={() => void act(order.id, { action: "on-the-way" })}
        >
          On the way
        </button>,
      );
    }
    if (order.status === "on_the_way") {
      buttons.push(
        <button
          key="delivered"
          disabled={busy}
          onClick={() => void deliverWithOtp(order)}
        >
          Mark delivered
        </button>,
      );
    }
    return buttons;
  }

  const filtered = orders.filter((o) =>
    [o.orderCode, o.customerName, o.customerPhone]
      .join(" ")
      .toLowerCase()
      .includes(term.toLowerCase().trim()),
  );
  const lanes =
    view === "history"
      ? ["History"]
      : ["New orders", "Preparing", "Ready for pickup"];
  const lane = (o: AnyOrder) =>
    view === "history" || o.status === "placed"
      ? 0
      : ["accepted", "preparing"].includes(o.status)
        ? 1
        : 2;
  const data = report.data;

  return (
    <div>
      {error && <p className="error">{error}</p>}
      {refreshError && (
        <p className="error">
          Could not refresh orders. Check your connection.
        </p>
      )}
      {success && <p className="success">{success}</p>}

      {page === "overview" && restaurant && (
        <div
          className="hero"
          style={
            {
              "--cover": `url(${JSON.stringify(restaurant.coverUrl || restaurant.imageUrl || (restaurant.businessType === "grocery" ? "/cloche.webp" : "/biryani.webp"))})`,
            } as React.CSSProperties
          }
        >
          <span className="live">
            {restaurant.isOpen ? "Open" : "Closed"} · {restaurant.businessType}
          </span>
          <h1>{restaurant.name}</h1>
          <p>{restaurant.addressText}</p>
          <a className="btn" href="#store">
            Manage store
          </a>
        </div>
      )}
      {page === "earnings" && (
        <select
          aria-label="Report period"
          value={days}
          onChange={(e) => setDays(+e.target.value)}
        >
          {[1, 7, 30, 90].map((n) => (
            <option key={n} value={n}>
              {n === 1 ? "Today" : `Last ${n} days`}
            </option>
          ))}
        </select>
      )}
      {report.error && <p className="error">{report.error}</p>}
      {(page === "overview" || page === "earnings") && <LaunchNotice launchAt={report.data?.launchAt} />}
      {page === "earnings" && <PartnerWallet />}
      {data && (
        <div className="metrics">
          <Metric
            icon={Wallet}
            label="Sales"
            value={formatTaka(data.totalSalesPoisha)}
            detail={
              data.previous
                ? `${deltaText(data.totalSalesPoisha, data.previous.totalSalesPoisha)} vs previous`
                : days === 1
                  ? "Today"
                  : `Last ${days} days`
            }
          />
          <Metric
            icon={ShoppingBag}
            label="Completed"
            value={data.completedOrders}
            detail={
              data.previous
                ? `${deltaText(data.completedOrders, data.previous.completedOrders)} vs previous`
                : "Delivered orders"
            }
          />
          <Metric
            icon={Store}
            label="Earnings"
            value={formatTaka(data.earningsPoisha)}
            detail={`${data.commissionPercent}% commission (${formatTaka(data.commissionPoisha ?? 0)})`}
          />
          <Metric
            icon={Star}
            label="Avg order value"
            value={formatTaka(data.avgOrderValuePoisha ?? 0)}
            detail={
              <a className="text" href="#menu">
                {data.totalProducts} products →
              </a>
            }
          />
        </div>
      )}
      {data && page === "earnings" && (
        <section className="card">
          <h2>Daily sales (Bangladesh time)</h2>
          {!data.daily.length && <p>No completed orders.</p>}
          {data.daily.map((d: AnyRow) => (
            <div key={d.day} className="summary between">
              {d.day}
              <span>
                {d.orders} orders · earnings {formatTaka(d.earningsPoisha ?? 0)}
              </span>
              <b>{formatTaka(d.salesPoisha)}</b>
            </div>
          ))}
        </section>
      )}
      {data?.funnel && page === "earnings" && (
        <section className="card">
          <h2>Order funnel</h2>
          {[
            ["Total placed", data.funnel.total],
            ["Delivered", data.funnel.delivered],
            ["In progress", data.funnel.inProgress],
            ["Rejected", data.funnel.rejected],
            ["Cancelled", data.funnel.cancelled],
          ].map(([label, n]) => (
            <div key={label} className="summary between">
              {label}
              <b>{n}</b>
            </div>
          ))}
          {data.avgPrepMinutes != null && (
            <p className="muted">Avg prep time: {data.avgPrepMinutes} min</p>
          )}
        </section>
      )}
      {data?.paymentSplit?.length > 0 && page === "earnings" && (
        <section className="card">
          <h2>Payment split (delivered)</h2>
          {data.paymentSplit.map((row: AnyRow) => (
            <div key={row.tender} className="summary between">
              {row.tender === "cod"
                ? "Cash on delivery"
                : row.tender === "wallet"
                  ? "FoodBuzz Wallet"
                  : "Prepaid (bKash/Nagad)"}
              <span>
                {row.orders} · {formatTaka(row.salesPoisha)}
              </span>
            </div>
          ))}
        </section>
      )}
      {page === "store" && (
        <div className="manage">
          {restaurant && (
            <div className="card">
              <h3>
                {restaurant.name}{" "}
                <span
                  className={`pill ${restaurant.isOpen ? "s-delivered" : "s-cancelled"}`}
                >
                  {restaurant.isOpen ? "Open" : "Closed"}
                </span>{" "}
                <span className="pill neutral">
                  {restaurant.deliveryMode} delivery
                </span>{" "}
                {restaurant.isBusy && restaurant.busyUntil > nowTick && (
                  <span className="pill s-pending_verification">
                    Busy +{restaurant.busyBoostMinutes ?? 15} min • ~
                    {Math.max(
                      1,
                      Math.ceil((restaurant.busyUntil - nowTick) / 60000),
                    )}{" "}
                    min left
                  </span>
                )}
              </h3>
              <p className="muted">
                Commission {restaurant.commissionPercent}% • Rating ★
                {restaurant.ratingAvg} ({restaurant.ratingCount}) • Min order{" "}
                {formatTaka(restaurant.minOrderPoisha)}
                {restaurant.etaMinutes != null && (
                  <>
                    {" "}
                    • ETA {restaurant.etaMinutes} min
                    {restaurant.isBusy ? " (incl. busy boost)" : ""}
                  </>
                )}
              </p>
              <p className="muted" style={{ marginTop: 0 }}>
                Rush hour? Busy mode adds +15 min to customer ETAs and to prep
                times on new accepts, then resumes automatically — your
                open/closed state is untouched.
              </p>
              <div className="row">
                <button
                  className="secondary small"
                  disabled={busyId === "busy-mode"}
                  onClick={() => void toggleOpen()}
                >
                  {restaurant.isOpen ? "Close store" : "Open store"}
                </button>
                {[30, 60, 120].map((mins) => (
                  <button
                    key={mins}
                    className="secondary small"
                    disabled={busyId === "busy-mode"}
                    onClick={() => void setBusyMode(mins)}
                  >
                    Busy +15 min ({mins}m)
                  </button>
                ))}
                {restaurant.isBusy && restaurant.busyUntil > nowTick && (
                  <button
                    className="secondary small"
                    disabled={busyId === "busy-mode"}
                    onClick={() => void setBusyMode(null)}
                  >
                    End busy now
                  </button>
                )}
                <button
                  className="secondary small"
                  onClick={() => void loadAll()}
                >
                  Refresh
                </button>
              </div>
            </div>
          )}
        </div>
      )}
      {board && (
        <>
          <div className="between">
            <h2>{page === "overview" ? "Live orders" : "Order board"}</h2>
            <label className="search">
              <input
                aria-label="Filter orders"
                placeholder="Find an order"
                value={term}
                onChange={(e) => setTerm(e.target.value)}
              />
            </label>
          </div>
          <div className="tabs">
            <button
              disabled={!!busyId}
              className={view === "active" ? "active" : ""}
              onClick={() => {
                if (view !== "active") {
                  setOrders([]);
                  setView("active");
                }
              }}
            >
              Active orders
            </button>
            <button
              disabled={!!busyId}
              className={view === "history" ? "active" : ""}
              onClick={() => {
                if (view !== "history") {
                  setOrders([]);
                  setView("history");
                }
              }}
            >
              History
            </button>
          </div>
          <div className={view === "history" ? "manage" : "board manage"}>
            {lanes.map((label, index) => {
              const rows = filtered.filter((o) => lane(o) === index);
              return (
                <section className="lane" key={label}>
                  <div className="between">
                    <h3>{label}</h3>
                    <b className="count">{rows.length}</b>
                  </div>
                  {!rows.length && <p className="empty">No matching orders</p>}
                  {rows.map((order) => (
                    <div className="card" key={order.id}>
                      <div
                        className="row"
                        style={{ justifyContent: "space-between" }}
                      >
                        <strong>{order.orderCode}</strong>
                        <span className="row" style={{ gap: 6 }}>
                          <StatusPill status={order.status} />
                          <PaymentPill
                            method={order.paymentMethod}
                            status={order.paymentStatus}
                          />
                        </span>
                      </div>
                      <p className="muted">
                        {formatTime(order.placedAt)} •{" "}
                        {order.customerName ?? "Customer"} •{" "}
                        {order.customerPhone ?? ""} • {order.deliveryType}{" "}
                        delivery
                        {order.scheduledAt
                          ? ` • Scheduled ${formatTime(order.scheduledAt)}`
                          : ""}
                      </p>
                      <p style={{ margin: "2px 0" }}>{order.addressText}</p>
                      <ul style={{ margin: "6px 0", paddingLeft: 18 }}>
                        {(order.items ?? []).map(
                          (item: AnyOrder, i: number) => (
                            <li key={i}>
                              {item.qty} × {item.name} —{" "}
                              {formatTaka(item.lineTotalPoisha)}
                              {item.modifiers?.length > 0 && (
                                <span className="muted">
                                  {" "}
                                  (
                                  {item.modifiers
                                    .map((m: AnyOrder) => m.name)
                                    .join(", ")}
                                  )
                                </span>
                              )}
                              {item.note && (
                                <span className="muted">
                                  {" "}
                                  • Note: {item.note}
                                </span>
                              )}
                            </li>
                          ),
                        )}
                      </ul>
                      <p>
                        <strong>Total {formatTaka(order.totalPoisha)}</strong>
                        <span className="muted">
                          {" "}
                          (food {formatTaka(order.subtotalPoisha)} + delivery{" "}
                          {formatTaka(order.deliveryFeePoisha)}
                          {order.discountPoisha > 0
                            ? ` − discount ${formatTaka(order.discountPoisha)}`
                            : ""}
                          )
                        </span>
                      </p>

                      {order.status === "ready" &&
                        order.deliveryType === "restaurant" && (
                          <div style={{ marginTop: 8 }}>
                            <div className="row">
                              <input
                                placeholder="Your rider's name"
                                value={
                                  riderInputs[order.id]?.name ??
                                  order.restaurantRiderName ??
                                  ""
                                }
                                onChange={(e) =>
                                  setRiderInputs((prev) => ({
                                    ...prev,
                                    [order.id]: {
                                      name: e.target.value,
                                      phone: prev[order.id]?.phone ?? "",
                                    },
                                  }))
                                }
                              />
                              <input
                                placeholder="Rider phone"
                                value={
                                  riderInputs[order.id]?.phone ??
                                  order.restaurantRiderPhone ??
                                  ""
                                }
                                onChange={(e) =>
                                  setRiderInputs((prev) => ({
                                    ...prev,
                                    [order.id]: {
                                      name: prev[order.id]?.name ?? "",
                                      phone: e.target.value,
                                    },
                                  }))
                                }
                              />
                              <button
                                className="secondary small"
                                disabled={busyId === order.id}
                                onClick={() =>
                                  void act(
                                    order.id,
                                    {
                                      action: "assign-rider",
                                      riderName:
                                        riderInputs[order.id]?.name ??
                                        order.restaurantRiderName ??
                                        "",
                                      riderPhone:
                                        riderInputs[order.id]?.phone ??
                                        order.restaurantRiderPhone ??
                                        "",
                                    },
                                    "Rider assigned.",
                                  )
                                }
                              >
                                Assign rider
                              </button>
                              <button
                                className="secondary small"
                                onClick={() => void makeTrackingLink(order.id)}
                              >
                                Tracking link
                              </button>
                            </div>
                            {order.restaurantRiderName && (
                              <p className="muted">
                                Rider: {order.restaurantRiderName} (
                                {order.restaurantRiderPhone})
                              </p>
                            )}
                            {trackingLinks[order.id] && (
                              <p className="break-all">
                                Send your rider this link:{" "}
                                <code>{trackingLinks[order.id]}</code>{" "}
                                <button
                                  className="secondary small"
                                  onClick={() =>
                                    void navigator.clipboard?.writeText(
                                      trackingLinks[order.id],
                                    )
                                  }
                                >
                                  Copy
                                </button>
                              </p>
                            )}
                            <div className="row" style={{ marginTop: 8 }}>
                              <button
                                disabled={
                                  busyId === order.id ||
                                  !order.restaurantRiderName
                                }
                                onClick={() =>
                                  void act(order.id, { action: "handover" })
                                }
                              >
                                Hand over to rider
                              </button>
                            </div>
                          </div>
                        )}
                      {order.status === "ready" &&
                        order.deliveryType === "platform" && (
                          <p className="muted">
                            {order.riderId
                              ? "A FoodBuzz rider is assigned and will pick up from you."
                              : "Waiting for FoodBuzz admin dispatch (nearest online rider)."}
                          </p>
                        )}

                      <div className="row" style={{ marginTop: 10 }}>
                        {renderActions(order)}
                      </div>
                    </div>
                  ))}
                </section>
              );
            })}
          </div>
        </>
      )}
      {page === "menu" && (
        <div className="manage">
          <div className="card">
            <h3>Menu management</h3>
            <div className="row">
              <input
                placeholder="New category name"
                value={newCategory}
                onChange={(e) => setNewCategory(e.target.value)}
              />
              <button
                className="secondary small"
                disabled={!newCategory.trim()}
                onClick={() => void addCategory()}
              >
                Add category
              </button>
            </div>
            <div className="row" style={{ marginTop: 12 }}>
              <label className="field">
                Item name
                <input
                  value={itemName}
                  onChange={(e) => setItemName(e.target.value)}
                  placeholder="e.g. Chicken Biryani"
                />
              </label>
              <label className="field">
                Price (taka)
                <input
                  value={itemPriceTaka}
                  onChange={(e) => setItemPriceTaka(e.target.value)}
                  placeholder="350"
                  inputMode="decimal"
                />
              </label>
              <label className="field">
                Category
                <select
                  value={itemCategoryId}
                  onChange={(e) => setItemCategoryId(e.target.value)}
                >
                  <option value="">None</option>
                  {categories.map((c) => (
                    <option key={c.id} value={c.id}>
                      {c.name}
                    </option>
                  ))}
                </select>
              </label>
              <label className="field">
                Description
                <input
                  value={itemDescription}
                  onChange={(e) => setItemDescription(e.target.value)}
                  placeholder="Optional"
                />
              </label>
              <label className="row">
                <input
                  type="checkbox"
                  checked={itemVeg}
                  onChange={(e) => setItemVeg(e.target.checked)}
                />{" "}
                Veg
              </label>
              <button
                disabled={!itemName.trim()}
                onClick={() => void addItem()}
              >
                Add item
              </button>
            </div>

            <div className="table-scroll">
              <table style={{ marginTop: 12 }}>
                <thead>
                  <tr>
                    <th>Item</th>
                    <th>Category</th>
                    <th>Price</th>
                    <th>Available</th>
                    <th>Actions</th>
                  </tr>
                </thead>
                <tbody>
                  {menuItems.map((item) => (
                    <tr key={item.id}>
                      <td>
                        {item.name}
                        {item.is_veg === 1 ? " 🟢" : ""}
                        {item.description && (
                          <div className="muted">{item.description}</div>
                        )}
                      </td>
                      <td>
                        {categories.find((c) => c.id === item.category_id)
                          ?.name ?? "—"}
                      </td>
                      <td>{formatTaka(item.price_poisha)}</td>
                      <td>{item.is_available === 1 ? "Yes" : "No"}</td>
                      <td>
                        <div className="row">
                          <button
                            className="secondary small"
                            onClick={() =>
                              void patchItem(item.id, {
                                isAvailable: item.is_available !== 1,
                              })
                            }
                          >
                            {item.is_available === 1 ? "Hide" : "Show"}
                          </button>
                          <button
                            className="secondary small"
                            onClick={() => editPrice(item)}
                          >
                            Edit price
                          </button>
                        </div>
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
            {menuItems.length === 0 && (
              <p className="muted">No menu items yet — add your first above.</p>
            )}
          </div>
        </div>
      )}
    </div>
  );
}
