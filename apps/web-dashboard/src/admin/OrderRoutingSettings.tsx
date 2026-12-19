import { useEffect, useState } from "react";
import { api, friendlyError } from "../api";
type Config={strategy:"restaurant_first"|"rider_first"|"parallel";restaurantResponseTimeoutSec:number;reminderAfterSec:number;adminAlertAfterSec:number;interventionAfterSec:number;autoEscalation:boolean;autoCancelUnresponsiveOrders:false};
const defaults:Config={strategy:"parallel",restaurantResponseTimeoutSec:180,reminderAfterSec:120,adminAlertAfterSec:300,interventionAfterSec:420,autoEscalation:true,autoCancelUnresponsiveOrders:false};
const modes=[{id:"parallel",title:"Parallel Dispatch",desc:"Restaurant is notified and rider matching starts immediately. Recommended."},{id:"rider_first",title:"Rider First",desc:"Start rider matching immediately while notifying the restaurant at the same time."},{id:"restaurant_first",title:"Restaurant First",desc:"Wait for restaurant acceptance before starting rider matching."}] as const;
const fieldLabel=(s:string)=>s.replace(/([A-Z])/g," $1").replace(/^./,x=>x.toUpperCase());
export default function OrderRoutingSettings(){
 const [cfg,setCfg]=useState<Config>(defaults),[busy,setBusy]=useState(false),[error,setError]=useState(""),[saved,setSaved]=useState("");
 useEffect(()=>{void api.get<{config:Config}>("/v1/admin/order-routing").then(d=>setCfg({...defaults,...d.config})).catch(e=>setError(friendlyError(e instanceof Error?e.message:"routing_load_failed")))},[]);
 const update=(key:keyof Config,value:unknown)=>setCfg(old=>({...old,[key]:value}));
 async function save(){setBusy(true);setError("");setSaved("");try{const d=await api.patch<{config:Config}>("/v1/admin/order-routing",cfg);setCfg({...defaults,...d.config});setSaved("Order routing settings saved.");}catch(e){setError(friendlyError(e instanceof Error?e.message:"routing_save_failed"))}finally{setBusy(false)}}
 const seconds=(key:"restaurantResponseTimeoutSec"|"reminderAfterSec"|"adminAlertAfterSec"|"interventionAfterSec")=> <label className="field">{fieldLabel(key)}<select value={cfg[key]} onChange={e=>update(key,Number(e.target.value))}>{[60,90,120,180,240,300,420,600,900,1200,1800].map(v=><option key={v} value={v}>{v<60? v+" sec":Math.floor(v/60)+" min"+(v%60?" "+v%60+" sec":"")}</option>)}</select></label>;
 return <section className="card" style={{marginTop:20}}><div><h2 style={{marginBottom:4}}>Smart Order Routing</h2><p className="muted">Control when rider matching starts and how unresponsive restaurants are escalated.</p></div>
 {error&&<p className="error">{error}</p>}{saved&&<p className="success">{saved}</p>}
 <h3>Dispatch strategy</h3><div style={{display:"grid",gridTemplateColumns:"repeat(auto-fit,minmax(210px,1fr))",gap:10}}>{modes.map(m=><button key={m.id} type="button" className={cfg.strategy===m.id?"":"secondary"} onClick={()=>update("strategy",m.id)} style={{textAlign:"left",padding:14,border:cfg.strategy===m.id?"2px solid var(--brand)":"1px solid var(--border)"}}><strong>{m.title}</strong><p className="muted" style={{margin:"6px 0 0",fontWeight:400}}>{m.desc}</p></button>)}</div>
 <h3 style={{marginTop:20}}>Restaurant response & escalation</h3><div style={{display:"grid",gridTemplateColumns:"repeat(auto-fit,minmax(190px,1fr))",gap:12}}>{seconds("restaurantResponseTimeoutSec")}{seconds("reminderAfterSec")}{seconds("adminAlertAfterSec")}{seconds("interventionAfterSec")}</div>
 <label style={{display:"flex",gap:10,alignItems:"center",marginTop:12}}><input type="checkbox" checked={cfg.autoEscalation} onChange={e=>update("autoEscalation",e.target.checked)}/> Enable automatic reminders and admin escalation</label>
 <div style={{padding:12,marginTop:12,borderRadius:10,background:"var(--surface-soft)"}}><strong>Safety controls</strong><p className="muted" style={{margin:"5px 0"}}>Automatic cancellation and automatic restaurant reassignment are disabled. An admin must review overdue orders and make the final decision.</p></div>
 <button type="button" disabled={busy} onClick={()=>void save()} style={{marginTop:16}}>{busy?"Saving…":"Save routing settings"}</button>
 </section>
}
