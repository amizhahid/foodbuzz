import { lazy, Suspense, useEffect, useRef, useState } from "react";
import {
  BadgePercent,
  Bell,
  Bike,
  Boxes,
  ChevronDown,
  CreditCard,
  Headset,
  Home,
  Landmark,
  LayoutDashboard,
  LogOut,
  Map,
  Megaphone,
  Menu,
  Moon,
  PanelLeft,
  RefreshCw,
  Route,
  Search,
  Settings,
  CalendarClock,
  ShieldCheck,
  ShoppingBag,
  ShoppingBasket,
  SlidersHorizontal,
  Star,
  Store,
  Sun,
  Truck,
  TrendingUp,
  Users,
  Utensils,
  Wallet,
  type LucideIcon,
} from "lucide-react";
import { api, type SessionUser } from "./api";
import { Drawer, useResource } from "./shared";
import AdminConsole from "./admin/AdminConsole";
import PartnerDashboard from "./partner/PartnerDashboard";
import Overview from "./admin/Overview";
import Growth from "./admin/Growth";
import FreshStart from "./admin/FreshStart";
import Orders, { OrderList, type Order } from "./admin/Orders";
import Promotions from "./Promotions";
const DispatchMap = lazy(() => import("./admin/DispatchMap"));

type Entry = [string, string, LucideIcon];
const admin: Record<string, Entry[]> = {
  Workspace: [
    ["dashboard", "Dashboard", LayoutDashboard],
    ["orders", "Orders", ShoppingBag],
    ["map", "Live map", Map],
    ["growth", "Growth reports", TrendingUp],
    ["routing", "Dispatch", Route],
    ["support", "Support", Headset],
  ],
  People: [
    ["customers", "Customers", Users],
    ["riders", "Riders", Bike],
    ["restaurants", "Restaurants", Store],
    ["groceries", "Groceries", ShoppingBasket],
    ["businesses", "Businesses", Boxes],
  ],
  Finance: [
    ["payments", "Payments", CreditCard],
    ["wallet", "Wallet", Wallet],
    ["loyalty", "Loyalty", Star],
    ["settlements", "Settlements", Landmark],
  ],
  Manage: [
    ["promos", "Promotions", BadgePercent],
    ["announcements", "Announcements", Megaphone],
    ["membership", "Membership", Star],
    ["pricing", "Delivery pricing", Truck],
  ],
  Settings: [
    ["fresh-start", "Fresh start", CalendarClock],
    ["dispatch-settings", "Routing settings", Settings],
    ["config", "Configuration", SlidersHorizontal],
  ],
};
const partner: Record<string, Entry[]> = {
  Store: [
    ["overview", "Overview", Home],
    ["live", "Live orders", ShoppingBag],
    ["menu", "Menu & products", Utensils],
    ["earnings", "Earnings", Wallet],
    ["coupons", "Promotions", BadgePercent],
    ["store", "Store settings", Settings],
  ],
};
function Results({ q }: { q: string }) {
  const term = encodeURIComponent(q);
  const orders = useResource<{ items: Order[] }>(
    `/v1/admin/orders?limit=5&q=${term}`,
  );
  const users = useResource<{
    items: { id: string; name: string; email: string; role: string }[];
  }>(`/v1/admin/users?q=${term}`);
  const stores = useResource<{
    items: { id: string; name: string; addressText: string }[];
  }>(`/v1/admin/businesses?q=${term}`);
  return (
    <>
      <div className="heading">
        <h1>Results for “{q}”</h1>
      </div>
      <section className="card tablecard">
        <div className="between tablehead">
          <h2>Orders</h2>
          <a className="text" href={`#orders?q=${term}`}>
            View orders →
          </a>
        </div>
        {orders.data ? (
          <OrderList orders={orders.data.items} />
        ) : (
          <p className="empty">{orders.error || "Searching…"}</p>
        )}
      </section>
      <div className="analytics">
        <section className="card">
          <div className="between">
            <h2>People</h2>
            <a className="text" href={`#customers?q=${term}`}>
              View people →
            </a>
          </div>
          {users.data?.items.slice(0, 5).map((u) => (
            <div key={u.id} className="summary">
              <b>{u.name || u.email}</b>
              <p>
                {u.email} · {u.role}
              </p>
            </div>
          ))}
          {!users.data?.items.length && (
            <p>{users.error || (users.data ? "No matches" : "Searching…")}</p>
          )}
        </section>
        <section className="card">
          <div className="between">
            <h2>Businesses</h2>
            <a className="text" href={`#businesses?q=${term}`}>
              View businesses →
            </a>
          </div>
          {stores.data?.items.slice(0, 5).map((s) => (
            <div key={s.id} className="summary">
              <b>{s.name}</b>
              <p>{s.addressText}</p>
            </div>
          ))}
          {!stores.data?.items.length && (
            <p>{stores.error || (stores.data ? "No matches" : "Searching…")}</p>
          )}
        </section>
      </div>
    </>
  );
}
export function Brand() {
  return (
    <span className="logo">
      <img src="/cloche.webp" alt="" />
      <span>
        Food<span>Buzz</span>
      </span>
    </span>
  );
}

