import { useCallback, useEffect, useState } from "react";
import { api, formatTaka, friendlyError } from "../api";
type Ticket = { id:string; ticket_code:string; user_id:string; email?:string; order_id:string|null; parent_order_id:string|null; category:string; subject:string; description:string; requested_refund_poisha:number|null; status:string; refund_status:string; refund_reference:string|null; refund_amount_poisha:number|null; created_at:number; updated_at:number };
type Message = { id:string; sender_user_id:string; sender_role:string; body:string; internal:number; created_at:number };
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
 async function sendReply() {
   if (!selected || busy || selected.status === "closed" || !reply.trim()) return;
   setBusy(true); setError(""); setNotice("");
   try {
     await api.post(`/v1/support/${selected.id}/messages`, {body:reply.trim()});
     setReply(""); setNotice("Reply sent.");
     const detail=await api.get<{ticket:Ticket}>(`/v1/support/admin/tickets/${selected.id}`);
     setSelected(detail.ticket); setStatus(detail.ticket.status);
     await load();
     const d = await api.get<{messages:Message[]}>(`/v1/support/${selected.id}/messages`);
     setMessages(d.messages ?? []);
   } catch(e) { setError(friendlyError(e instanceof Error ? e.message : "reply_failed")) }
   finally { setBusy(false) }
 }
 async function saveTicket() {
   if (!selected) return;
   if (refundAmount && !/^\d+(\.\d{1,2})?$/.test(refundAmount)) { setError("Enter a valid BDT amount."); return }
   setBusy(true); setError(""); setNotice("");
   try {
     const amount = refundAmount ? Math.round(Number(refundAmount)*100) : null;
     if (refundStatus==="completed" && !window.confirm(`Credit ${formatTaka(selected.refund_amount_poisha??0)} to this customer's FoodBuzz Wallet? This cannot be undone.`)) return;
     const saved=await api.patch<{version:number;reference:string|null}>(`/v1/support/admin/tickets/${selected.id}`,{status,version:selected.updated_at,...(refundStatus?{refundStatus}:{}),...(refundStatus==="approved"?{refundAmountPoisha:amount}:{}),...(refundStatus==="rejected"?{rejectionReason:refundReference.trim()}:{}),...(refundStatus==="completed"?{creditWallet:true}:{})});
     setNotice("Ticket updated."); await load();
     setSelected({...selected,status,updated_at:saved.version,refund_status:refundStatus||selected.refund_status,
       refund_amount_poisha:refundStatus==="approved"?amount:selected.refund_amount_poisha,refund_reference:saved.reference??selected.refund_reference});
     setRefundStatus(""); setRefundAmount(""); setRefundReference("");
   } catch(e) { setError(friendlyError(e instanceof Error?e.message:"ticket_update_failed")) }
   finally { setBusy(false) }
 }
 return <section className="card" style={{marginTop:20}}><div style={{display:"flex",justifyContent:"space-between",alignItems:"center",gap:12,flexWrap:"wrap"}}><div><h2 style={{marginBottom:4}}>Customer Support</h2><p className="muted">Review requests, reply, and track manual refunds.</p></div><select value={filter} onChange={e=>setFilter(e.target.value)} aria-label="Filter support tickets"><option value="">All tickets</option>{statuses.map(s=><option key={s} value={s}>{label(s)}</option>)}</select></div>
 {error&&<p className="error">{error}</p>}{notice&&<p className="success">{notice}</p>}
 <div className="support-layout">
   <div className="support-tickets">
     {tickets.length === 0 && <p className="muted">No support tickets in this view.</p>}
     {tickets.map(t=>(
       <button key={t.id} type="button" className="secondary" aria-pressed={selected?.id===t.id}
         disabled={busy} onClick={()=>void openTicket(t)}>
         <strong>{t.ticket_code}</strong>
         <div>{t.subject}</div>
         <small className="muted">{t.email??t.user_id} · {label(t.status)}</small>
       </button>
     ))}
   </div>
 {selected?<div style={{border:"1px solid var(--border)",borderRadius:12,padding:14,minWidth:0}}><h3>{selected.subject}</h3><p className="muted">{selected.ticket_code} · {selected.email??selected.user_id} · {selected.parent_order_id??selected.order_id??"No linked order"}</p><p>{selected.description}</p><p className="muted">Category: {label(selected.category)} · Requested refund: {selected.requested_refund_poisha==null?"None":formatTaka(selected.requested_refund_poisha)}</p>
 <p>Refund: {label(selected.refund_status)} {selected.refund_amount_poisha!=null && formatTaka(selected.refund_amount_poisha)} {selected.refund_reference}</p>
 <div style={{display:"grid",gap:10,gridTemplateColumns:"minmax(0,1fr)"}}>
   <label className="field">Ticket status
     <select value={status} onChange={e=>setStatus(e.target.value)}>
       {statuses.map(s=><option key={s} value={s}>{label(s)}</option>)}
     </select>
   </label>
   {selected.requested_refund_poisha != null && !["completed","rejected"].includes(selected.refund_status) && <>
     <label className="field">Refund workflow
       <select value={refundStatus} onChange={e=>{
         setRefundStatus(e.target.value);
         if (!e.target.value) { setRefundAmount(""); setRefundReference(""); }
       }}>
         <option value="">No change</option>
         {selected.refund_status==="requested"&&<option value="approved">Approve only (paid deliveries)</option>}
         <option value="rejected">Rejected</option>
         {selected.refund_status==="approved"&&<option value="completed">Credit approved amount to FoodBuzz Wallet</option>}
       </select>
     </label>
     {refundStatus && <>
       {refundStatus==="approved"&&<label className="field">Refund amount (BDT)
         <input type="number" min="0.01" step="0.01" value={refundAmount} onChange={e=>setRefundAmount(e.target.value)}/>
       </label>}
       {refundStatus==="rejected"&&<label className="field">Rejection reason
         <input value={refundReference} onChange={e=>setRefundReference(e.target.value)} required/>
       </label>}
     </>}
   </>}
   <button type="button" disabled={busy} onClick={()=>void saveTicket()}>Save ticket & refund status</button>
 </div>
 <h4>Conversation</h4>
 <div className="support-messages">
   {messages.map(m=>(
     <div key={m.id}>
       <strong>{m.sender_role==="admin"?"Admin":"Customer"}{m.internal ? " · Internal only" : ""}</strong>
       <p>{m.body}</p>
       <small className="muted">{new Date(m.created_at).toLocaleString()}</small>
     </div>
   ))}
 </div>
 {selected.status !== "closed" && <>
   <textarea value={reply} onChange={e=>setReply(e.target.value)} rows={3} placeholder="Reply to customer…" style={{width:"100%",marginTop:10}}/>
   <button type="button" disabled={busy||!reply.trim()} onClick={()=>void sendReply()}>Send reply</button>
 </>}
 </div>:<div className="muted" style={{padding:24,border:"1px dashed var(--border)",borderRadius:12}}>Select a ticket to review details and conversation.</div>}
 </div></section>
}
