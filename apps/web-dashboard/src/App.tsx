import { useEffect, useState } from "react";
import {
  api,
  clearSession,
  friendlyError,
  getStoredUser,
  logout,
  requestOtp,
  verifyOtp,
  type SessionUser,
} from "./api";
import AdminConsole from "./admin/AdminConsole";
import PartnerDashboard from "./partner/PartnerDashboard";
import { LogoutIcon, RefreshIcon, ShieldIcon, StoreIcon } from "./icons";

type Tab = "partner" | "admin";

function LoginForm({ onSuccess }: { onSuccess: (user: SessionUser) => void }) {
  const [email, setEmail] = useState("");
  const [code, setCode] = useState("");
  const [codeSent, setCodeSent] = useState(false);
  const [devCode, setDevCode] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  async function submit() {
    setBusy(true);
    setError(null);
    try {
      if (!codeSent) {
        setDevCode(await requestOtp(email.trim()));
        setCodeSent(true);
      } else {
        onSuccess(await verifyOtp(email.trim(), code.trim()));
      }
    } catch (e) {
      setError(friendlyError(e instanceof Error ? e.message : "login_failed"));
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="login-bg">
      <div className="login-card">
        <div className="brand-mark">FB</div>
        <h2>Sign in to FoodBuzz Console</h2>
        <p className="muted" style={{ marginTop: 0 }}>
          Restaurant partners and admins sign in with an email code — no password needed.
        </p>
        <form
          onSubmit={(e) => {
            e.preventDefault();
            void submit();
          }}
          style={{ display: "flex", flexDirection: "column", gap: 12, marginTop: 18 }}
        >
          <label className="field">
            Email
            <input
              type="email"
              required
              value={email}
              onChange={(e) => setEmail(e.target.value)}
              placeholder="you@restaurant.com"
              autoComplete="email"
            />
          </label>
          {codeSent && (
            <>
              <label className="field">
                6-digit code from email
                <input
                  required
                  inputMode="numeric"
                  autoComplete="one-time-code"
                  value={code}
                  onChange={(e) => setCode(e.target.value.replace(/\D/g, "").slice(0, 6))}
                  placeholder="123456"
                  style={{ fontSize: 17, letterSpacing: 3, textAlign: "center" }}
                />
              </label>
              {devCode && (
                <p className="muted">
                  Local dev mode code: <code>{devCode}</code>
                </p>
              )}
            </>
          )}
          {error && <p className="error">{error}</p>}
          <button type="submit" disabled={busy || !email.includes("@") || (codeSent && code.length !== 6)}>
            {busy ? "Working…" : codeSent ? "Verify & sign in" : "Send code"}
          </button>
        </form>
        <p className="muted" style={{ marginTop: 16, marginBottom: 0 }}>
          Demo (local seed): partner@foodbuzz.demo • admin@foodbuzz.demo • rider@foodbuzz.demo
        </p>
      </div>
    </div>
  );
}

export default function App() {
  const [user, setUser] = useState<SessionUser | null>(() => getStoredUser());
  const [isPartner, setIsPartner] = useState<boolean | null>(null);
  const [tab, setTab] = useState<Tab>("partner");
  const [refreshKey, setRefreshKey] = useState(0);

  useEffect(() => {
    if (!user) {
      setIsPartner(null);
      return;
    }
    let cancelled = false;
    api
      .get("/v1/partner/restaurant")
      .then(() => {
        if (!cancelled) {
          setIsPartner(true);
          setTab("partner");
        }
      })
      .catch(() => {
        if (!cancelled) {
          setIsPartner(false);
          if (user.role === "admin") setTab("admin");
        }
      });
    return () => {
      cancelled = true;
    };
  }, [user]);

  async function handleLogout() {
    await logout();
    clearSession();
    setUser(null);
    setIsPartner(null);
  }

  if (!user) {
    return <LoginForm onSuccess={setUser} />;
  }

  const isAdmin = user.role === "admin";
  const showPartner = Boolean(isPartner);
  const showAdmin = isAdmin;
  const activeTab: Tab = showPartner && tab === "partner" ? "partner" : showAdmin ? "admin" : "partner";
  const pageTitle = activeTab === "partner" ? "Restaurant dashboard" : "Admin console";
  const pageSub =
    activeTab === "partner"
      ? "Orders, menu and your delivery riders — all in one place."
      : "Payments to verify, dispatch, riders and restaurants.";

  const navButton = (target: Tab, label: string, icon: React.ReactNode) => (
    <button
      key={target}
      className={`side-btn ${activeTab === target ? "active" : ""}`}
      onClick={() => setTab(target)}
    >
      {icon}
      {label}
    </button>
  );

  return (
    <div className="shell">
      <aside className="sidebar">
        <div className="brand">
          <div className="brand-mark">FB</div>
          <div>
            <div className="brand-name">FoodBuzz</div>
            <div className="brand-sub">Console</div>
          </div>
        </div>

        {(showPartner || showAdmin) && (
          <nav className="side-nav">
            {showPartner && navButton("partner", "Restaurant", <StoreIcon size={19} />)}
            {showAdmin && navButton("admin", "Admin", <ShieldIcon size={19} />)}
          </nav>
        )}

        <div className="side-user">
          <div className="who">{user.email}</div>
          <div className="role">{user.role}</div>
          <button className="side-logout" onClick={() => void handleLogout()}>
            <LogoutIcon size={17} /> Logout
          </button>
        </div>
      </aside>

      <div className="main">
        <div className="topbar">
          <div>
            <h1>{pageTitle}</h1>
            <div className="sub">{pageSub}</div>
          </div>
          <div className="topbar-actions">
            <button
              className="icon-btn"
              title="Refresh data"
              aria-label="Refresh data"
              onClick={() => setRefreshKey((k) => k + 1)}
            >
              <RefreshIcon size={18} />
            </button>
            <div className="avatar" title={user.email}>
              {user.email.slice(0, 1)}
            </div>
          </div>
        </div>

        {(showPartner || showAdmin) && (
          <div className="mobile-nav">
            {showPartner && (
              <button className={activeTab === "partner" ? "active" : ""} onClick={() => setTab("partner")}>
                <StoreIcon size={17} /> Restaurant
              </button>
            )}
            {showAdmin && (
              <button className={activeTab === "admin" ? "active" : ""} onClick={() => setTab("admin")}>
                <ShieldIcon size={17} /> Admin
              </button>
            )}
            <button onClick={() => void handleLogout()} aria-label="Logout">
              <LogoutIcon size={17} />
            </button>
          </div>
        )}

        <div className="content">
          {isPartner === null ? (
            <p className="muted">Checking your account…</p>
          ) : showPartner && activeTab === "partner" ? (
            <PartnerDashboard key={`partner-${refreshKey}`} />
          ) : showAdmin && activeTab === "admin" ? (
            <AdminConsole key={`admin-${refreshKey}`} />
          ) : (
            <div className="card">
              <h3>This account has no console access yet</h3>
              <p>
                You're signed in as a <strong>{user.role}</strong> account, but it isn't linked to a restaurant
                (partner) or an admin role.
              </p>
              <p className="muted">
                Ask FoodBuzz ops to link your restaurant owner account, or promote your user to admin in the
                database (see docs/GITHUB_SETUP.md). Demo accounts: partner@foodbuzz.demo, admin@foodbuzz.demo.
              </p>
            </div>
          )}
        </div>
      </div>
    </div>
  );
}