function Alerts({ staff }: { staff: boolean }) {
  const { data, error } = useResource<any>(
    staff ? "/v1/admin/dashboard?days=1" : "/v1/partner/orders?filter=new",
  );
  if (!data) return <p>{error || "Loading…"}</p>;
  const items = staff
    ? [
        ["payments", "Payment claims", data.queue.claims],
        ["wallet", "Funding requests", data.queue.funding],
        ["orders", "Dispatch interventions", data.queue.interventions],
      ]
    : [["live", "New orders", data.items.length]];
  return (
    <>
      {items.map(([url, label, n]) => (
        <a className="nav" key={url} href={`#${url}`}>
          {label}
          <b className="count">{n}</b>
        </a>
      ))}
    </>
  );
}

export default function Workspace({
  user,
  logout,
}: {
  user: SessionUser;
  logout: () => Promise<void>;
}) {
  const [access, setAccess] = useState<
    "checking" | "partner" | "none" | "error"
  >("checking");
  const [hash, setHash] = useState(location.hash);
  const [dark, setDark] = useState(
    () => localStorage.getItem("fb-theme") === "dark",
  );
  const [collapsed, setCollapsed] = useState(false);
  const [panel, setPanel] = useState("");
  const [reload, setReload] = useState(0);
  const [search, setSearch] = useState("");
  const input = useRef<HTMLInputElement>(null);
  const isAdmin = user.role === "admin";
  useEffect(() => {
    let live = true;
    api
      .get("/v1/partner/restaurant")
      .then(() => {
        if (live) setAccess("partner");
      })
      .catch((e) => {
        if (live)
          setAccess(
            e.message === "not_a_partner" || e.message === "forbidden"
              ? "none"
              : "error",
          );
      });
    return () => {
      live = false;
    };
  }, [user]);
  useEffect(() => {
    function navigate() {
      setHash(location.hash);
      setPanel("");
      setSearch("");
      window.scrollTo(0, 0);
    }
    function key(e: KeyboardEvent) {
      if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === "k") {
        e.preventDefault();
        input.current?.focus();
      }
    }
    window.addEventListener("hashchange", navigate);
    window.addEventListener("keydown", key);
    return () => {
      window.removeEventListener("hashchange", navigate);
      window.removeEventListener("keydown", key);
    };
  }, []);
  useEffect(() => {
    localStorage.setItem("fb-theme", dark ? "dark" : "light");
    document.documentElement.classList.toggle("dark", dark);
    return () => document.documentElement.classList.remove("dark");
  }, [dark]);
  const hasStore = access === "partner";
  const route = hash.slice(1).split("?")[0];
  const staff =
    isAdmin && (!hasStore || !partner.Store.some(([slug]) => slug === route));
  const groups = staff ? admin : partner;
  const [page, label] =
    Object.values(groups)
      .flat()
      .find(([slug]) => slug === route) ?? Object.values(groups)[0][0];
  const q = new URLSearchParams(hash.split("?")[1]).get("q") ?? "";
  const name = user.email.split("@")[0].split(/[._+-]/)[0];
  const title = name.charAt(0).toUpperCase() + name.slice(1);
  const link = ([id, text, Icon]: Entry) => (
    <a
      key={id}
      className={`nav ${page === id ? "active" : ""}`}
      aria-current={page === id ? "page" : undefined}
      href={`#${id}`}
      title={text}
      onClick={() => setPanel("")}
    >
      <Icon />
      <span>{text}</span>
    </a>
  );
  const nav = Object.entries(groups).map(([group, links]) => (
    <div key={group}>
      <div className="group">{group}</div>
      {links.map(link)}
    </div>
  ));
  const workspace = (
    <button className="btn switch" onClick={() => setPanel("Account")}>
      {staff ? <ShieldCheck /> : <Store />}
      {staff ? "Admin" : "Partner"} workspace <ChevronDown />
    </button>
  );
  const account = (
    <>
      <p className="break-all">{user.email}</p>
      <hr />
      {isAdmin && link(admin.Workspace[0])}
      {hasStore && link(["overview", "Partner workspace", Store])}
      <button className="nav" onClick={() => setDark(!dark)}>
        {dark ? <Sun /> : <Moon />}
        {dark ? "Light" : "Dark"} mode
      </button>
      <button className="nav" onClick={() => void logout()}>
        <LogOut />
        Log out
      </button>
    </>
  );
  if (access === "checking")
    return (
      <div className="login-bg">
        <Brand />
      </div>
    );
  if (!isAdmin && !hasStore)
    return (
      <div className="login-bg">
        <div className="login-card">
          <h2>
            {access === "error"
              ? "Could not load your store"
              : "No linked store"}
          </h2>
          <p>
            Sign in with a partner or admin account, or ask FoodBuzz to link
            your store.
          </p>
          <button onClick={() => location.reload()}>Retry</button>{" "}
          <button onClick={() => void logout()}>Log out</button>
        </div>
      </div>
    );
  function submit(e: React.FormEvent) {
    e.preventDefault();
    const dest = `#${staff ? "search" : "live"}?q=${encodeURIComponent(search.trim())}`;
    if (location.hash === dest) setReload((n) => n + 1);
    location.hash = dest;
    setPanel("");
  }
  const finder = (
    <form onSubmit={submit} className="search">
      <button aria-label="Submit search">
        <Search />
      </button>
      <input
        ref={panel === "Menu" ? undefined : input}
        required
        aria-label="Workspace search"
        placeholder={
          staff ? "Search orders, people or businesses" : "Search active orders"
        }
        maxLength={100}
        value={search}
        onChange={(e) => setSearch(e.target.value)}
      />
      <kbd>Ctrl K</kbd>
    </form>
  );
  return (
    <div className={collapsed ? "collapsed" : ""}>
      <aside className="side">
        <a href={staff ? "#dashboard" : "#overview"}>
          <Brand />
        </a>
        <nav>{nav}</nav>
        <div className="sidefoot">
          <button className="nav" onClick={() => void logout()} title="Log out">
            <LogOut />
            <span>Log out</span>
          </button>
        </div>
      </aside>
      <div className="wrap">
        <header className="top">
          <button
            className="mobile iconbtn"
            aria-label="Menu"
            onClick={() => setPanel("Menu")}
          >
            <Menu />
          </button>
          <Brand />
          <button
            className="desktop iconbtn"
            aria-label="Collapse navigation"
            onClick={() => setCollapsed(!collapsed)}
          >
            <PanelLeft />
          </button>
          {finder}
          <div className="fill" />
          {workspace}
          <div className="tools">
            <button
              className="iconbtn"
              aria-label="Change theme"
              onClick={() => setDark(!dark)}
            >
              {dark ? <Sun /> : <Moon />}
            </button>
            <button
              className="iconbtn"
              aria-label="Refresh page data"
              onClick={() => setReload((n) => n + 1)}
            >
              <RefreshCw />
            </button>
            <button
              className="iconbtn"
              aria-label="Notifications"
              onClick={() => setPanel("Needs attention")}
            >
              <Bell />
            </button>
          </div>
          <button
            className="profile"
            aria-label="Account"
            onClick={() => setPanel("Account")}
          >
            <span className="avatar">{title.slice(0, 2).toUpperCase()}</span>
            <div>
              {title}
              <br />
              <small>{staff ? "Administrator" : "Store owner"}</small>
            </div>
          </button>
        </header>
        <main className="content" key={`${user.email}:${hash}:${reload}`}>
          {!["dashboard", "overview", "orders", "routing", "growth"].includes(page) && (
            <div className="heading">
              <h1>{label}</h1>
            </div>
          )}
          {staff && route === "search" && q.trim() ? (
            <Results q={q} />
          ) : page === "dashboard" ? (
            <Overview name={title} />
          ) : page === "orders" || page === "routing" ? (
            <Orders initialQuery={q} dispatch={page === "routing"} />
          ) : page === "map" ? (
            <Suspense fallback={<p>Loading map…</p>}>
              <DispatchMap />
            </Suspense>
          ) : page === "growth" ? (
            <Growth />
          ) : staff && page === "fresh-start" ? (
            <FreshStart />
          ) : page === "promos" || page === "coupons" ? (
            <Promotions staff={staff} />
          ) : staff ? (
            <AdminConsole page={page} search={q} />
          ) : (
            <PartnerDashboard page={page} search={q} />
          )}
        </main>
        <nav className="footnav">
          {(staff
            ? [
                ...admin.Workspace.slice(0, 2),
                hasStore ? partner.Store[0] : admin.Finance[0],
              ]
            : partner.Store.slice(0, 3)
          ).map(([id, text, Icon]) =>
            link([
              id,
              id === "overview" && staff
                ? "Partner"
                : id === "menu"
                  ? "Menu"
                  : text,
              Icon,
            ]),
          )}
          <button className="nav" onClick={() => setPanel("Menu")}>
            <Menu />
            More
          </button>
        </nav>
      </div>
      {panel && (
        <Drawer title={panel} close={() => setPanel("")}>
          {panel === "Account" ? (
            account
          ) : panel === "Menu" ? (
            <>
              {finder}
              {workspace}
              {nav}
              {account}
            </>
          ) : (
            <Alerts staff={staff} />
          )}
        </Drawer>
      )}
    </div>
  );
}
