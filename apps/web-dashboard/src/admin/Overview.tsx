import { useState } from "react";
import {
  ArrowRight,
  Bike,
  Check,
  Download,
  Plus,
  ShoppingBag,
  Users,
  Wallet,
} from "lucide-react";
import { formatTaka } from "../api";
import { Metric, useResource, exportCSV, LaunchNotice } from "../shared";
import { OrderList, type Order } from "./Orders";
import { humanize } from "../ui";

type Totals = {
  currentPeriod: number;
  revenue: number;
  orders: number;
  customers: number;
};
type Report = {
  launchAt?: number;
  comparable?: boolean;
  reportStart?: number;
  start: number;
  now: number;
  days: number;
  series: (Omit<Totals, "customers"> & { bucket: number; status: string })[];
  totals: Totals[];
  queue: {
    online: number;
    claims: number;
    funding: number;
    interventions: number;
  };
  top: { name: string; orders: number }[];
};
const palette = [
  "#930836",
  "#ff952b",
  "#8b68cb",
  "#27aa8c",
  "#d8cdd2",
  "#3680ba",
  "#bc5246",
  "#7a6271",
  "#cc86b1",
];
function delta(n: number, prior: number) {
  if (!prior) return prior === n ? "No change" : "No prior activity";
  const change = (100 * (n - prior)) / prior;
  return (
    <>
      <span className={change >= 0 ? "trend" : "down"}>
        {change >= 0 ? "↗" : "↘"} {Math.abs(change).toFixed(1)}%
      </span>{" "}
      vs prior period
    </>
  );
}
function Chart({
  comparable,
  values,
  prior,
  labels,
}: {
  comparable: boolean;
  values: number[];
  prior: number[];
  labels: string[];
}) {
  const [showPrior, setCompare] = useState(true);
  const compare = comparable && showPrior;
  const ceiling = Math.max(
    400,
    Math.ceil(Math.max(...values, ...(compare ? prior : [])) / 400) * 400,
  );
  const x = (i: number) => 8 + (i * 584) / Math.max(1, values.length - 1);
  const y = (v: number) => 184 - (174 * v) / ceiling;
  function line(arr: number[]) {
    return arr
      .map((v, i) =>
        i
          ? `C${(x(i - 1) + x(i)) / 2},${y(arr[i - 1])} ${(x(i - 1) + x(i)) / 2},${y(v)} ${x(i)},${y(v)}`
          : `M${x(0)},${y(v)}`,
      )
      .join(" ");
  }
  const positions = Array.from({ length: Math.min(6, values.length) }, (_, i) =>
    Math.round(
      (i * (values.length - 1)) / Math.max(1, Math.min(6, values.length) - 1),
    ),
  );
  return (
    <section className="card">
      <div className="between">
        <h2>Revenue overview</h2>
        <button
          className="btn compact"
          aria-pressed={compare}
          disabled={!comparable}
          onClick={() => setCompare(!compare)}
        >
          {compare ? <Check /> : <Plus />} Compare
        </button>
      </div>
      <div className="legend">
        <span>
          <i />
          Paid orders
        </span>
        {compare && (
          <span>
            <i />
            Prior period
          </span>
        )}
      </div>
      <div className="chartarea">
        <div className="scale">
          {[4, 3, 2, 1, 0].map((n) => (
            <small key={n}>
              ৳
              {Intl.NumberFormat("en", { notation: "compact" }).format(
                (ceiling * n) / 400,
              )}
            </small>
          ))}
        </div>
        <svg
          className="plot"
          viewBox="0 0 600 194"
          preserveAspectRatio="none"
          role="img"
          aria-label="Paid order value in Bangladesh time"
        >
          <defs>
            <linearGradient id="shade" x2="0" y2="1">
              <stop stopColor="#a7093b" stopOpacity=".19" />
              <stop offset="1" stopColor="#a7093b" stopOpacity="0" />
            </linearGradient>
          </defs>
          {[0, 1, 2, 3, 4].map((i) => (
            <path
              key={i}
              d={`M0 ${10 + i * 43.5}h600`}
              stroke="var(--line)"
              strokeDasharray="4 4"
            />
          ))}
          <path d={`${line(values)}V184H8Z`} fill="url(#shade)" />
          {compare && (
            <path
              d={line(prior)}
              stroke="#e59b38"
              strokeWidth={2}
              strokeDasharray="6 6"
              fill="none"
            />
          )}
          <path
            d={line(values)}
            fill="none"
            stroke="var(--wine)"
            strokeWidth="3"
          />
          {values.map((v, i) => (
            <circle
              key={i}
              cx={x(i)}
              cy={y(v)}
              r={i === values.length - 1 ? 5 : 3}
              fill="var(--wine)"
            >
              <title>
                {labels[i]} · {formatTaka(v)}
              </title>
            </circle>
          ))}
        </svg>
        <div className="axis">
          {positions.map((i) => (
            <small key={i}>{labels[i]}</small>
          ))}
        </div>
      </div>
    </section>
  );
}

