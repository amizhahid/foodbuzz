import { useState } from 'react';
import { api, formatTaka, formatTime } from '../api';

type Request = {
  id: string; email: string; amountPoisha: number; method: 'bkash' | 'nagad' | 'office';
  sender: string | null; reference: string | null; createdAt: number;
};
type Settings = { version: number; pointsPer100: number; requests: Request[] };
const path = '/v1/admin/funding';
const methods = { bkash: 'bKash', nagad: 'Nagad', office: 'Office cash' };

export default function WalletFunding() {
  const [data, setData] = useState<Settings>();
  const [rate, setRate] = useState('');
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState('');
  const points = Number(rate);
  async function refresh(action?: () => Promise<unknown>) {
    setBusy(true);
    setMessage('');
    try {
      if (action) await action();
      const latest = await api.get<Settings>(path);
      setRate(String(latest.pointsPer100));
      setData(latest);
      if (action) setMessage('Saved.');
    } catch {
      setMessage('Could not confirm. Refresh and check the current rate, request status or duplicate reference before retrying.');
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
    <h3>Delivery points &amp; wallet funding</h3>
    <button disabled={busy} onClick={() => void refresh()}>{data ? 'Refresh' : 'Load settings & requests'}</button>
    <p role="status">{message}</p>
    {data && <>
      <div className="row">
        <label>Base points per ৳100 delivered{' '}
          <input type="number" min={0} max={1000} step={1} disabled={busy} value={rate} onChange={e => setRate(e.target.value)} />
        </label>
        <button disabled={busy || !rate || !Number.isInteger(points) || points < 0 || points > 1000 || points === data.pointsPer100}
          onClick={() => void refresh(() => api.post(`${path}/rate`, { version: data.version, pointsPer100: points }))}>Save rate</button>
      </div>
      <p className="muted">Current: {data.pointsPer100} points per ৳100. Set 0–1,000 (0 pauses earning). Future deliveries use whole taka times the rate and plan multiplier, rounded down to whole points. 100 points redeem for ৳1.</p>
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
