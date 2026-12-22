import { useState } from "react";
import { ChevronRight, Download, Search } from "lucide-react";
import { api, formatTime, formatTaka, friendlyError } from "../api";
import { Drawer, exportCSV, useResource } from "../shared";
import { StatusPill, humanize } from "../ui";
export type Order = {
  id: string;
  orderCode: string;
  placedAt: number;
  customerName: string | null;
  customerPhone: string | null;
  restaurantName: string;
  status: string;
  totalPoisha: number;
  paymentMethod: string;
  paymentStatus: string;
  addressText: string;
  deliveryType: string;
  riderId: string | null;
  riderName: string | null;
  restaurantRiderName: string | null;
  scheduledAt: number | null;
  routing?: { intervention_at: number | null; resolved_at: number | null };
  items: {
    name: string;
    qty: number;
    lineTotalPoisha: number;
    note: string | null;
  }[];
};
function Detail({ order, refresh }: { order: Order; refresh?: () => void }) {
  const [busyId, busy] = useState(""),
    [error, setError] = useState(""),
    [choose, setChoose] = useState(false);
  const riders = useResource<{
    items: { id: string; name: string; isOnline: boolean; workload: number }[];
  }>(choose ? `/v1/admin/riders/available-for-order/${order.id}` : null);
  async function act(id: string, run: () => Promise<unknown>, message: string) {
    busy(id);
    setError("");
    try {
      await run();
      refresh?.();
    } catch (e) {
      setError(friendlyError(e instanceof Error ? e.message : "action_failed"));
    } finally {
      busy("");
    }
  }
  return (
    <>
      <p>{formatTime(order.placedAt)} · Bangladesh</p>
      <h3>{order.restaurantName}</h3>
      <StatusPill status={order.status} />
      <h3>Delivery</h3>
      <b>
        {order.customerName} · {order.customerPhone}
      </b>
      <p>{order.addressText}</p>
      <p>
        {humanize(order.deliveryType)} ·{" "}
        {order.riderName ||
          order.restaurantRiderName ||
          (order.riderId ? "Assigned" : "No rider assigned")}
      </p>
      {order.scheduledAt && <p>Scheduled {formatTime(order.scheduledAt)}</p>}
      <h3>Items</h3>
      {order.items.map((item, i) => (
        <div className="between summary" key={i}>
          <span>
            {item.qty} × {item.name}
            <small>{item.note}</small>
          </span>
          {formatTaka(item.lineTotalPoisha)}
        </div>
      ))}
      <div className="between summary">
        <b>Order total</b>
        <strong>{formatTaka(order.totalPoisha)}</strong>
      </div>
      <p>
        {order.paymentMethod.toUpperCase()} · {humanize(order.paymentStatus)}
      </p>
      {refresh ? (
        <>
          <h3>Manage order</h3>
          {error && <p className="error">{error}</p>}
          <div className="manage row">
            {order.deliveryType === "platform" &&
              ["accepted", "ready", "preparing"].includes(order.status) && (
                <button onClick={() => setChoose(!choose)}>Choose rider</button>
              )}
            {choose &&
              (riders.data ? (
                <select
                  aria-label="Assign rider"
                  disabled={!!busyId}
                  value=""
                  onChange={(e) => {
                    const riderId = e.target.value;
                    if (riderId && confirm("Assign this rider?"))
                      void act(
                        order.id,
                        () =>
                          api.post(
                            `/v1/admin/orders/${order.id}/assign-rider`,
                            { riderId, expectedRiderId: order.riderId },
                          ),
                        "Assigned",
                      );
                  }}
                >
                  <option value="">Select rider</option>
                  {riders.data.items.map((r) => (
                    <option value={r.id} key={r.id}>
                      {r.name} · {r.isOnline ? "Online" : "Offline"} ·{" "}
                      {r.workload} jobs
                    </option>
                  ))}
                </select>
              ) : (
                <p>{riders.error || "Loading riders…"}</p>
              ))}
            {order.routing &&
              !order.routing.resolved_at &&
              order.status === "placed" && (
                <button
                  className="small secondary"
                  disabled={busyId === order.id}
                  onClick={() =>
                    void act(
                      order.id,
                      () =>
                        api.post(
                          `/v1/admin/orders/${order.id}/routing/remind`,
                          {},
                        ),
                      "Restaurant reminder sent.",
                    )
                  }
                >
                  Remind restaurant
                </button>
              )}
            {order.routing?.intervention_at && !order.routing?.resolved_at && (
              <button
                className="small"
                disabled={busyId === order.id}
                onClick={() =>
                  void act(
                    order.id,
                    () =>
                      api.post(`/v1/admin/orders/${order.id}/routing/resolve`, {
                        note: "Reviewed by admin",
                      }),
                    "Intervention marked resolved.",
                  )
                }
              >
                Resolve alert
              </button>
            )}
            {order.deliveryType === "platform" &&
              ["accepted", "preparing", "ready"].includes(order.status) &&
              !order.riderId && (
                <button
                  className="small"
                  disabled={busyId === order.id}
                  onClick={() =>
                    void act(
                      order.id,
                      () =>
                        api.post(
                          `/v1/admin/orders/${order.id}/auto-dispatch`,
                          {},
                        ),
                      "Nearest rider assigned.",
                    )
                  }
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
                    if (
                      window.confirm(
                        `Reset the delivery code for ${order.orderCode}? The customer will see the new code in their order details.`,
                      )
                    ) {
                      void act(
                        order.id,
                        async () => {
                          const data = await api.post(
                            `/v1/admin/orders/${order.id}/delivery-otp/reset`,
                            {},
                          );
                          window.alert(
                            `New delivery code for ${order.orderCode}: ${data.deliveryOtp}`,
                          );
                        },
                        "Delivery code reset.",
                      );
                    }
                  }}
                >
                  Reset delivery code
                </button>
                <button
                  className="danger small"
                  disabled={busyId === order.id}
                  onClick={() => {
                    const reason = window.prompt(`Cancel order ${order.orderCode}? Enter a reason to confirm.`);
                    if (reason?.trim()) {
                      void act(
                        order.id,
                        () =>
                          api.post(`/v1/admin/orders/${order.id}/cancel`, { reason: reason.trim() }),
                        "Order cancelled.",
                      );
                    }
                  }}
                >
                  Cancel
                </button>
              </>
            )}
          </div>
        </>
      ) : (
        <a
          className="btn solid"
          href={`#orders?q=${encodeURIComponent(order.orderCode)}`}
        >
          Manage order
        </a>
      )}
    </>
  );
}
export function OrderList({
  orders,
  refresh,
}: {
  orders: Order[];
  refresh?: () => void;
}) {
  const [selected, select] = useState<Order>();
  if (!orders.length) return <p className="empty">No matching orders.</p>;
  return (
    <>
      <div className="tablewrap">
        <table>
          <thead>
            <tr>
              {[
                "Order ID",
                "Customer",
                "Business",
                "Amount",
                "Payment",
                "Status",
                "Placed",
                "",
              ].map((t) => (
                <th key={t}>{t}</th>
              ))}
            </tr>
          </thead>
          <tbody>
            {orders.map((o) => (
              <tr data-order key={o.id} onClick={() => select(o)}>
                <td>
                  <button className="text">{o.orderCode}</button>
                </td>
                <td>{o.customerName || "—"}</td>
                <td>{o.restaurantName}</td>
                <td>
                  <b>{formatTaka(o.totalPoisha)}</b>
                </td>
                <td>
                  {o.paymentMethod.toUpperCase()}
                  <small>{humanize(o.paymentStatus)}</small>
                </td>
                <td>
                  <StatusPill status={o.status} />
                  {!!o.routing?.intervention_at && !o.routing.resolved_at && (
                    <small>Intervention needed</small>
                  )}
                </td>
                <td>{formatTime(o.placedAt)}</td>
                <td>
                  <ChevronRight />
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      <div className="mobilelist">
        {orders.map((o) => (
          <button key={o.id} onClick={() => select(o)}>
            <span className="between">
              <b>{o.orderCode}</b>
              <StatusPill status={o.status} />
            </span>
            <span className="between">
              {o.customerName}
              <b>{formatTaka(o.totalPoisha)}</b>
            </span>
            <small className="between">
              {o.restaurantName} · {formatTime(o.placedAt)} ·{" "}
              {o.paymentMethod.toUpperCase()}
            </small>
          </button>
        ))}
      </div>
      {selected && (
        <Drawer title={selected.orderCode} close={() => select(undefined)}>
          <Detail
            order={selected}
            refresh={
              refresh &&
              (() => {
                select(undefined);
                refresh();
              })
            }
          />
        </Drawer>
      )}
    </>
  );
}
export default function Orders({
  initialQuery,
  dispatch,
}: {
  initialQuery: string;
  dispatch: boolean;
}) {
  const [q, setQ] = useState(initialQuery),
    [term, setTerm] = useState(q),
    [status, setStatus] = useState(dispatch ? "ready" : ""),
    [payment, setPayment] = useState(""),
    [page, setPage] = useState(0),
    [version, setVersion] = useState(0);
  const { data, error } = useResource<{ items: Order[]; more: boolean }>(
    "/v1/admin/orders?" +
      new URLSearchParams({
        q,
        status,
        payment,
        deliveryType: dispatch ? "platform" : "",
        page: String(page),
        limit: "25",
      }),
    version,
  );
  return (
    <>
      <div className="heading between">
        <div>
          <h1>{dispatch ? "Dispatch" : "Orders"}</h1>
          {dispatch ? (
            <p>
              Open a platform order to assign a rider.{" "}
              <a className="text" href="#dispatch-settings">
                Routing settings →
              </a>
            </p>
          ) : (
            <p>Manage store orders and dispatch riders.</p>
          )}
        </div>
        <button
          className="btn solid"
          disabled={!data?.items.length}
          onClick={() =>
            exportCSV("orders", [
              [
                "Order",
                "Customer",
                "Business",
                "Status",
                "Amount BDT",
                "Method",
                "Payment",
                "Placed UTC",
              ],
              ...data!.items.map((o) => [
                o.orderCode,
                o.customerName ?? "",
                o.restaurantName,
                o.status,
                o.totalPoisha / 100,
                o.paymentMethod,
                o.paymentStatus,
                new Date(o.placedAt).toISOString(),
              ]),
            ])
          }
        >
          <Download />
          Export page
        </button>
      </div>
      <section className="card tablecard">
        <div className="tabs">
          {(dispatch
            ? [
                "ready",
                "preparing",
                "accepted",
                "placed",
                "picked_up",
                "on_the_way",
              ]
            : [
                "",
                "placed",
                "accepted",
                "preparing",
                "ready",
                "picked_up",
                "on_the_way",
                "delivered",
                "cancelled",
                "rejected",
              ]
          ).map((s) => (
            <button
              className={s === status ? "active" : ""}
              key={s}
              onClick={() => {
                setStatus(s);
                setPage(0);
              }}
            >
              {s ? humanize(s) : "All orders"}
            </button>
          ))}
        </div>
        <form
          className="filters"
          onSubmit={(e) => {
            e.preventDefault();
            setQ(term.trim());
            setPage(0);
          }}
        >
          <label className="search">
            <Search />
            <input
              placeholder="Order, customer, phone or business"
              value={term}
              maxLength={100}
              onChange={(e) => setTerm(e.target.value)}
            />
          </label>
          <button className="btn">Search</button>
          <div className="fill" />
          <select
            aria-label="Payment method"
            value={payment}
            onChange={(e) => {
              setPayment(e.target.value);
              setPage(0);
            }}
          >
            <option value="">All payments</option>
            {["cod", "bkash", "nagad", "wallet"].map((p) => (
              <option key={p} value={p}>
                {p.toUpperCase()}
              </option>
            ))}
          </select>
        </form>
        {data ? (
          <OrderList
            orders={data.items}
            refresh={() => setVersion((v) => v + 1)}
          />
        ) : (
          <p className="empty">{error || "Loading orders…"}</p>
        )}
        <div className="tablefoot between">
          <button
            className="btn"
            disabled={!page}
            onClick={() => setPage(page - 1)}
          >
            Previous
          </button>
          Page {page + 1}
          <button
            className="btn"
            disabled={!data?.more}
            onClick={() => setPage(page + 1)}
          >
            Next
          </button>
        </div>
      </section>
    </>
  );
}
