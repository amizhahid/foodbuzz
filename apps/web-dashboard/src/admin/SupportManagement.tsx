import { useCallback, useEffect, useState } from "react";
import { api, formatTaka, friendlyError } from "../api";
type Ticket = { id:string; ticket_code:string; user_id:string; email?:string; order_id:string|null; parent_order_id:string|null; category:string; subject:string; description:string; requested_refund_poisha:number|null; status:string; refund_status:string; refund_reference:string|null; refund_amount_poisha:number|null; created_at:number; updated_at:number };
type Message = { id:string; sender_user_id:string; sender_role:string; body:string; created_at:number };
const statuses=["submitted","under_review","waiting_customer","approved","rejected","resolved","closed"];
const label=(s:string)=>s.replace(/_/g," ").replace(/^./,x=>x.toUpperCase());
export default function SupportManagement(){
 const [tickets,setTickets]=useState<Ticket[]>([]),[filter,setFilter]=useState(""),[selected,setSelected]=useState<Ticket|null>(null),[messages,setMessages]=useState<Message[]>([]),[reply,setReply]=useState(""),[status,setStatus]=useState("under_review"),[refundStatus,setRefundStatus]=useState(""),[refundAmount,setRefundAmount]=useState(""),[refundReference,setRefundReference]=useState(""),[busy,setBusy]=useState(false),[error,setError]=useState(""),[notice,setNotice]=useState("");
 const load=useCallback(async()=>{try{const q=filter?"?status="+encodeURIComponent(filter):"";const d=await api.get<{tickets:Ticket[]}>(`/v1/support/admin/tickets${q}`);setTickets(d.tickets??[])}catch(e){setError(friendlyError(e instanceof Error?e.message:"support_load_failed"))}},[filter]);
 useEffect(()=>{void load()},[load]);
 async function openTicket(t:Ticket) {
   if (busy) return;
   setBusy(true); setSelected(t); setStatus(t.status);
   setMessages([]); setReply(""); setError(""); setNotice("");
   // Changing ticket status must never approve a refund implicitly.
   setRefundStatus(""); setRefundAmount(""); setRefundReference("");
   try {
     const d=await api.get<{messages:Message[]}>(`/v1/support/${t.id}/messages`);
     setMessages(d.messages??[]);
   } catch(e) { setError(friendlyError(e instanceof Error?e.message:"messages_load_failed")) }
   finally { setBusy(false) }
 }
 async function sendReply(){if(!selected||!reply.trim())return;setBusy(true);setError("");try{await api.post(`/v1/support/${selected.id}/messages`,{body:reply.trim()});setReply("");const d=await api.get<{messages:Message[]}>(`/v1/support/${selected.id}/messages`);setMessages(d.messages??[]);setNotice("Reply sent.")}catch(e){setError(friendlyError(e instanceof Error?e.message:"reply_failed"))}finally{setBusy(false)}}
 async function saveTicket() {
   if (!selected) return;
   if (refundAmount && !/^\d+(\.\d{1,2})?$/.test(refundAmount)) { setError("Enter a valid BDT amount."); return }
   setBusy(true); setError(""); setNotice("");
   try {
     const amount = refundAmount ? Math.round(Number(refundAmount)*100) : null;
     await api.patch(`/v1/support/admin/tickets/${selected.id}`,{status,...(refundStatus?{refundStatus}:{}),...(amount!==null?{refundAmountPoisha:amount}:{}),...(refundReference.trim()?{refundReference:refundReference.trim()}: {})});
     setNotice("Ticket updated."); await load();
     setSelected({...selected,status,refund_status:refundStatus||selected.refund_status,
       refund_amount_poisha:amount??selected.refund_amount_poisha,refund_reference:refundReference.trim()||selected.refund_reference});
     setRefundStatus(""); setRefundAmount(""); setRefundReference("");
   } catch(e) { setError(friendlyError(e instanceof Error?e.message:"ticket_update_failed")) }
   finally { setBusy(false) }
 }
 return <section className="card" style={{marginTop:20}}><div style={{display:"flex",justifyContent:"space-between",alignItems:"center",gap:12,flexWrap:"wrap"}}><div><h2 style={{marginBottom:4}}>Customer Support</h2><p className="muted">Review requests, reply, and track manual refunds.</p></div><select value={filter} onChange={e=>setFilter(e.target.value)} aria-label="Filter support tickets"><option value="">All tickets</option>{statuses.map(s=><option key={s} value={s}>{label(s)}</option>)}</select></div>
 {error&&<p className="error">{error}</p>}{notice&&<p className="success">{notice}</p>}
 <div style={{display:"grid",gridTemplateColumns:"minmax(230px,.9fr) minmax(280px,1.4fr)",gap:16,marginTop:14}}>
 <div style={{display:"grid",gap:8,alignContent:"start"}}>{tickets.length===0&&<p className="muted">No support tickets in this view.</p>}{tickets.map(t=><button key={t.id} type="button" className="secondary" onClick={()=>void openTicket(t)} style={{textAlign:"left",padding:12}}><strong>{t.ticket_code}</strong><div>{t.subject}</div><small className="muted">{t.email??t.user_id} · {label(t.status)}</small></button>)}</div>
 {selected?<div style={{border:"1px solid var(--border)",borderRadius:12,padding:14,minWidth:0}}><h3>{selected.subject}</h3><p className="muted">{selected.ticket_code} · {selected.email??selected.user_id} · {selected.parent_order_id??selected.order_id??"No linked order"}</p><p>{selected.description}</p><p className="muted">Category: {label(selected.category)} · Requested refund: {selected.requested_refund_poisha==null?"None":formatTaka(selected.requested_refund_poisha)}</p>
 <p>Refund: {label(selected.refund_status)} {selected.refund_amount_poisha!=null && formatTaka(selected.refund_amount_poisha)} {selected.refund_reference}</p>
 <div style={{display:"grid",gap:10}}><label className="field">Ticket status<select value={status} onChange={e=>setStatus(e.target.value)}>{statuses.map(s=><option key={s} value={s}>{label(s)}</option>)}</select></label><label className="field">Refund workflow<select value={refundStatus} onChange={e=>setRefundStatus(e.target.value)}><option value="">No change</option><option value="approved">Approved (manual processing required)</option><option value="rejected">Rejected</option><option value="manual_pending">Manual refund pending</option><option value="completed">Completed (reference required)</option></select></label><label className="field">Refund amount (BDT)<input type="number" min="0.01" step="0.01" value={refundAmount} onChange={e=>setRefundAmount(e.target.value)}/></label><label className="field">Refund reference<input value={refundReference} onChange={e=>setRefundReference(e.target.value)} placeholder="Transaction/reference ID"/></label><button type="button" disabled={busy} onClick={()=>void saveTicket()}>Save ticket & refund status</button></div>
 <h4>Conversation</h4><div style={{maxHeight:260,overflowY:"auto",display:"grid",gap:8,padding:8,background:"var(--surface-soft)",borderRadius:10}}>{messages.map(m=><div key={m.id} style={{padding:10,background:"white",borderRadius:8}}><strong>{m.sender_role==="admin"?"Admin":"Customer"}</strong><p style={{margin:"5px 0"}}>{m.body}</p><small className="muted">{new Date(m.created_at).toLocaleString()}</small></div>)}</div><textarea value={reply} onChange={e=>setReply(e.target.value)} rows={3} placeholder="Reply to customer…" style={{width:"100%",marginTop:10}}/><button type="button" disabled={busy||!reply.trim()} onClick={()=>void sendReply()}>Send reply</button></div>:<div className="muted" style={{padding:24,border:"1px dashed var(--border)",borderRadius:12}}>Select a ticket to review details and conversation.</div>}
 </div></section>
}
