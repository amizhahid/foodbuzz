import { useState } from "react";
import { ChartNoAxesCombined, Database, RefreshCw, ShieldCheck } from "lucide-react";
import { api, clearSession, formatTaka } from "../api";
import { Drawer, useResource } from "../shared";
import "./fresh-start.css";

const path = "/v1/admin/fresh-start";
type Mode = "statistics" | "full";
const prompts = { statistics: "RESET STATISTICS", full: "FULL FRESH START" };
const reasons = {
  unbound: ["A separate, approved database must be connected before you can switch.",
    "পরিবর্তনের আগে আলাদা অনুমোদিত ডেটাবেস সংযুক্ত করতে হবে।"],
  invalid: ["The copy failed verification. Check for account or catalog changes and refresh the copy before switching.",
    "কপি যাচাই ব্যর্থ। অ্যাকাউন্ট বা ক্যাটালগে পরিবর্তন থাকলে আগে কপি হালনাগাদ করুন।"],
  obligations: ["Resolve outstanding balances, payments, benefits, orders and support cases first.",
    "আগে বকেয়া, পেমেন্ট, সুবিধা, অর্ডার ও সহায়তার বিষয়গুলো নিষ্পত্তি করুন।"],
  completed: ["The new database is active. The previous database is retained.",
    "নতুন ডেটাবেস চালু আছে। আগের ডেটাবেস সংরক্ষিত আছে।"],
  ready: ["Opening checks passed. The new database has zero balances.",
    "যাচাই সফল। নতুন ডেটাবেসে ব্যালেন্স শূন্য।"],
  test: ["Staging copy ready · ৳0.00 opening balances. Test balances and requests stay in the original database.",
    "স্টেজিং কপি প্রস্তুত · প্রাথমিক ব্যালেন্স ৳০.০০। পরীক্ষার ব্যালেন্স ও অনুরোধ আগের ডেটাবেসে থাকবে।"],
};
type Preview = {
  environment: string; now: number; revision: string; launchAt: number;
  candidate: string | null; scheduled: number | null;
  statisticsAvailable?: boolean;
  full: keyof typeof reasons; summary: Record<string, number>;
};

