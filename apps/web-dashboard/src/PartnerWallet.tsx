import { useRef, useState } from "react";
import { api, formatTaka, formatTime } from "./api";
import { exportCSV, useResource } from "./shared";

type Account = {
  id:string; name:string; kind:string; rate:number; cap:number; sales:number; commission:number;
  earnings:number; collected:number; payments:number; withdrawals:number; reserved:number; pending:number; balance:number;
};
type Request = {
  eligible?:number;
  id:string; name?:string; storeId:string; kind:"payment"|"withdrawal"; amount:number; method:string; account:string;
  reference:string|null; status:string; reason:string|null; createdAt:number; dueAt:number;
};
type Entry = {
  reference:string; createdAt:number; kind:string; subtotal:number; commission:number; discount:number;
  delivery:number; collected:number; change:number;
};
type Statement = {account:Account; entries:Entry[]; requests:Request[]; more:boolean; page:number; bkash?:string; nagad?:string};
const root="/v1/admin/partner-wallet";
const partner="/v1/partner/wallet";
const methods = {bkash:"bKash",nagad:"Nagad",bank:"Bank transfer",cash:"Cash"};
const amount=(value:string)=>Math.round(Number(value)*100);

export default function PartnerWallet({admin=false,onChange}:{admin?:boolean;onChange?:()=>void}) {
  const [revision,setRevision]=useState(0);
  const [selected,select]=useState("");
  const [page,setPage]=useState(0);
  const [busy,setBusy]=useState(false);
  const [message,notify]=useState("");
  const [method,choose]=useState<keyof typeof methods>("cash");
  const retry=useRef({payload:"",key:""});
  const queue=useResource<{accounts:Account[];requests:Request[]}>(admin?root:null,revision);
  const path=admin ? selected ? `${root}/${encodeURIComponent(selected)}` : null : partner;
  const {data,error}=useResource<Statement>(path?`${path}?page=${page}`:null,revision);
  const a=data?.account;
  const available=a ? Math.max(0,a.balance-a.reserved) : 0;
  const due=a ? Math.max(0,-a.balance-a.pending) : 0;
  const paying=due>0;
  const mobile=method==="bkash"||method==="nagad";
  const destination=mobile?data?.[method]:null;
  const totals=queue.data?.accounts.reduce((v,b)=>({
    commission:v.commission+b.commission, debt:v.debt+Math.max(0,-b.balance),
    payable:v.payable+Math.max(0,b.balance),
  }),{commission:0,debt:0,payable:0});
  function refresh(){ setPage(0);setRevision(x=>x+1); }
  async function save(action:()=>Promise<unknown>,success:string) {
    if(busy)return;
    setBusy(true);
    try {
      await action();
      notify(success);
      refresh();
      onChange?.();
    } catch(e) {
      const code=e instanceof Error?e.message:"";
      notify(code==="reference_conflict"?"Receipt already in use. Check the provider statement."
        :code==="balance_or_reference_conflict"?"Check available funds and existing requests."
        :"Not confirmed. Refresh and check the statement before retrying with the same details.");
    } finally {setBusy(false);}
  }
  function review(r:Request,approve:boolean) {
    const action=r.kind==="withdrawal"?"paid to the partner":"received from the partner";
    const evidence=window.prompt(approve
      ?`Confirm ${formatTaka(r.amount)} already ${action} via ${r.method}. Enter the verified receipt or transaction ID.`
      :"Reason for rejection (shown to partner)")?.trim();
    if(!evidence)return;
    void save(()=>api.post(`${root}/requests/${r.id}/review`,approve
      ?{status:"approved",reference:evidence}:{status:"rejected",reason:evidence}),"Review recorded.");
  }
  return <section className="card">
    <div className="between"><h2>Partner wallet</h2>
      <button className="btn compact" disabled={busy} onClick={refresh}>Refresh</button></div>
    <p>Since wallet activation · New orders only · Weekly payout review on Monday (Bangladesh time)</p>
    <p role="status">{error || queue.error || message}</p>
    {admin && queue.data && totals && <>
      <p>Commission earned <b>{formatTaka(totals.commission)}</b> · Settled by offset or payment <b>{formatTaka(totals.commission-totals.debt)}</b> · Outstanding <b>{formatTaka(totals.debt)}</b> · Payable to partners <b>{formatTaka(totals.payable)}</b></p>
      <h3>Awaiting review ({queue.data.requests.length})</h3>
      {queue.data.requests.map(r=><div key={r.id} className="summary">
        <b>{r.name} · {r.kind==="payment"?"Partner payment":"Withdrawal"} · {formatTaka(r.amount)}</b>
        <p>{r.storeId} · {r.method} · {r.account} · {r.reference} · Review {formatTime(r.dueAt)}</p>
        {r.eligible===0 && <p>Hold transfer: check current balance and ownership. Reconcile any money already sent.</p>}
        <button disabled={busy||r.eligible===0} className="btn compact" onClick={()=>review(r,true)}>{r.kind==="payment"?"Verify payment":"Record payout"}</button>{" "}
        <button disabled={busy} className="danger small" onClick={()=>review(r,false)}>Reject</button>
      </div>)}
      <select aria-label="Partner wallet business" value={selected} disabled={busy} onChange={e=>{setPage(0);select(e.target.value);notify("");}}>
        <option value="">Choose a restaurant or grocery</option>
        {queue.data.accounts.map(b=><option key={b.id} value={b.id}>{b.name} · {b.kind} · {b.balance<0?"Owes":"Payable"} {formatTaka(Math.abs(b.balance))}</option>)}
      </select>
    </>}
    {path && !data && !error && <p>Loading wallet…</p>}
    {a && data && <div key={a.id}>
      <h3>{a.name} · Current commission {a.rate}%</h3>
      {([["Sales",a.sales],["Commission earned",a.commission],["Partner earnings",a.earnings],
        ["Cash collected by partner",a.collected],["Verified payments",a.payments],["Withdrawals paid",a.withdrawals],
        ["Withdrawal reserved",a.reserved],["Available to withdraw",available],["Owed to FoodBuzz",Math.max(0,-a.balance)],
        ["Payment under review",a.pending]] as const).map(([label,value])=>
        <div className="between summary" key={label}><span>{label}</span><b>{formatTaka(value)}</b></div>)}
      <p>Order pause threshold: {a.cap?formatTaka(a.cap):"Disabled"}{a.cap>0 && -a.balance>=a.cap?" · New orders paused":""}</p>
      {admin ? <form key={`${a.rate}/${a.cap}`} onSubmit={e=>{
        e.preventDefault();
        const fields=new FormData(e.currentTarget),cap=amount(String(fields.get("cap")));
        const commissionPercent=Number(fields.get("rate"));
        if(!window.confirm(`Update ${a.name}: ${commissionPercent}% on future orders, pause at ${cap?formatTaka(cap):"disabled"}?`))return;
        void save(()=>api.post(`${path}/limit`,{cap,previous:a.cap,commissionPercent,previousRate:a.rate}),"Partner terms saved.");
      }}>
        <label>Commission (%)<input required type="number" min="0" max="50" step="0.01" name="rate" defaultValue={a.rate}/></label>
        <label>Pause threshold (৳) · 0 disables<input required type="number" min="0" max="1000000" step="0.01" name="cap" defaultValue={a.cap/100}/></label>
        <button disabled={busy} className="btn compact">Save terms</button>
      </form> : (paying || available>=50000) ? <form key={paying?"payment":"withdrawal"} onSubmit={e=>{
        e.preventDefault();
        const form=e.currentTarget,fields=new FormData(form);
        const body={kind:paying?"payment":"withdrawal",method,amount:amount(String(fields.get("amount"))),
          account:String(fields.get("account")??""),reference:String(fields.get("reference")??""),destination};
        if(!window.confirm(`${paying?"Report payment":"Request withdrawal"} · ${formatTaka(body.amount)} · ${methods[method]}?`))return;
        const payload=JSON.stringify(body);
        if(retry.current.payload!==payload)retry.current={payload,key:crypto.randomUUID()};
        void save(async()=>{
          await api.post(`${partner}/requests`,{...body,requestKey:retry.current.key});
          retry.current={payload:"",key:""}; form.reset();choose("cash");
        },"Request submitted. Check status below.");
      }}>
        <h3>{paying?"Report commission payment":"Request withdrawal · minimum ৳500"}</h3>
        <select aria-label="Settlement method" value={method} onChange={e=>choose(e.target.value as keyof typeof methods)}>
          {Object.entries(methods).map(([key,value])=><option key={key} value={key}>{value}</option>)}
        </select>
        {paying && <p>{mobile?destination?`Send to ${destination} before submitting.`:"Method unavailable."
          :method==="cash"?"Hand cash to FoodBuzz and request a receipt.":"Confirm bank details with FoodBuzz before sending."}</p>}
        <label>Amount (৳)<input required name="amount" type="number" step="0.01" min={paying?0.01:500} max={Math.min(1000000,(paying?due:available)/100)}/></label>
        {method!=="cash" && <label>{paying?"Sender":"Recipient"} {mobile?"number":"bank and account"}<input key={method} required name="account" pattern={mobile?"01[3-9][0-9]{8}":undefined} minLength={5} maxLength={120}/></label>}
        {paying && method!=="cash" && <label>Transaction ID<input required name="reference" minLength={6} maxLength={64}/></label>}
        <button disabled={busy || (paying && mobile && !destination)} className="btn compact">Submit request</button>
      </form> : <p>Minimum withdrawal ৳500.</p>}
      <div className="between">
        <button className="btn compact" disabled={busy||page===0} onClick={()=>setPage(page-1)}>Previous</button>
        History · page {page+1}
        <button className="btn compact" disabled={busy||!data.more} onClick={()=>setPage(page+1)}>Next</button>
      </div>
      <h3>Requests</h3>
      {data.requests.map(r=><div className="between summary" key={r.id}>
        <span>{r.kind} · {r.method} · {formatTaka(r.amount)}<small>{formatTime(r.createdAt)} · {r.reference || r.id} · {r.reason}</small></span>
        <b>{r.status}</b></div>)}
      <div className="between"><h3>Statement</h3>
        <button disabled={!data.entries.length} className="btn compact" onClick={()=>exportCSV(`partner-wallet-${page+1}`,[
          ["Date UTC","Reference","Type","Sales BDT","Commission","Partner discount","Own delivery","Collected by partner","Wallet change"],
          ...data.entries.map(x=>[new Date(x.createdAt).toISOString(),x.reference,x.kind,x.subtotal/100,x.commission/100,x.discount/100,x.delivery/100,x.collected/100,x.change/100])
        ])}>Download page CSV</button></div>
      {data.entries.map((x,i)=><div className="between summary" key={i}>
        <span>{x.kind} · {x.reference}<small>{formatTime(x.createdAt)} · Commission {formatTaka(x.commission)}</small></span>
        <b>{x.change<0?"−":"+"}{formatTaka(Math.abs(x.change))}</b></div>)}
    </div>}
  </section>;
}
