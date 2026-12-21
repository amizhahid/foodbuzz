import { useState } from "react";
import { api, formatTaka, friendlyError } from "./api";
import { useResource } from "./shared";

type Coupon = {
  id: string;
  code: string;
  type: string;
  value: number;
  isActive: boolean;
  usedCount: number;
  maxPerCustomer: number | null;
  restaurantId?: string;
};
export default function Promotions({ staff }: { staff: boolean }) {
  const path = staff ? "/v1/admin/promos" : "/v1/partner/coupons";
  const [revision, reload] = useState(0),
    [busy, setBusy] = useState(false),
    [issue, setIssue] = useState("");
  const { data, error } = useResource<{ items: Coupon[] }>(path, revision);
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
          const perUser = fields.get("perUser");
          if (
            confirm(
              `Create active ${staff ? "platform" : "store"} coupon ${fields.get("code")}?`,
            )
          )
            void save(async () => {
              await api.post(path, {
                code: fields.get("code"),
                type: "percent",
                value: Number(fields.get("value")),
                usageLimit: Number(fields.get("uses")),
                ...(perUser ? { maxPerCustomer: Number(perUser) } : {}),
              });
              form.reset();
            });
        }}
      >
        <h3>Create a percentage coupon</h3>
        <div className="row">
          <label>
            Code
            <input required name="code" minLength={3} maxLength={20} />
          </label>
          <label>
            Discount (%)
            <input required name="value" type="number" min={1} max={90} />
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
                    : "Free delivery"}{" "}
                · {c.usedCount} used
                {c.maxPerCustomer
                  ? ` · up to ${c.maxPerCustomer} per customer`
                  : " · unlimited per customer"}{" "}
                {c.restaurantId ? "· Store coupon" : ""}
              </p>
            </div>
            <button
              disabled={busy}
              className="secondary"
              onClick={() => {
                if (confirm(`${c.isActive ? "Pause" : "Enable"} ${c.code}?`))
                  void save(() =>
                    api.patch(`${path}/${c.id}`, { isActive: !c.isActive }),
                  );
              }}
            >
              {c.isActive ? "Pause" : "Enable"}
            </button>
          </div>
        ))}
      </section>
    </div>
  );
}