export default function FreshStart() {
  const [revision, reload] = useState(0);
  const { data, error } = useResource<Preview>(path, revision);
  const [mode, setMode] = useState<Mode>();
  const [confirm, setConfirm] = useState("");
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState<"saved" | "failed">();
  const [bn, setBn] = useState(false);
  const t = (en: string, bnText: string) => bn ? bnText : en;
  const time = (value: number) => new Date(value).toLocaleString(bn ? "bn-BD" : "en-GB", {
    timeZone: "Asia/Dhaka", dateStyle: "medium", timeStyle: "medium",
  });
  function review(next?: Mode) {
    setConfirm("");
    setMode(next);
  }
  async function reset() {
    if (!data || !mode || busy || confirm !== prompts[mode]) return;
    setBusy(true);
    try {
      await api.post(path, {...data, mode, confirm});
      if (mode === "full") {
        clearSession();
        window.location.reload();
        return;
      }
      setNotice("saved");
    } catch {
      setNotice("failed");
    } finally {
      review();
      reload(n => n + 1);
      setBusy(false);
    }
  }
  if (!data) return <p role="status">{error || "Loading…"} {error &&
    <button className="btn" onClick={() => reload(n => n+1)}>Retry</button>}</p>;
  const s = data.summary;
  const canSwitch = data.full === "ready" || data.full === "test";
  const canReset = data.statisticsAvailable ?? (data.full === "unbound" || data.full === "completed");
  const stats = t("Reset statistics","পরিসংখ্যান রিসেট");
  const full = t("Full fresh start","সম্পূর্ণ নতুন শুরু");
  const statsInfo = t("Start reports and statistical CSVs from now. Keep all orders, wallet balances, pending withdrawals and support history.",
    "এখন থেকে রিপোর্ট ও পরিসংখ্যানের CSV শুরু হবে। অর্ডার, ব্যালেন্স, অপেক্ষমাণ উত্তোলন ও সহায়তার ইতিহাস থাকবে।");
  const fullInfo = t("Switch to a verified database with zero balances and empty order, withdrawal, support, review and rewards history. Keep approved accounts, menus, prices and settings.",
    "যাচাইকৃত ডেটাবেসে শূন্য ব্যালেন্স ও ফাঁকা অর্ডার, উত্তোলন, সহায়তা, রিভিউ ও পুরস্কারের ইতিহাস দিয়ে শুরু করুন। অনুমোদিত অ্যাকাউন্ট, মেনু, মূল্য ও সেটিংস থাকবে।");
  const rows = [
    [t("Orders / active","অর্ডার / সক্রিয়"), `${s.orders} / ${s.activeOrders}`],
    [t("Support tickets / open","সহায়তার টিকিট / খোলা"), `${s.tickets} / ${s.openTickets}`],
    [t("Pending withdrawals","অপেক্ষমাণ উত্তোলন"), `${s.withdrawals} · ${formatTaka(s.reserved)}`],
    [t("Other pending payments","অন্য অপেক্ষমাণ পেমেন্ট"), s.pendingPayments],
    [t("Customer wallets with funds or holds","ব্যালেন্স বা সংরক্ষিত অর্থসহ ওয়ালেট"), s.walletBalances],
    [t("Businesses with balances or requests","ব্যালেন্স বা অনুরোধসহ ব্যবসা"), s.partnerBalances],
    [t("Riders with a balance","ব্যালেন্সসহ রাইডার"), s.riderBalances],
    [t("Point balances & active memberships","পয়েন্ট ব্যালেন্স ও সক্রিয় সদস্যপদ"), s.benefits],
  ];
  const details = <dl>{rows.map(([label,value]) =>
    <div key={label}><dt>{label}</dt><dd>{value}</dd></div>)}</dl>;
  return <div className="fresh-start" lang={bn ? "bn" : "en"}>
    <div className="between">
      <strong>{t("Environment","পরিবেশ")}: {data.environment}</strong>
      <div className="row">
        <button className="btn" onClick={() => setBn(!bn)}>{bn ? "English" : "বাংলা"}</button>
        <button className="btn" disabled={busy} onClick={() => reload(n => n+1)}>
          <RefreshCw /> {t("Refresh","রিফ্রেশ")}</button>
      </div>
    </div>
    {notice === "saved" && <p className="success" role="status">{t("Statistics reset. Refresh any open reports.", "পরিসংখ্যান রিসেট হয়েছে। খোলা রিপোর্ট রিফ্রেশ করুন।")}</p>}
    {notice === "failed" && <p className="error" role="alert">{t("Reset not confirmed. Check the latest figures before retrying.", "রিসেট নিশ্চিত হয়নি। আবার চেষ্টা করার আগে সর্বশেষ হিসাব দেখুন।")}</p>}
    <p>{data.launchAt ? `${t("Reporting since","রিপোর্ট শুরু")} ${time(data.launchAt)} · UTC+6` :
      t("Reports include all available history.","রিপোর্টে সব ইতিহাস অন্তর্ভুক্ত।")}</p>
    {data.scheduled && <p className="error">{t("Server launch date already set","সার্ভারে সময় নির্ধারিত আছে")}: {time(data.scheduled)} · UTC+6</p>}
    <div className="fresh-options">
      <section className="card">
        <ChartNoAxesCombined /><h2>{stats}</h2><p>{statsInfo}</p>
        <button className="btn solid" disabled={busy || !!data.scheduled || !canReset} onClick={() => review("statistics")}>{stats}</button>
      </section>
      <section className="card">
        <Database /><h2>{full}</h2><p>{fullInfo}</p>
        <strong>{reasons[data.full][bn ? 1 : 0]}</strong>
        <button className="btn" disabled={busy || !!data.scheduled || !canSwitch} onClick={() => review("full")}>{full}</button>
      </section>
    </div>
    <section className="card">
      <div className="row"><ShieldCheck /><h2>{t("Current database","বর্তমান ডেটাবেস")}</h2></div>
      <p>{time(data.now)} · UTC+6</p>
      {details}
      <p>{s.users} {t("accounts","অ্যাকাউন্ট")} · {s.businesses} {t("businesses","ব্যবসা")} · {s.products} {t("products","পণ্য")} · {s.riders} {t("riders","রাইডার")}</p>
    </section>
    {mode && <Drawer title={mode === "full" ? full : stats} close={() => { if (!busy) review(); }}>
      <strong>{data.environment} · {time(data.now)} UTC+6</strong>
      <p>{mode === "full" ? fullInfo : statsInfo}</p>
      {details}
      {mode === "full" && <p className="error">{reasons[data.full][bn ? 1 : 0]} {t("Everyone must sign in again.", "সবাইকে আবার লগইন করতে হবে।")}</p>}
      <form onSubmit={e => { e.preventDefault(); void reset(); }}>
        <label className="field">{t("Type to confirm","নিশ্চিত করতে লিখুন")}: <b>{prompts[mode]}</b>
          <input value={confirm} disabled={busy} autoComplete="off" onChange={e => setConfirm(e.target.value)} />
        </label>
        <button className="btn solid" disabled={busy || confirm !== prompts[mode]}>{busy ? "…" : t("Confirm","নিশ্চিত করুন")}</button>
      </form>
    </Drawer>}
  </div>;
}
