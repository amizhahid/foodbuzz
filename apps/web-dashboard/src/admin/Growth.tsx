import { useState } from "react";
import PartnerWallet from "../PartnerWallet";
import { Bike, Download, ShoppingBag, Store, Wallet } from "lucide-react";
import { api, formatTaka, formatTime } from "../api";
import { Metric, exportCSV, useResource, LaunchNotice } from "../shared";
import { humanize } from "../ui";

type Growth = any;

type Account = { id: string; name: string | null; codOutstandingPoisha: number; codDepositedPoisha: number;
  collectedPoisha: number; riderCreditPoisha: number; feeCreditsPoisha: number; paidPoisha: number };
type Transfer = { id:string; method:string; reference:string; sender:string; destination:string; name:string; riderId:string; amountPoisha:number; createdAt:number };
type Statement = { entries: { kind:string; reference:string; createdAt:number; amountPoisha:number }[] };
const settlement = "/v1/admin/rider-settlement";
type Deposit = { id: string; amountPoisha: number; receipt: string; createdAt: number; recordedBy: string };

function CashLedger({ accounts, revision, refresh }: { accounts: Account[]; revision: number; refresh: () => void }) {
  const [selected, select] = useState("");
  const [busy, setBusy] = useState(false);
  const [message, notify] = useState("");
  const rider = accounts.find(r => r.id === selected);
  const path = rider ? `/v1/admin/riders/${encodeURIComponent(rider.id)}/cod-deposits` : null;
  const history = useResource<{ items: Deposit[] }>(path, revision);
  const queue = useResource<{ version:number; limitPoisha:number; pending:Transfer[] }>(settlement,revision);
  const ledger = useResource<Statement>(rider ? `${settlement}/riders/${encodeURIComponent(rider.id)}` : null,revision);
  const payout = (rider?.riderCreditPoisha ?? 0)>0;
  async function update(route:string, body:object) {
    setBusy(true);
    try {
      await api.post(settlement+route,body);
      notify("Settlement updated.");
      refresh();
    } catch {
      notify("Not confirmed. Refresh and check the payment, limit or transaction ID before retrying.");
    } finally { setBusy(false); }
  }
  return <section className="card">
    <div className="between"><h2>Rider settlements</h2><button className="btn compact" disabled={busy} onClick={refresh}>Refresh</button></div>
    <p>New delivery fees reduce COD owed. Earlier deliveries remain gross. Check historic receipts first.</p>
    <p role="status">{message || queue.error}</p>
    {queue.data && <>
      <form key={queue.data.version} onSubmit={e=>{
        e.preventDefault();
        const limitPoisha=Math.round(Number(new FormData(e.currentTarget).get("limit"))*100);
        if(window.confirm(limitPoisha ? `Pause new COD assignments for all riders owing ${formatTaka(limitPoisha)} or more?` : "Disable the COD limit for all riders?"))
          void update("/limit",{version:queue.data!.version,limitPoisha});
      }}>
        <label>Pause new COD assignments at (৳) · 0 disables
          <input type="number" name="limit" required min="0" max="1000000" step="0.01" defaultValue={queue.data.limitPoisha/100}/>
        </label>
        <button disabled={busy} className="btn compact">Save limit</button>
      </form>
      <h3>Transfers awaiting verification ({queue.data.pending.length})</h3>
      {queue.data.pending.map(t=><div key={t.id} className="summary">
        <b>{t.name} · {t.riderId} · {formatTaka(t.amountPoisha)}</b>
        <p>{t.method} · {t.sender} → {t.destination} · {formatTime(t.createdAt)} · {t.reference}</p>
        <button className="btn compact" disabled={busy} onClick={()=>{
          const verifiedReference=window.prompt(`Verify ${formatTaka(t.amountPoisha)} from ${t.sender} in the receiving account, then enter the transaction ID from the provider.`);
          if(verifiedReference?.trim()) void update(`/transfers/${t.id}`,{status:"approved",verifiedReference});
        }}>Verify receipt</button>{" "}
        <button className="danger small" disabled={busy} onClick={()=>{
          const reason=window.prompt("Reason for rejection (visible to rider)");
          if(reason?.trim()) void update(`/transfers/${t.id}`,{status:"rejected",reason});
        }}>Reject</button>
      </div>)}
    </>}
    <select aria-label="COD rider" value={rider?.id ?? ""} disabled={busy}
      onChange={e => { select(e.target.value); notify(""); }}>
      <option value="">{accounts.length ? "Choose rider" : "No COD activity"}</option>
      {accounts.map(r => <option key={r.id} value={r.id}>
        {r.name ?? "Rider"} · {r.id} · {r.riderCreditPoisha ? `${formatTaka(r.riderCreditPoisha)} payable to rider` : `${formatTaka(r.codOutstandingPoisha)} outstanding`}
      </option>)}
    </select>
    {rider && path && <div key={rider.id}>
      <p>COD {formatTaka(rider.collectedPoisha)} · Fees credited {formatTaka(rider.feeCreditsPoisha)} · Payouts {formatTaka(rider.paidPoisha)}</p>
      <p>Deposited {formatTaka(rider.codDepositedPoisha)} · {payout ? "FoodBuzz owes rider" : "Rider owes FoodBuzz"} <b>{formatTaka(payout ? rider.riderCreditPoisha : rider.codOutstandingPoisha)}</b></p>
      {(payout || rider.codOutstandingPoisha > 0) && <form key={String(payout)} onSubmit={async e => {
        e.preventDefault();
        const form = e.currentTarget;
        const fields = new FormData(form);
        const amountPoisha = Math.round(Number(fields.get("amount")) * 100);
        const receipt = String(fields.get("receipt")).trim().toUpperCase();
        if (busy || !window.confirm(`Confirm ${payout ? "money already paid to" : "cash received from"} ${rider.name ?? rider.id}: ${formatTaka(amountPoisha)} · receipt ${receipt}?`)) return;
        setBusy(true);
        notify("");
        try {
          await api.post(payout ? `${settlement}/riders/${encodeURIComponent(rider.id)}/payout` : path, { amountPoisha, receipt });
          form.reset();
          notify(`Receipt ${receipt} recorded.`);
          refresh();
        } catch (err) {
          const code = err instanceof Error ? err.message : "";
          notify(code === "receipt_already_used" ? "This receipt belongs to a different entry."
            : code === "exceeds_cod_balance" ? "Amount exceeds the current balance. Refresh and check receipts."
            : "Could not confirm entry. Check history and retry with the same receipt.");
        } finally { setBusy(false); }
      }}>
        <label>{payout ? "Already paid to rider" : "Cash received"} (৳)<input required name="amount" type="number" min="0.01" step="0.01"
          max={Math.min(1000000, (payout ? rider.riderCreditPoisha : rider.codOutstandingPoisha) / 100)} disabled={busy} /></label>
        <label>Unique receipt number<input required name="receipt" pattern="[A-Za-z0-9][A-Za-z0-9\/\-]{2,63}"
          title="3–64 letters, numbers, slashes or hyphens" disabled={busy} /></label>
        <button className="btn compact" disabled={busy || !history.data}>{payout?"Record payout":"Record deposit"}</button>
      </form>}
      <h3>Statement · latest 100 entries</h3>
      {ledger.error}
      {ledger.data && <button className="btn compact" onClick={()=>exportCSV("rider-statement",[
        ["Rider","Time (UTC)","Kind","Reference","Change in amount owed to FoodBuzz (BDT)"],
        ...ledger.data!.entries.map(x=>[rider.id,new Date(x.createdAt).toISOString(),x.kind,x.reference,x.amountPoisha/100])
      ])}>Download CSV</button>}
      {ledger.data?.entries.map(x=><div className="between summary" key={`${x.kind}-${x.reference}`}>
        <span>{humanize(x.kind)} · {x.reference}<small>{formatTime(x.createdAt)}</small></span>
        <b>{x.amountPoisha<0?"−":"+"}{formatTaka(Math.abs(x.amountPoisha))}</b>
      </div>)}
      <h3>Latest 100 receipts</h3>
      {history.error || (history.data?.items.length === 0 && <p>No receipts recorded.</p>)}
      {history.data?.items.map(item => <div key={item.id} className="between summary">
        <span>{item.receipt}<small>{formatTime(item.createdAt)} · Admin {item.recordedBy}</small></span>
        <b>{formatTaka(item.amountPoisha)}</b>
      </div>)}
    </div>}
  </section>;
}

