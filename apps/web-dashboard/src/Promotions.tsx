import { useRef, useState } from "react";
import { Pencil } from "lucide-react";
import { api, formatTaka, friendlyError } from "./api";
import { Drawer, useResource } from "./shared";

type Coupon = {
  id: string;
  code: string;
  type: string;
  value: number;
  maxDiscountPoisha: number | null;
  endsAt: number | null;
  usageLimit: number | null;
  isActive: boolean;
  usedCount: number;
  maxPerCustomer: number | null;
  restaurantId?: string | null;
};

function dhakaDate(epoch: number | null): string {
  return epoch == null
    ? ""
    : new Intl.DateTimeFormat("en-CA", { timeZone: "Asia/Dhaka" }).format(new Date(epoch));
}

function EditCoupon({
  coupon,
  path,
  done,
  close,
}: {
  coupon: Coupon;
  path: string;
  done: () => void;
  close: () => void;
}) {
  const percent = coupon.type === "percent";
  const flat = coupon.type === "flat";
  // Free-delivery coupons carry no discount amount (the API pins value to 0),
  // so their value field is hidden and never validated or sent.
  const freeDelivery = coupon.type === "free_delivery";
  const [busy, setBusy] = useState(false);
  const [issue, setIssue] = useState("");
  async function submit(e: React.FormEvent<HTMLFormElement>) {
    e.preventDefault();
    const fields = new FormData(e.currentTarget);
    const body: Record<string, unknown> = {};
    const code = String(fields.get("code") ?? "").trim().toUpperCase();
    if (!/^[A-Z0-9][A-Z0-9_-]{2,19}$/.test(code)) {
      setIssue("Code must be 3–20 letters, numbers, - or _.");
      return;
    }
    if (code !== coupon.code) body.code = code;
    if (!freeDelivery) {
      const raw = Number(fields.get("value"));
      if (!Number.isFinite(raw) || (percent ? raw < 1 || raw > 90 : raw <= 0)) {
        setIssue(percent ? "Discount must be between 1 and 90 percent." : "Enter a discount amount in taka.");
        return;
      }
      const next = percent ? Math.round(raw) : Math.round(raw * 100);
      if (next !== coupon.value) body.value = next;
    }
    if (percent || freeDelivery) {
      const cap = String(fields.get("cap") ?? "").trim();
      const capPoisha = cap === "" ? null : Math.round(Number(cap) * 100);
      if (cap !== "" && !(Number(cap) > 0)) {
        setIssue(percent ? "Enter the maximum discount in taka, or leave it blank." : "Enter the delivery fee limit in taka, or leave it blank.");
        return;
      }
      if ((coupon.maxDiscountPoisha ?? null) !== capPoisha) body.maxDiscountPoisha = capPoisha;
    }
    const usage = String(fields.get("usage") ?? "").trim();
    const usageLimit = usage === "" ? null : Number(usage);
    if (usage !== "" && !(usageLimit! > 0)) {
      setIssue("Total usage limit must be a positive number, or blank for unlimited.");
      return;
    }
    if ((coupon.usageLimit ?? null) !== usageLimit) body.usageLimit = usageLimit;
    const perUser = String(fields.get("perUser") ?? "").trim();
    const maxPerCustomer = perUser === "" ? null : Number(perUser);
    if (perUser !== "" && !(maxPerCustomer! > 0)) {
      setIssue("Per-customer limit must be a positive number, or blank for unlimited.");
      return;
    }
    if ((coupon.maxPerCustomer ?? null) !== maxPerCustomer) body.maxPerCustomer = maxPerCustomer;
    const ends = String(fields.get("ends") ?? "").trim();
    const endsAt = ends === "" ? null : new Date(`${ends}T23:59:59+06:00`).getTime();
    if ((coupon.endsAt ?? null) !== endsAt) body.endsAt = endsAt;
    if (!Object.keys(body).length) {
      close();
      return;
    }
    setBusy(true);
    setIssue("");
    try {
      await api.patch(`${path}/${coupon.id}`, body);
      done();
    } catch (err) {
      setIssue(friendlyError(err instanceof Error ? err.message : "update_failed"));
    } finally {
      setBusy(false);
    }
  }
  return (
    <Drawer title={`Edit ${coupon.code}`} close={close}>
      <form onSubmit={submit}>
        <p className="muted">
          {percent ? `${coupon.value}% off` : flat ? `${formatTaka(coupon.value)} off` : `Free delivery${coupon.maxDiscountPoisha ? ` (fee up to ${formatTaka(coupon.maxDiscountPoisha)})` : ""}`} ·{" "}
          {coupon.usedCount} used{coupon.maxPerCustomer ? ` · up to ${coupon.maxPerCustomer} per customer` : ""}
        </p>
        {issue && <p className="error">{issue}</p>}
        <label>
          Code
          <input name="code" defaultValue={coupon.code} maxLength={20} minLength={3} required />
        </label>
        {!freeDelivery && (
          <label>
            {percent ? "Discount (%)" : "Discount amount (৳)"}
            <input
              name="value"
              type="number"
              min={percent ? 1 : 0.01}
              max={percent ? 90 : undefined}
              step={percent ? 1 : 0.01}
              defaultValue={percent ? coupon.value : coupon.value / 100}
            />
          </label>
        )}
        {(percent || freeDelivery) && (
          <label>
            {percent ? "Maximum discount (৳, optional)" : "Delivery fee covered up to (৳, optional)"}
            <input
              name="cap"
              type="number"
              min={0.01}
              step={0.01}
              placeholder={percent ? "No cap" : "Full delivery fee"}
              defaultValue={coupon.maxDiscountPoisha == null ? "" : coupon.maxDiscountPoisha / 100}
            />
          </label>
        )}
        <label>
          Total usage limit
          <input name="usage" type="number" min={1} placeholder="Unlimited" defaultValue={coupon.usageLimit ?? ""} />
        </label>
        <label>
          Max uses per customer
          <input
            name="perUser"
            type="number"
            min={1}
            placeholder="Unlimited"
            defaultValue={coupon.maxPerCustomer ?? ""}
          />
        </label>
        <label>
          End date (Bangladesh time)
          <input name="ends" type="date" defaultValue={dhakaDate(coupon.endsAt)} />
        </label>
        <button disabled={busy}>{busy ? "Saving…" : "Save changes"}</button>
      </form>
    </Drawer>
  );
}