export default function Overview({ name }: { name: string }) {
  const [days, setDays] = useState(1);
  const { data, error } = useResource<Report>(
    `/v1/admin/dashboard?days=${days}`,
  );
  const recent = useResource<{ items: Order[] }>("/v1/admin/orders?limit=5");
  const hour = Number(
    new Intl.DateTimeFormat("en-GB", {
      hour: "numeric",
      hourCycle: "h23",
      timeZone: "Asia/Dhaka",
    }).format(new Date()),
  );
  const period = days === 1 ? "today" : `over the last ${days} days`;
  const head = (
    <div>
      <h1>
        Good {hour < 12 ? "morning" : hour < 17 ? "afternoon" : "evening"},{" "}
        {name}
      </h1>
      <p>Here’s how FoodBuzz is doing {period} · Bangladesh time</p>
    </div>
  );
  if (!data)
    return (
      <>
        {head}
        <p role="status" className={error ? "error" : "loading"}>
          {error || "Loading your dashboard…"}
        </p>
      </>
    );
  const { queue, totals, series, start, now } = data;
  const comparable = data.comparable !== false;
  const zero = { orders: 0, revenue: 0, customers: 0 },
    current = totals.find((v) => v.currentPeriod) ?? zero,
    previous = totals.find((v) => !v.currentPeriod) ?? zero;
  const step = days === 1 ? 3600000 : 86400000;
  const points = Array.from(
    { length: 1 + Math.floor((now - start) / step) },
    (_, i) => ({
      label: new Date(Math.max(data.reportStart ?? start, start + i * step)).toLocaleString("en-GB", {
        timeZone: "Asia/Dhaka",
        ...(days === 1
          ? { hour: "numeric", minute: "2-digit", hour12: true }
          : { day: "numeric", month: "short" }),
      }),
      revenue: 0,
      orders: 0,
      prior: 0,
    }),
  );
  const counts: Record<string, number> = {};
  for (const row of series) {
    const pt = points[row.bucket];
    if (row.currentPeriod) {
      pt.revenue += row.revenue;
      pt.orders += row.orders;
      counts[row.status] = (counts[row.status] ?? 0) + row.orders;
    } else pt.prior += row.revenue;
  }
  let offset = 0;
  const slices = Object.entries(counts)
    .sort((a, b) => b[1] - a[1])
    .map(([status, n], i) => {
      const size = (100 * n) / current.orders;
      const slice = {
        status,
        n,
        size,
        color: palette[i % palette.length],
        offset,
      };
      offset += size;
      return slice;
    });
  const revenue = points.map((p) => p.revenue);
  return (
    <>
      <div className="heading between">
        {head}
        <div className="tools">
          <select
            aria-label="Reporting period"
            value={days}
            onChange={(e) => setDays(+e.target.value)}
          >
            <option value="1">Today</option>
            <option value="7">Last 7 days</option>
            <option value="30">Last 30 days</option>
          </select>
          <button
            className="btn solid"
            onClick={() =>
              exportCSV("report", [
                ["Bangladesh time", "Orders", "Paid BDT", "Prior paid BDT"],
                ...points.map((p) => [
                  p.label,
                  p.orders,
                  p.revenue / 100,
                  comparable ? p.prior / 100 : "",
                ]),
              ])
            }
          >
            <Download />
            Export report
          </button>
        </div>
      </div>
      <LaunchNotice launchAt={data.launchAt} />
      <div className="metrics">
        <Metric
          icon={Wallet}
          label="Paid revenue"
          value={formatTaka(current.revenue)}
          series={revenue}
          detail={comparable ? delta(current.revenue, previous.revenue) : "No full prior period"}
        />
        <Metric
          icon={ShoppingBag}
          label="Total orders"
          value={current.orders}
          series={points.map((p) => p.orders)}
          detail={comparable ? delta(current.orders, previous.orders) : "No full prior period"}
        />
        <Metric
          icon={Users}
          label="Customers"
          value={current.customers}
          detail={comparable ? delta(current.customers, previous.customers) : "No full prior period"}
        />
        <Metric
          icon={Bike}
          label="Active riders"
          value={queue.online}
          detail={
            <a className="text" href="#map">
              Open live map <ArrowRight />
            </a>
          }
        />
      </div>
      <div className="analytics">
        <Chart
          comparable={comparable}
          values={revenue}
          prior={points.map((p) => p.prior)}
          labels={points.map((p) => p.label)}
        />
        <section className="card">
          <div className="between">
            <h2>Order status</h2>
            <span className="live">
              As of{" "}
              {new Date(now).toLocaleTimeString("en-GB", {
                hour: "2-digit",
                minute: "2-digit",
                timeZone: "Asia/Dhaka",
              })}
            </span>
          </div>
          <div className="piezone">
            <div className="pie">
              <svg viewBox="0 0 160 160" aria-hidden="true">
                <circle
                  cx="80"
                  cy="80"
                  r="68"
                  stroke="var(--line)"
                  strokeWidth="18"
                  fill="none"
                />
                {slices.map((s) => (
                  <circle
                    key={s.status}
                    cx="80"
                    cy="80"
                    r="68"
                    pathLength="100"
                    transform="rotate(-90 80 80)"
                    fill="none"
                    stroke={s.color}
                    strokeWidth="19"
                    strokeDasharray={`${s.size - Math.min(s.size * 0.1, 0.6)} 100`}
                    strokeDashoffset={-s.offset}
                  />
                ))}
              </svg>
              <div>
                <strong>{current.orders}</strong>
                <small>Orders</small>
              </div>
            </div>
            <div className="breakdown">
              {!slices.length && <p>No orders in this period.</p>}
              {slices.map((s) => (
                <div className="between" key={s.status}>
                  <span className="label">
                    <i className="dot" style={{ color: s.color }} />
                    {humanize(s.status)}
                  </span>
                  <b>{s.n}</b>
                </div>
              ))}
            </div>
          </div>
          <div className="footline between">
            Delivery completion{" "}
            <b>
              {current.orders
                ? `${(((counts.delivered ?? 0) * 100) / current.orders).toFixed(1)}% delivered`
                : "—"}
            </b>
          </div>
        </section>
      </div>
      <section className="card tablecard">
        <div className="between tablehead">
          <h2>Recent orders</h2>
          <a className="text" href="#orders">
            View all orders <ArrowRight />
          </a>
        </div>
        {recent.data ? (
          <OrderList orders={recent.data.items} />
        ) : (
          <p className="empty">{recent.error || "Loading orders…"}</p>
        )}
      </section>
      <div className="analytics">
        <section className="card">
          <h2>Top businesses</h2>
          {data.top.length === 0 && <p>No completed orders in this period.</p>}
          {data.top.map((v, i) => (
            <div key={i} className="between summary">
              <b>{v.name}</b>
              <small>{v.orders} delivered</small>
            </div>
          ))}
        </section>
        <section className="card">
          <h2>Needs attention</h2>
          {[
            ["payments", "Pending claims", queue.claims],
            ["wallet", "Wallet requests", queue.funding],
            ["orders", "Dispatch alerts", queue.interventions],
          ].map(([key, label, value]) => (
            <a href={`#${key}`} key={key} className="between summary">
              {label}
              <b>{value}</b>
            </a>
          ))}
        </section>
      </div>
    </>
  );
}