function delta(current: number, previous: number): string {
  if (!previous) return "—";
  const pct = Math.round(((current - previous) / previous) * 1000) / 10;
  if (Math.abs(pct) > 999) return "—";
  return `${pct > 0 ? "+" : ""}${pct}%`;
}

export default function Growth() {
  const [days, setDays] = useState(30);
  const [revision, revise] = useState(0);
  const { data, error } = useResource<Growth>(`/v1/admin/growth?days=${days}`, revision);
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

      <LaunchNotice launchAt={data.launchAt} />
      <div className="metrics">
        <Metric icon={Wallet} label="GMV (delivered)" value={formatTaka(r.gmvPoisha)} detail={<>{delta(r.gmvPoisha, r.previous?.gmvPoisha)} vs previous</>} />
        <Metric icon={Store} label="Commission earned" value={formatTaka(r.commissionPoisha)} detail={<>{delta(r.commissionPoisha, r.previous?.commissionPoisha)} vs previous</>} />
        <Metric icon={ShoppingBag} label="Partner earnings" value={formatTaka(r.partnerEarningsPoisha)} detail={`${r.deliveredOrders} delivered orders`} />
        <Metric icon={Bike} label="Take rate" value={`${r.takeRatePercent}%`} detail={`Fees ${formatTaka(r.deliveryFeesPoisha)} · discounts ${formatTaka(r.discountsPoisha)}`} />
      </div>

      <div className="analytics">
        {data.guestFunnel && <section className="card">
          <h2>Guest checkout journey</h2>
          {Object.entries({visits:"Guest visits", carts:"Added to cart", checkoutStarts:"Started checkout",
            signedIn:"Signed in or registered", placed:"Placed an order", delivered:"Delivered"}).map(([key,label]) =>
            <div key={key} className="between summary"><span>{label}</span><b>{data.guestFunnel[key]}</b></div>)}
          <p className="muted">Visits started in this period. First checkout within 24 hours of sign-in.</p>
        </section>}
        <section className="card">
          <h2>Order funnel</h2>
          {data.funnel.cancellationReasons?.map(({ reason, count }: { reason: string; count: number }) =>
            <div key={reason} className="between summary"><span>Cancelled · {reason}</span><b>{count}</b></div>)}
          {[
            ["Signed-in browsing days (per customer)", data.funnel.browseDays ?? "—"],
            ["Days with cart additions", data.funnel.cartsCreated],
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
            Same-day browse→cart {data.funnel.browseToCartPercent ?? "—"}% · cart→order {data.funnel.cartToOrderPercent ?? "—"}% · delivered {data.funnel.deliveredPercent ?? "—"}% of placed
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
                ...data.businesses.map((b: any) => [b.name, b.kind, b.salesPoisha / 100, b.commissionPoisha / 100, b.earningsPoisha / 100, b.orders, b.commissionPercent, b.ratingAvg, data.comparable === false ? "" : b.previousSalesPoisha / 100]),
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

      <PartnerWallet admin onChange={() => revise(n=>n+1)} />
      {data.codAccounts && <CashLedger accounts={data.codAccounts} revision={revision} refresh={() => revise(n => n + 1)} />}
      <div className="analytics">
        <section className="card">
          <div className="between">
            <h2>Rider performance</h2>
            <button
              className="btn compact"
              disabled={!data.riders.length}
              onClick={() =>
                exportCSV("riders", [
                  ["Rider", "Deliveries", "Fees BDT", "COD collected BDT", "COD orders", "Acceptance %", "Online minutes", "All-time deposits BDT", "All-time outstanding BDT"],
                  ...data.riders.map((r: any) => [r.name ?? r.id, r.deliveries, r.feesPoisha / 100, r.codPoisha / 100, r.codOrders, r.acceptanceRate ?? "", r.onlineMinutes, r.codDepositedPoisha / 100, r.codOutstandingPoisha / 100]),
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
                {r.onlineMinutes != null && <small>Online {Math.floor(r.onlineMinutes / 60)}h {r.onlineMinutes % 60}m · {formatTaka(r.codOutstandingPoisha)} outstanding (all time)</small>}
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
