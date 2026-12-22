import { useState } from "react";
import { Bike, Download, ShoppingBag, Store, Wallet } from "lucide-react";
import { formatTaka } from "../api";
import { Metric, exportCSV, useResource } from "../shared";
import { humanize } from "../ui";

type Growth = any;

function delta(current: number, previous: number): string {
  if (!previous) return "—";
  const pct = Math.round(((current - previous) / previous) * 1000) / 10;
  return `${pct > 0 ? "+" : ""}${pct}%`;
}

export default function Growth() {
  const [days, setDays] = useState(30);
  const { data, error } = useResource<Growth>(`/v1/admin/growth?days=${days}`);
  const head = (
    <div>
      <h1>Growth reports</h1>
      <p>Restaurant sales, commission, riders, customers and liabilities · Bangladesh time</p>
    </div>
  );
  if (!data)
    return (
      <>
        {head}
        <p role="status" className={error ? "error" : "loading"}>
          {error || "Loading growth reports…"}
        </p>
      </>
    );
  const r = data.revenue;
  return (
    <>
      <div className="heading between">
        {head}
        <div className="tools">
          <select aria-label="Reporting period" value={days} onChange={(e) => setDays(+e.target.value)}>
            <option value="1">Today</option>
            <option value="7">Last 7 days</option>
            <option value="30">Last 30 days</option>
            <option value="90">Last 90 days</option>
          </select>
        </div>
      </div>

      <div className="metrics">
        <Metric icon={Wallet} label="GMV (delivered)" value={formatTaka(r.gmvPoisha)} detail={<>{delta(r.gmvPoisha, r.previous?.gmvPoisha)} vs previous</>} />
        <Metric icon={Store} label="Commission earned" value={formatTaka(r.commissionPoisha)} detail={<>{delta(r.commissionPoisha, r.previous?.commissionPoisha)} vs previous</>} />
        <Metric icon={ShoppingBag} label="Partner earnings" value={formatTaka(r.partnerEarningsPoisha)} detail={`${r.deliveredOrders} delivered orders`} />
        <Metric icon={Bike} label="Take rate" value={`${r.takeRatePercent}%`} detail={`Fees ${formatTaka(r.deliveryFeesPoisha)} · discounts ${formatTaka(r.discountsPoisha)}`} />
      </div>

      <div className="analytics">
        <section className="card">
          <h2>Order funnel</h2>
          {[
            ["Carts created", data.funnel.cartsCreated],
            ["Orders placed", data.funnel.placed],
            ["Delivered", data.funnel.delivered],
            ["Rejected", data.funnel.rejected],
            ["Cancelled", data.funnel.cancelled],
          ].map(([label, n]) => (
            <div key={label} className="between summary">
              {label}
              <b>{n}</b>
            </div>
          ))}
          <p className="muted">
            Cart→order {data.funnel.cartToOrderPercent ?? "—"}% · delivered {data.funnel.deliveredPercent ?? "—"}% of placed
          </p>
        </section>
        <section className="card">
          <h2>Liabilities & watchlist</h2>
          {[
            ["Wallet outstanding", formatTaka(data.liabilities.walletOutstandingPoisha)],
            ["Loyalty points outstanding", `${data.liabilities.pointsOutstanding} (${formatTaka(data.liabilities.pointsValuePoisha)})`],
            ["Refunds due", `${data.liabilities.refundDueCount} · ${formatTaka(data.liabilities.refundDuePoisha)}`],
            ["Payment claims over 24h", data.liabilities.pendingClaimsAging.over24],
            ["Businesses with no orders", data.zeroOrderBusinesses],
            ["Verified riders inactive 7d+", data.inactiveVerifiedRiders],
          ].map(([label, v]) => (
            <div key={label} className="between summary">
              {label}
              <b>{v}</b>
            </div>
          ))}
        </section>
      </div>

      <section className="card tablecard">
        <div className="between tablehead">
          <h2>Restaurant sales & commission</h2>
          <button
            className="btn"
            disabled={!data.businesses.length}
            onClick={() =>
              exportCSV("businesses", [
                ["Business", "Kind", "Sales BDT", "Commission BDT", "Earnings BDT", "Orders", "Commission %", "Rating", "Prev sales BDT"],
                ...data.businesses.map((b: any) => [b.name, b.kind, b.salesPoisha / 100, b.commissionPoisha / 100, b.earningsPoisha / 100, b.orders, b.commissionPercent, b.ratingAvg, b.previousSalesPoisha / 100]),
              ])
            }
          >
            <Download /> CSV
          </button>
        </div>
        {!data.businesses.length && <p className="empty">No delivered sales in this period.</p>}
        {data.businesses.length > 0 && (
          <div className="tablewrap">
            <table>
              <thead>
                <tr>{["Business", "Sales", "Commission", "Partner earnings", "Orders", "Prep (min)", "Rating", "vs prev"].map((t) => <th key={t}>{t}</th>)}</tr>
              </thead>
              <tbody>
                {data.businesses.map((b: any) => (
                  <tr key={b.id}>
                    <td><b>{b.name}</b><small>{humanize(b.kind)}</small></td>
                    <td>{formatTaka(b.salesPoisha)}</td>
                    <td>{formatTaka(b.commissionPoisha)}<small>{b.commissionPercent}%</small></td>
                    <td>{formatTaka(b.earningsPoisha)}</td>
                    <td>{b.orders}</td>
                    <td>{b.avgPrepMinutes ?? "—"}</td>
                    <td>{b.ratingCount ? `${b.ratingAvg} (${b.ratingCount})` : "—"}</td>
                    <td>{delta(b.salesPoisha, b.previousSalesPoisha)}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </section>

      <div className="analytics">
        <section className="card">
          <div className="between">
            <h2>Rider performance</h2>
            <button
              className="btn compact"
              disabled={!data.riders.length}
              onClick={() =>
                exportCSV("riders", [
                  ["Rider", "Deliveries", "Fees BDT", "COD collected BDT", "COD orders", "Acceptance %"],
                  ...data.riders.map((r: any) => [r.name ?? r.id, r.deliveries, r.feesPoisha / 100, r.codPoisha / 100, r.codOrders, r.acceptanceRate ?? ""]),
                ])
              }
            >
              <Download /> CSV
            </button>
          </div>
          {!data.riders.length && <p>No rider deliveries in this period.</p>}
          {data.riders.map((r: any) => (
            <div key={r.id} className="between summary">
              <span>
                <b>{r.name ?? "Rider"}</b>
                <small>{r.deliveries} deliveries · COD {formatTaka(r.codPoisha)} ({r.codOrders})</small>
              </span>
              <span>
                {formatTaka(r.feesPoisha)}
                <small>{r.acceptanceRate != null ? `${r.acceptanceRate}% acceptance` : ""}</small>
              </span>
            </div>
          ))}
        </section>
        <section className="card">
          <h2>Customers</h2>
          <div className="between summary"><span>New customers</span><b>{data.customers.newCustomers}</b></div>
          <div className="between summary"><span>Repeat customers (2+ orders)</span><b>{data.customers.repeatCustomers}</b></div>
          {data.customers.top.map((c: any) => (
            <div key={c.id} className="between summary">
              <span>
                <b>{c.name ?? c.email}</b>
                <small>{c.email}</small>
              </span>
              <span>{c.orders} · {formatTaka(c.salesPoisha)}</span>
            </div>
          ))}
        </section>
      </div>

      <div className="analytics">
        <section className="card">
          <h2>Coupon ROI & membership</h2>
          {data.promos.map((p: any) => (
            <div key={p.id} className="between summary">
              <span>
                <b>{p.code}</b>
                <small>{humanize(p.type)} · {p.redemptions} redemptions</small>
              </span>
              <span>−{formatTaka(p.discountGivenPoisha)} → {formatTaka(p.revenuePoisha)}</span>
            </div>
          ))}
          {!data.promos.length && <p>No coupon redemptions in this period.</p>}
          <hr />
          <div className="between summary"><span>Active members</span><b>{data.membership.activeNow}</b></div>
          <div className="between summary"><span>New members in period</span><b>{data.membership.newInPeriod}</b></div>
          <div className="between summary"><span>Benefit cost</span><b>{formatTaka(data.membership.benefitCostPoisha)}</b></div>
          <div className="between summary"><span>Member orders / avg value</span><b>{data.membership.memberOrdersInPeriod} · {data.membership.memberAvgOrderPoisha != null ? formatTaka(data.membership.memberAvgOrderPoisha) : "—"}</b></div>
        </section>
        <section className="card">
          <h2>Demand</h2>
          {data.demand.byHour.length > 0 && (
            <div className="between summary">
              <span>Peak hour</span>
              <b>{[...data.demand.byHour].sort((a: any, b: any) => b.orders - a.orders)[0].hour}:00 ({[...data.demand.byHour].sort((a: any, b: any) => b.orders - a.orders)[0].orders} orders)</b>
            </div>
          )}
          {data.businessSplit.map((s: any) => (
            <div key={s.kind} className="between summary">
              <span>{humanize(s.kind)}</span>
              <b>{s.orders} · {formatTaka(s.salesPoisha)}</b>
            </div>
          ))}
          {data.demand.byZone.map((z: any) => (
            <div key={z.zone} className="between summary">
              <span>{z.zone} (business zone)</span>
              <b>{z.orders} · {formatTaka(z.salesPoisha)}</b>
            </div>
          ))}
        </section>
      </div>
    </>
  );
}
