import { useCallback, useEffect, useState } from "react";
import { api, formatTaka, formatTime, friendlyError } from "../api";
import { PaymentPill, StatusPill } from "../ui";

// Orders arrive in the API's camelCase serializer shape (see apps/api/src/routes/orders.ts).
// eslint-disable-next-line @typescript-eslint/no-explicit-any
type AnyOrder = any;
// eslint-disable-next-line @typescript-eslint/no-explicit-any
type AnyRow = any;

export default function PartnerDashboard() {
  const [restaurant, setRestaurant] = useState<AnyRow>(null);
  const [orders, setOrders] = useState<AnyOrder[]>([]);
  const [view, setView] = useState<"active" | "history">("active");
  const [categories, setCategories] = useState<AnyRow[]>([]);
  const [menuItems, setMenuItems] = useState<AnyRow[]>([]);
  const [error, setError] = useState<string | null>(null);
  const [success, setSuccess] = useState<string | null>(null);
  const [busyId, setBusyId] = useState<string | null>(null);
  const [riderInputs, setRiderInputs] = useState<Record<string, { name: string; phone: string }>>({});
  const [trackingLinks, setTrackingLinks] = useState<Record<string, string>>({});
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

  const loadOrders = useCallback(async () => {
    const data = await api.get(`/v1/partner/orders?filter=${view}`);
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
      await Promise.all([loadRestaurant(), loadOrders(), loadMenu()]);
    } catch (e) {
      setError(friendlyError(e instanceof Error ? e.message : "load_failed"));
    }
  }, [loadRestaurant, loadOrders, loadMenu]);

  useEffect(() => {
    void loadAll();
  }, [loadAll]);

  // Light polling for new orders (free-tier friendly; WebSocket push is a later upgrade).
  useEffect(() => {
    const timer = setInterval(() => {
      void loadOrders().catch(() => undefined);
    }, 15000);
    return () => clearInterval(timer);
  }, [loadOrders]);

  // Busy-mode countdown tick (re-render only; no extra requests).
  useEffect(() => {
    const timer = setInterval(() => setNowTick(Date.now()), 30000);
    return () => clearInterval(timer);
  }, []);

  async function act(orderId: string, body: Record<string, unknown>, successText?: string) {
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
        setError("Enter the 6-digit delivery code shown in the customer's order details.");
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
      const data = await api.post(`/v1/partner/orders/${orderId}/tracking-link`, {});
      setTrackingLinks((prev) => ({ ...prev, [orderId]: data.path as string }));
    } catch (e) {
      setError(friendlyError(e instanceof Error ? e.message : "link_failed"));
    }
  }

  async function toggleOpen() {
    if (!restaurant) return;
    setError(null);
    try {
      const data = await api.patch("/v1/partner/restaurant", { isOpen: !restaurant.isOpen });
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
      const data = durationMinutes == null
        ? await api.post("/v1/partner/busy", { enabled: false })
        : await api.post("/v1/partner/busy", { durationMinutes, boostMinutes: 15 });
      setRestaurant(data.restaurant);
      setSuccess(durationMinutes == null ? "Busy mode ended — prep times back to normal." : `Busy mode on for ${durationMinutes} minutes (+15 min prep). It resumes automatically.`);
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
        <button key="accept" disabled={busy || awaitingPayment} onClick={() => void act(order.id, { action: "accept", prepTimeMin: 25 })}>
          Accept
        </button>,
      );
      buttons.push(
        <button
          key="reject"
          className="danger"
          disabled={busy}
          onClick={() => {
            if (window.confirm("Reject this order? The customer will be notified.")) {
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
            Waiting for {order.paymentMethod.toUpperCase()} verification by admin
          </span>,
        );
      }
    }
    if (order.status === "accepted") {
      buttons.push(
        <button key="preparing" disabled={busy} onClick={() => void act(order.id, { action: "preparing" })}>
          Start preparing
        </button>,
      );
    }
    if (order.status === "preparing") {
      buttons.push(
        <button key="ready" disabled={busy} onClick={() => void act(order.id, { action: "ready" })}>
          Mark ready
        </button>,
      );
    }
    if (order.status === "picked_up") {
      buttons.push(
        <button key="otw" disabled={busy} onClick={() => void act(order.id, { action: "on-the-way" })}>
          On the way
        </button>,
      );
    }
    if (order.status === "on_the_way") {
      buttons.push(
        <button key="delivered" disabled={busy} onClick={() => void deliverWithOtp(order)}>
          Mark delivered
        </button>,
      );
    }
    return buttons;
  }

  return (
    <div>
      {error && <p className="error">{error}</p>}
      {success && <p className="success">{success}</p>}

      {restaurant && (
        <div className="card">
          <h3>
            {restaurant.name}{" "}
            <span className={`pill ${restaurant.isOpen ? "s-delivered" : "s-cancelled"}`}>
              {restaurant.isOpen ? "Open" : "Closed"}
            </span>{" "}
            <span className="pill neutral">{restaurant.deliveryMode} delivery</span>{" "}
            {restaurant.isBusy && restaurant.busyUntil > nowTick && (
              <span className="pill s-pending_verification">
                Busy +{restaurant.busyBoostMinutes ?? 15} min • ~{Math.max(1, Math.ceil((restaurant.busyUntil - nowTick) / 60000))} min left
              </span>
            )}
          </h3>
          <p className="muted">
            Commission {restaurant.commissionPercent}% • Rating ★{restaurant.ratingAvg} (
            {restaurant.ratingCount}) • Min order {formatTaka(restaurant.minOrderPoisha)}
            {restaurant.etaMinutes != null && <> • ETA {restaurant.etaMinutes} min{restaurant.isBusy ? " (incl. busy boost)" : ""}</>}
          </p>
          <p className="muted" style={{ marginTop: 0 }}>
            Rush hour? Busy mode adds +15 min to customer ETAs and to prep times on new accepts, then resumes automatically — your open/closed state is untouched.
          </p>
          <div className="row">
            <button className="secondary small" disabled={busyId === "busy-mode"} onClick={() => void toggleOpen()}>
              {restaurant.isOpen ? "Close restaurant" : "Open restaurant"}
            </button>
            {[30, 60, 120].map((mins) => (
              <button key={mins} className="secondary small" disabled={busyId === "busy-mode"} onClick={() => void setBusyMode(mins)}>
                Busy +15 min ({mins}m)
              </button>
            ))}
            {restaurant.isBusy && restaurant.busyUntil > nowTick && (
              <button className="secondary small" disabled={busyId === "busy-mode"} onClick={() => void setBusyMode(null)}>
                End busy now
              </button>
            )}
            <button className="secondary small" onClick={() => void loadAll()}>
              Refresh
            </button>
          </div>
        </div>
      )}

      <div className="tabs">
        <button className={view === "active" ? "active" : ""} onClick={() => setView("active")}>
          Active orders
        </button>
        <button className={view === "history" ? "active" : ""} onClick={() => setView("history")}>
          History
        </button>
      </div>

      {orders.length === 0 && <p className="muted">No orders here right now. New orders appear automatically.</p>}

      {orders.map((order) => (
        <div className="card" key={order.id}>
          <div className="row" style={{ justifyContent: "space-between" }}>
            <strong>
              {order.orderCode} — {order.restaurantName}
            </strong>
            <span className="row" style={{ gap: 6 }}>
              <StatusPill status={order.status} />
              <PaymentPill method={order.paymentMethod} status={order.paymentStatus} />
            </span>
          </div>
          <p className="muted">
            {formatTime(order.placedAt)} • {order.customerName ?? "Customer"} • {order.customerPhone ?? ""} •{" "}
            {order.deliveryType} delivery
            {order.scheduledAt ? ` • Scheduled ${formatTime(order.scheduledAt)}` : ""}
          </p>
          <p style={{ margin: "2px 0" }}>{order.addressText}</p>
          <ul style={{ margin: "6px 0", paddingLeft: 18 }}>
            {(order.items ?? []).map((item: AnyOrder, i: number) => (
              <li key={i}>
                {item.qty} × {item.name} — {formatTaka(item.lineTotalPoisha)}
                {item.modifiers?.length > 0 && (
                  <span className="muted"> ({item.modifiers.map((m: AnyOrder) => m.name).join(", ")})</span>
                )}
                {item.note && <span className="muted"> • Note: {item.note}</span>}
              </li>
            ))}
          </ul>
          <p>
            <strong>Total {formatTaka(order.totalPoisha)}</strong>
            <span className="muted">
              {" "}
              (food {formatTaka(order.subtotalPoisha)} + delivery {formatTaka(order.deliveryFeePoisha)}
              {order.discountPoisha > 0 ? ` − discount ${formatTaka(order.discountPoisha)}` : ""})
            </span>
          </p>

          {order.status === "ready" && order.deliveryType === "restaurant" && (
            <div style={{ marginTop: 8 }}>
              <div className="row">
                <input
                  placeholder="Your rider's name"
                  value={riderInputs[order.id]?.name ?? order.restaurantRiderName ?? ""}
                  onChange={(e) =>
                    setRiderInputs((prev) => ({
                      ...prev,
                      [order.id]: { name: e.target.value, phone: prev[order.id]?.phone ?? "" },
                    }))
                  }
                />
                <input
                  placeholder="Rider phone"
                  value={riderInputs[order.id]?.phone ?? order.restaurantRiderPhone ?? ""}
                  onChange={(e) =>
                    setRiderInputs((prev) => ({
                      ...prev,
                      [order.id]: { name: prev[order.id]?.name ?? "", phone: e.target.value },
                    }))
                  }
                />
                <button
                  className="secondary small"
                  disabled={busyId === order.id}
                  onClick={() =>
                    void act(order.id, {
                      action: "assign-rider",
                      riderName: riderInputs[order.id]?.name ?? order.restaurantRiderName ?? "",
                      riderPhone: riderInputs[order.id]?.phone ?? order.restaurantRiderPhone ?? "",
                    }, "Rider assigned.")
                  }
                >
                  Assign rider
                </button>
                <button className="secondary small" onClick={() => void makeTrackingLink(order.id)}>
                  Tracking link
                </button>
              </div>
              {order.restaurantRiderName && (
                <p className="muted">
                  Rider: {order.restaurantRiderName} ({order.restaurantRiderPhone})
                </p>
              )}
              {trackingLinks[order.id] && (
                <p className="break-all">
                  Send your rider this link: <code>{trackingLinks[order.id]}</code>{" "}
                  <button
                    className="secondary small"
                    onClick={() => void navigator.clipboard?.writeText(trackingLinks[order.id])}
                  >
                    Copy
                  </button>
                </p>
              )}
              <div className="row" style={{ marginTop: 8 }}>
                <button
                  disabled={busyId === order.id || !order.restaurantRiderName}
                  onClick={() => void act(order.id, { action: "handover" })}
                >
                  Hand over to rider
                </button>
              </div>
            </div>
          )}
          {order.status === "ready" && order.deliveryType === "platform" && (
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

      <div className="card">
        <h3>Menu management</h3>
        <div className="row">
          <input
            placeholder="New category name"
            value={newCategory}
            onChange={(e) => setNewCategory(e.target.value)}
          />
          <button className="secondary small" disabled={!newCategory.trim()} onClick={() => void addCategory()}>
            Add category
          </button>
        </div>
        <div className="row" style={{ marginTop: 12 }}>
          <label className="field">
            Item name
            <input value={itemName} onChange={(e) => setItemName(e.target.value)} placeholder="e.g. Chicken Biryani" />
          </label>
          <label className="field">
            Price (taka)
            <input value={itemPriceTaka} onChange={(e) => setItemPriceTaka(e.target.value)} placeholder="350" inputMode="decimal" />
          </label>
          <label className="field">
            Category
            <select value={itemCategoryId} onChange={(e) => setItemCategoryId(e.target.value)}>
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
            <input value={itemDescription} onChange={(e) => setItemDescription(e.target.value)} placeholder="Optional" />
          </label>
          <label className="row">
            <input type="checkbox" checked={itemVeg} onChange={(e) => setItemVeg(e.target.checked)} /> Veg
          </label>
          <button disabled={!itemName.trim()} onClick={() => void addItem()}>
            Add item
          </button>
        </div>

        <div className="table-scroll"><table style={{ marginTop: 12 }}>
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
                  {item.description && <div className="muted">{item.description}</div>}
                </td>
                <td>{categories.find((c) => c.id === item.category_id)?.name ?? "—"}</td>
                <td>{formatTaka(item.price_poisha)}</td>
                <td>{item.is_available === 1 ? "Yes" : "No"}</td>
                <td>
                  <div className="row">
                    <button className="secondary small" onClick={() => void patchItem(item.id, { isAvailable: item.is_available !== 1 })}>
                      {item.is_available === 1 ? "Hide" : "Show"}
                    </button>
                    <button className="secondary small" onClick={() => editPrice(item)}>
                      Edit price
                    </button>
                  </div>
                </td>
              </tr>
            ))}
          </tbody>
        </table></div>
        {menuItems.length === 0 && <p className="muted">No menu items yet — add your first above.</p>}
      </div>
    </div>
  );
}
