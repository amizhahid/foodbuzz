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
    <div className="card login-box">
      <h2>Sign in to FoodBuzz Console</h2>
      <p className="muted">Restaurant partners and admins sign in with an email code — no password.</p>
      <form
        onSubmit={(e) => {
          e.preventDefault();
          void submit();
        }}
        style={{ display: "flex", flexDirection: "column", gap: 10 }}
      >
        <label className="field">
          Email
          <input
            type="email"
            required
            value={email}
            onChange={(e) => setEmail(e.target.value)}
            placeholder="you@restaurant.com"
          />
        </label>
        {codeSent && (
          <>
            <label className="field">
              6-digit code from email
              <input
                required
                inputMode="numeric"
                value={code}
                onChange={(e) => setCode(e.target.value.replace(/\D/g, "").slice(0, 6))}
                placeholder="123456"
              />
            </label>
            {devCode && <p className="muted">Local dev mode code: <code>{devCode}</code></p>}
          </>
        )}
        {error && <p className="error">{error}</p>}
        <button type="submit" disabled={busy || !email.includes("@") || (codeSent && code.length !== 6)}>
          {busy ? "Working…" : codeSent ? "Verify & sign in" : "Send code"}
        </button>
      </form>
      <p className="muted" style={{ marginTop: 12 }}>
        Demo (local seed): partner@foodbuzz.demo • admin@foodbuzz.demo • rider@foodbuzz.demo
      </p>
    </div>
  );
}

export default function App() {
  const [user, setUser] = useState<SessionUser | null>(() => getStoredUser());
  const [isPartner, setIsPartner] = useState<boolean | null>(null);
  const [tab, setTab] = useState<Tab>("partner");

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

  const isAdmin = user?.role === "admin";
  const showPartner = Boolean(user && isPartner);
  const showAdmin = Boolean(user && isAdmin);

  return (
    <div className="wrap">
      <header className="top">
        <div>
          <div className="logo">🍔 FoodBuzz Console</div>
          {user && (
            <div className="muted">
              {user.email} • {user.role}
            </div>
          )}
        </div>
        {user && (
          <button className="secondary" onClick={() => void handleLogout()}>
            Logout
          </button>
        )}
      </header>

      {!user ? (
        <LoginForm onSuccess={setUser} />
      ) : isPartner === null ? (
        <p className="muted">Checking your account…</p>
      ) : (
        <>
          {(showPartner || showAdmin) && (
            <div className="tabs">
              {showPartner && (
                <button className={tab === "partner" ? "active" : ""} onClick={() => setTab("partner")}>
                  Restaurant
                </button>
              )}
              {showAdmin && (
                <button className={tab === "admin" ? "active" : ""} onClick={() => setTab("admin")}>
                  Admin
                </button>
              )}
            </div>
          )}
          {showPartner && tab === "partner" ? (
            <PartnerDashboard />
          ) : showAdmin && tab === "admin" ? (
            <AdminConsole />
          ) : (
            <div className="card">
              <h3>This account has no console access yet</h3>
              <p>
                You're signed in as a <strong>{user.role}</strong> account, but it isn't linked to a restaurant
                (partner) or an admin role.
              </p>
              <p className="muted">
                Ask FoodBuzz ops to link your restaurant owner account, or promote your user to admin in the
                database (see docs/FREE_ACCOUNTS.md and apps/api/README.md). Demo accounts: partner@foodbuzz.demo,
                admin@foodbuzz.demo.
              </p>
            </div>
          )}
        </>
      )}
    </div>
  );
}