export default function Promotions({ staff }: { staff: boolean }) {
  const path = staff ? "/v1/admin/promos" : "/v1/partner/coupons";
  const [revision, reload] = useState(0),
    [busy, setBusy] = useState(false),
    [issue, setIssue] = useState(""),
    [editing, setEditing] = useState<Coupon>(),
    // Partner stores cannot issue free-delivery coupons (API-enforced).
    [createType, setCreateType] = useState<"percent" | "flat" | "free_delivery">("percent");
  const { data, error } = useResource<{ items: Coupon[] }>(path, revision);
  const [bTitle, setBTitle] = useState("");
  const [bBody, setBBody] = useState("");
  const [bAudience, setBAudience] = useState<"offers" | "all">("offers");
  const [bPromo, setBPromo] = useState("");
  const [bCount, setBCount] = useState<number | null>(null);
  const [bMsg, setBMsg] = useState("");
  const [bBusy, setBBusy] = useState(false);
  const bRetry = useRef({ payload: "", key: "" });
  async function bPreview() {
    try {
      const r = await api.get<{ recipients: number }>(`/v1/admin/broadcasts/preview?audience=${bAudience}`);
      setBCount(r.recipients);
      setBMsg("");
    } catch { setBMsg("Could not count recipients. Try again."); }
  }
  async function bSend() {
    if (!window.confirm(`Send this notification to ${bCount ?? "…"} customers (${bAudience === "offers" ? "offers opt-in" : "all notifications-on"})?`)) return;
    const payload = JSON.stringify({ title: bTitle.trim(), body: bBody.trim(), audience: bAudience, promoId: bPromo || null });
    if (bRetry.current.payload !== payload) bRetry.current = { payload, key: crypto.randomUUID() };
    setBBusy(true);
    try {
      const r = await api.post<{ recipients: number; replayed: boolean }>("/v1/admin/broadcasts",
        { title: bTitle.trim(), body: bBody.trim(), audience: bAudience, promoId: bPromo || null, requestKey: bRetry.current.key });
      bRetry.current = { payload: "", key: "" };
      setBMsg(r.replayed ? "Already sent — no duplicate notifications." : `Sent to ${r.recipients} customers.`);
      setBTitle(""); setBBody(""); setBPromo(""); setBCount(null);
    } catch { setBMsg("Could not send. Nothing was charged; check the details and retry with the same values."); }
    finally { setBBusy(false); }
  }
  async function save(run: () => Promise<unknown>) {
    setBusy(true);
    setIssue("");
    try {
      await run();
      reload((n) => n + 1);
    } catch (e) {
      setIssue(friendlyError(e instanceof Error ? e.message : "update_failed"));
    } finally {
      setBusy(false);
    }
  }
  return (
    <div className="manage">
      <form
        className="card"
        onSubmit={(e) => {
          e.preventDefault();
          const form = e.currentTarget,
            fields = new FormData(form);
          const perUser = fields.get("perUser"),
            cap = String(fields.get("cap") ?? "").trim(),
            minOrder = String(fields.get("minOrder") ?? "").trim();
          if (createType !== "flat" && createType !== "free_delivery" && !(Number(fields.get("value")) >= 1 && Number(fields.get("value")) <= 90)) {
            setIssue("Percentage discount must be between 1 and 90.");
            return;
          }
          if (createType === "flat" && !(Number(fields.get("value")) > 0)) {
            setIssue("Enter the discount amount in taka.");
            return;
          }
          if (cap !== "" && !(Number(cap) > 0)) {
            setIssue("Enter the limit amount in taka, or leave it blank.");
            return;
          }
          if (
            confirm(
              `Create active ${staff ? "platform" : "store"} coupon ${fields.get("code")}?`,
            )
          )
            void save(async () => {
              await api.post(path, {
                code: fields.get("code"),
                type: createType,
                value:
                  createType === "percent"
                    ? Number(fields.get("value"))
                    : createType === "flat"
                      ? Math.round(Number(fields.get("value")) * 100)
                      : 0,
                usageLimit: Number(fields.get("uses")),
                ...(minOrder ? { minOrderPoisha: Math.round(Number(minOrder) * 100) } : {}),
                ...(cap ? { maxDiscountPoisha: Math.round(Number(cap) * 100) } : {}),
                ...(perUser ? { maxPerCustomer: Number(perUser) } : {}),
              });
              form.reset();
            });
        }}
      >
        <h3>Create a coupon</h3>
        <div className="row">
          <label>
            Code
            <input required name="code" minLength={3} maxLength={20} />
          </label>
          <label>
            Coupon type
            <select name="type" value={createType} onChange={(e) => setCreateType(e.target.value as typeof createType)}>
              <option value="percent">Percentage off</option>
              <option value="flat">Flat amount off</option>
              {staff && <option value="free_delivery">Free delivery</option>}
            </select>
          </label>
          {createType !== "free_delivery" && (
            <label>
              {createType === "percent" ? "Discount (%)" : "Discount amount (৳)"}
              <input
                required
                name="value"
                type="number"
                min={createType === "percent" ? 1 : 0.01}
                max={createType === "percent" ? 90 : undefined}
                step={createType === "percent" ? 1 : 0.01}
              />
            </label>
          )}
          {createType !== "flat" && (
            <label>
              {createType === "percent" ? "Max discount (৳, optional)" : "Delivery fee covered up to (৳, optional)"}
              <input name="cap" type="number" min={0.01} step={0.01} placeholder={createType === "percent" ? "No cap" : "Full delivery fee"} />
            </label>
          )}
          <label>
            Minimum order (৳, optional)
            <input name="minOrder" type="number" min={0} step={0.01} placeholder="No minimum" />
          </label>
          <label>
            Usage limit
            <input required name="uses" type="number" min={1} />
          </label>
          <label>
            Max uses per customer
            <input name="perUser" type="number" min={1} placeholder="Unlimited" />
          </label>
          <button disabled={busy}>Create coupon</button>
        </div>
      </form>
      {(issue || error) && <p className="error">{issue || error}</p>}
      <section className="card">
        <h3>Coupons</h3>
        {!data && !error && <p>Loading…</p>}
        {data?.items.length === 0 && <p>No coupons yet.</p>}
        {data?.items.map((c) => (
          <div key={c.id} className="between summary">
            <div>
              <b>{c.code}</b>
              <p>
                {c.type === "percent"
                  ? `${c.value}%`
                  : c.type === "flat"
                    ? formatTaka(c.value)
                    : `Free delivery${c.maxDiscountPoisha ? ` (fee up to ${formatTaka(c.maxDiscountPoisha)})` : ""}`}{" "}
                · {c.usedCount} used
                {c.maxPerCustomer
                  ? ` · up to ${c.maxPerCustomer} per customer`
                  : " · unlimited per customer"}{" "}
                {c.restaurantId ? "· Store coupon" : ""}
              </p>
            </div>
            <span className="row">
              <button className="secondary" disabled={busy} onClick={() => setEditing(c)}>
                <Pencil /> Edit
              </button>
              <button
                disabled={busy}
                className="secondary"
                onClick={() => {
                  if (confirm(`${c.isActive ? "Pause" : "Enable"} ${c.code}?`))
                    void save(() => api.patch(`${path}/${c.id}`, { isActive: !c.isActive }));
                }}
              >
                {c.isActive ? "Pause" : "Enable"}
              </button>
            </span>
          </div>
        ))}
      </section>
      {staff && <section className="card">
        <h3>Notify customers</h3>
        <p>Send an offer notification to the FoodBuzz app inbox (and phone push where registered). Customers who turned notifications off are always skipped.</p>
        {bMsg && <p role="status">{bMsg}</p>}
        <div className="row" style={{ alignItems: "end" }}>
          <label>Title<input value={bTitle} onChange={e => setBTitle(e.target.value)} required minLength={3} maxLength={80} placeholder="Eid offer — 20% off" /></label>
          <label>Audience
            <select value={bAudience} onChange={e => { setBAudience(e.target.value as "offers" | "all"); setBCount(null); }}>
              <option value="offers">Customers who enabled offers</option>
              <option value="all">All customers with notifications on</option>
            </select>
          </label>
          <label>Link coupon (optional)
            <select value={bPromo} onChange={e => setBPromo(e.target.value)}>
              <option value="">None</option>
              {(data?.items ?? []).filter(c => c.isActive).map(c => <option key={c.id} value={c.id}>{c.code}</option>)}
            </select>
          </label>
          <button type="button" className="secondary" disabled={bBusy} onClick={() => void bPreview()}>Preview recipients</button>
        </div>
        <label style={{ display: "block", marginTop: 8 }}>Message
          <textarea value={bBody} onChange={e => setBBody(e.target.value)} required minLength={1} maxLength={240} rows={3} placeholder="Use code EID20 today…" />
        </label>
        <p>{bCount === null ? "Preview to see how many customers will receive it." : `${bCount} customers will receive this notification.`}</p>
        <button disabled={bBusy || bTitle.trim().length < 3 || !bBody.trim() || bCount === 0} onClick={() => void bSend()}>
          {bBusy ? "Sending…" : "Send notification"}
        </button>
      </section>}
      {editing && (
        <EditCoupon
          coupon={editing}
          path={path}
          close={() => setEditing(undefined)}
          done={() => {
            setEditing(undefined);
            reload((n) => n + 1);
          }}
        />
      )}
    </div>
  );
}
