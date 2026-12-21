import { useState } from 'react';
import { api, formatTaka, formatTime } from '../api';

type Request = {
  id: string; email: string; amountPoisha: number; method: 'bkash' | 'nagad' | 'office';
  sender: string | null; reference: string | null; createdAt: number;
};
type Settings = { requests: Request[] };
const tiers = {pointsPer100:'Normal', proPointsPer100:'FoodBuzz Pro', plusPointsPer100:'FoodBuzz Plus'};
type Tier = keyof typeof tiers;
type Rates = Record<Tier,number> & {version:number; tierRatesSet:boolean};
const fields = Object.keys(tiers) as Tier[];
const path = '/v1/admin/funding';
const methods = { bkash: 'bKash', nagad: 'Nagad', office: 'Office cash' };

export function LoyaltyRates() {
  const [saved, setSaved] = useState<Rates>();
  const [draft, setDraft] = useState<Record<Tier,string>>({pointsPer100:'',proPointsPer100:'',plusPointsPer100:''});
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState('');
  const valid = fields.every(k => /^\d{1,4}$/.test(draft[k]) && Number(draft[k]) <= 1000);
  const changed = !saved?.tierRatesSet || fields.some(k=>Number(draft[k]) !== saved[k]);
  async function update(save: boolean) {
    if (busy || (save && (!saved || !valid || !changed))) return;
    setBusy(true);
    setMessage('');
    try {
      const url = `${path}/rate`;
      const result = save ? await api.post<Rates>(url, {
        version:saved!.version, pointsPer100:Number(draft.pointsPer100),
        proPointsPer100:Number(draft.proPointsPer100), plusPointsPer100:Number(draft.plusPointsPer100)
      }) : await api.get<Rates>(url);
      setSaved(result);
      setDraft({pointsPer100:String(result.pointsPer100), proPointsPer100:String(result.proPointsPer100), plusPointsPer100:String(result.plusPointsPer100)});
      if (save) setMessage('Rates saved for future deliveries.');
    } catch {
      setMessage('Could not confirm rates. Refresh to check the latest settings before retrying.');
    } finally { setBusy(false); }
  }
  return <section className="card">
    <h3>Loyalty · points per ৳100</h3>
    <button disabled={busy} onClick={()=>void update(false)}>{saved ? 'Refresh rates' : 'Load loyalty rates'}</button>
    <p role="status">{message}</p>
    {saved && <>
      <p>{saved.tierRatesSet ? 'Each tier earns its own rate.' : 'Current rates include membership multipliers. Save to switch to independent rates.'} No extra multiplier applies after saving. Set 0–1,000 per tier. Zero pauses that tier.</p>
      <div className="row">
        {fields.map(k=><label key={k}>{tiers[k]} · current: {saved[k]}
          <input type="number" min={0} max={1000} step={1} disabled={busy} value={draft[k]}
            onChange={e=>setDraft({...draft,[k]:e.target.value})}/>
        </label>)}
        <button disabled={busy || !valid || !changed} onClick={()=>void update(true)}>Save rates</button>
      </div>
      <p className="muted">Future deliveries only. Whole taka count toward points. Fractional points round down. 100 points redeem for ৳1.</p>
    </>}
  </section>;
}

export default function WalletFunding() {
  const [data, setData] = useState<Settings>();
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState('');
  async function refresh(action?: () => Promise<unknown>) {
    setBusy(true);
    setMessage('');
    try {
      if (action) await action();
      const latest = await api.get<Settings>(path);
      setData(latest);
      if (action) setMessage('Saved.');
    } catch {
      setMessage('Could not confirm. Refresh and check the request status or duplicate reference before retrying.');
    } finally { setBusy(false); }
  }
  function review(row: Request, status: 'approved' | 'rejected') {
    const approve = status === 'approved';
    let receipt = '';
    if (approve && row.method === 'office') {
      const input = window.prompt('Enter the unique receipt number for cash already collected at the office.');
      if (input === null) return;
      receipt = input.trim();
      if (!/^[a-z0-9-]{4,40}$/i.test(receipt)) return setMessage('Receipt needs 4–40 letters, digits or hyphens.');
    }
    const reason = approve ? '' : window.prompt('Reason visible to the customer (1–300 characters)')?.trim();
    if (!approve && !reason) return;
    if (reason && reason.length > 300) return setMessage('Reason must be at most 300 characters.');
    const details = `${formatTaka(row.amountPoisha)} · ${row.email} · ${methods[row.method]} · ${receipt || row.reference || row.id}`;
    if (!window.confirm(`${approve ? 'Payment verified against statement or receipt. Credit wallet?' : 'Reject request?'}\n${details}`)) return;
    void refresh(() => api.post(`${path}/${row.id}/review`, { status, receipt, reason }));
  }
  return <section className="card">
    <h3>Wallet funding</h3>
    <button disabled={busy} onClick={() => void refresh()}>{data ? 'Refresh' : 'Load wallet requests'}</button>
    <p role="status">{message}</p>
    {data && <>
      <h4>Pending wallet requests</h4>
      <p>Verify payer, transaction ID and amount against the payment statement, or collect cash and issue an office receipt before crediting.</p>
      {data.requests.length === 0 ? <p>No pending requests.</p> : <div style={{overflowX:'auto'}}><table>
        <thead><tr><th>Customer / request</th><th>Received</th><th>Method</th><th>Sender / TrxID</th><th>Amount</th><th>Review</th></tr></thead>
        <tbody>{data.requests.map(row => <tr key={row.id}>
          <td>{row.email}<br/>{row.id}</td><td>{formatTime(row.createdAt)}</td><td>{methods[row.method]}</td>
          <td>{row.sender}<br/>{row.reference}</td><td>{formatTaka(row.amountPoisha)}</td>
          <td><button disabled={busy} onClick={() => review(row, 'approved')}>Verify &amp; credit</button>
            <button disabled={busy} onClick={() => review(row, 'rejected')}>Reject</button></td>
        </tr>)}</tbody>
      </table></div>}
    </>}
  </section>;
}
