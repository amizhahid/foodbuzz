import { useState } from "react";
import {
  clearSession,
  friendlyError,
  getStoredUser,
  logout,
  requestOtp,
  confirmPasswordReset,
  loginPassword,
  registerAccount,
  requestPasswordReset,
  verifyOtp,
  type SessionUser,
} from "./api";
import Workspace from "./Workspace";

function LoginForm({ onSuccess }: { onSuccess: (user: SessionUser) => void }) {
  const [mode, setMode] = useState<"login" | "register" | "forgot">("login");
  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");
  const [confirmPassword, setConfirmPassword] = useState("");
  const [name, setName] = useState("");
  const [phone, setPhone] = useState("");
  const [role, setRole] = useState("customer");
  const [restaurantName, setRestaurantName] = useState("");
  const [restaurantAddress, setRestaurantAddress] = useState("");
  const [deliveryMode, setDeliveryMode] = useState("both");
  const [vehicleType, setVehicleType] = useState("Motorbike");
  const [vehicleNumber, setVehicleNumber] = useState("");
  const [showOtp, setShowOtp] = useState(false);
  const [code, setCode] = useState("");
  const [codeSent, setCodeSent] = useState(false);
  const [devCode, setDevCode] = useState<string | null>(null);
  const [resetSent, setResetSent] = useState(false);
  const [resetCode, setResetCode] = useState("");
  const [newPassword, setNewPassword] = useState("");
  const [confirmNewPassword, setConfirmNewPassword] = useState("");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [info, setInfo] = useState<string | null>(null);

  async function run(fn: () => Promise<void>) {
    setBusy(true);
    setError(null);
    try {
      await fn();
    } catch (e) {
      setError(friendlyError(e instanceof Error ? e.message : "auth_failed"));
    } finally {
      setBusy(false);
    }
  }

  const title =
    mode === "login" ? "Welcome to FoodBuzz Console" : mode === "register" ? "Create your account" : "Forgot password?";
  const subtitle =
    mode === "login"
      ? "Restaurant partners and admins sign in with password or an email code."
      : mode === "register"
        ? "Join as a customer, restaurant owner, or rider. Email verification is optional."
        : "Enter your account email and we'll send a 6-digit reset code.";

  return (
    <div className="login-bg">
      <div className="login-card">
        <img className="brand-mark" src="/foodbuzz-icon.png" alt="" />
        <h2>{title}</h2>
        <p className="muted" style={{ marginTop: 0 }}>{subtitle}</p>

        {mode !== "forgot" && (
          <div className="tabs" style={{ display: "flex", width: "100%" }}>
            <button
              type="button"
              className={mode === "login" ? "active" : ""}
              style={{ flex: 1 }}
              onClick={() => { setMode("login"); setError(null); }}
            >
              Sign in
            </button>
            <button
              type="button"
              className={mode === "register" ? "active" : ""}
              style={{ flex: 1 }}
              onClick={() => { setMode("register"); setError(null); }}
            >
              Create account
            </button>
          </div>
        )}

        {info && <p className="success">{info}</p>}
        {error && <p className="error">{error}</p>}

        {mode === "login" && (
          <form
            onSubmit={(e) => {
              e.preventDefault();
              void run(async () => onSuccess(await loginPassword(email.trim(), password)));
            }}
            style={{ display: "flex", flexDirection: "column", gap: 12, marginTop: 16 }}
          >
            <label className="field">
              Email
              <input type="email" required value={email} onChange={(e) => setEmail(e.target.value)} placeholder="you@restaurant.com" />
            </label>
            <label className="field">
              Password
              <input type="password" required value={password} onChange={(e) => setPassword(e.target.value)} placeholder="Your password" />
            </label>
            <div style={{ textAlign: "right" }}>
              <button
                type="button"
                className="secondary small"
                onClick={() => { setMode("forgot"); setError(null); }}
              >
                Forgot password?
              </button>
            </div>
            <button type="submit" disabled={busy || !email.includes("@") || password.length < 8}>
              {busy ? "Working…" : "Sign in"}
            </button>
            <button
              type="button"
              className="secondary"
              onClick={() => setShowOtp((v) => !v)}
            >
              Sign in with email code instead
            </button>
            {showOtp && (
              <>
                {codeSent ? (
                  <>
                    <label className="field">
                      6-digit code from email
                      <input required inputMode="numeric" value={code} onChange={(e) => setCode(e.target.value.replace(/\D/g, "").slice(0, 6))} placeholder="123456" />
                    </label>
                    {devCode && <p className="muted">Local dev mode code: <code>{devCode}</code></p>}
                    <button
                      type="button"
                      disabled={busy || code.length !== 6}
                      onClick={() => void run(async () => onSuccess(await verifyOtp(email.trim(), code.trim())))}
                    >
                      Verify & sign in
                    </button>
                  </>
                ) : (
                  <button
                    type="button"
                    disabled={busy || !email.includes("@")}
                    onClick={() =>
                      void run(async () => {
                        setDevCode(await requestOtp(email.trim()));
                        setCodeSent(true);
                      })
                    }
                  >
                    Send code to {email || "my email"}
                  </button>
                )}
              </>
            )}
          </form>
        )}

        {mode === "register" && (
          <form
            onSubmit={(e) => {
              e.preventDefault();
              if (password.length < 8) { setError("Password must be at least 8 characters."); return; }
              if (password !== confirmPassword) { setError("Passwords don't match."); return; }
              if (role === "restaurant" && !restaurantName.trim()) { setError("Please enter your restaurant name."); return; }
              if (role === "rider" && !vehicleNumber.trim()) { setError("Please enter your vehicle number."); return; }
              void run(async () => {
                const payload: Record<string, unknown> = {
                  name: name.trim(),
                  email: email.trim(),
                  password,
                  phone: phone.trim() || null,
                  accountType: role,
                };
                if (role === "restaurant") {
                  payload.restaurant = {
                    name: restaurantName.trim(),
                    addressText: restaurantAddress.trim(),
                    deliveryMode,
                  };
                }
                if (role === "rider") {
                  payload.vehicle = { type: vehicleType.trim(), number: vehicleNumber.trim() };
                }
                onSuccess(await registerAccount(payload));
              });
            }}
            style={{ display: "flex", flexDirection: "column", gap: 12, marginTop: 16 }}
          >
            <label className="field">
              I'm joining as
              <select value={role} onChange={(e) => setRole(e.target.value)}>
                <option value="customer">Customer</option>
                <option value="restaurant">Restaurant owner</option>
                <option value="rider">Rider</option>
              </select>
            </label>
            <label className="field">
              Full name
              <input required value={name} onChange={(e) => setName(e.target.value)} placeholder="Your name" />
            </label>
            <label className="field">
              Email
              <input type="email" required value={email} onChange={(e) => setEmail(e.target.value)} placeholder="you@example.com" />
            </label>
            <label className="field">
              Phone (optional)
              <input type="tel" value={phone} onChange={(e) => setPhone(e.target.value)} placeholder="01XXXXXXXXX" />
            </label>
            <label className="field">
              Password
              <input type="password" required value={password} onChange={(e) => setPassword(e.target.value)} placeholder="At least 8 characters" />
            </label>
            <label className="field">
              Confirm password
              <input type="password" required value={confirmPassword} onChange={(e) => setConfirmPassword(e.target.value)} placeholder="Repeat password" />
            </label>
            {role === "restaurant" && (
              <>
                <label className="field">
                  Restaurant name
                  <input required value={restaurantName} onChange={(e) => setRestaurantName(e.target.value)} placeholder="e.g. Sultan Biryani House" />
                </label>
                <label className="field">
                  Restaurant address
                  <input value={restaurantAddress} onChange={(e) => setRestaurantAddress(e.target.value)} placeholder="House, road, area" />
                </label>
                <label className="field">
                  Delivery mode
                  <select value={deliveryMode} onChange={(e) => setDeliveryMode(e.target.value)}>
                    <option value="both">Both — FoodBuzz riders &amp; my own</option>
                    <option value="platform">FoodBuzz riders only</option>
                    <option value="restaurant">My own riders only</option>
                  </select>
                </label>
              </>
            )}
            {role === "rider" && (
              <>
                <label className="field">
                  Vehicle type
                  <input value={vehicleType} onChange={(e) => setVehicleType(e.target.value)} placeholder="Motorbike" />
                </label>
                <label className="field">
                  Vehicle number
                  <input required value={vehicleNumber} onChange={(e) => setVehicleNumber(e.target.value)} placeholder="e.g. DHAKA-M-1234" />
                </label>
              </>
            )}
            <button type="submit" disabled={busy || !email.includes("@") || password.length < 8}>
              {busy ? "Creating…" : "Create account"}
            </button>
          </form>
        )}

        {mode === "forgot" && (
          <form
            onSubmit={(e) => {
              e.preventDefault();
              if (!resetSent) {
                void run(async () => {
                  setDevCode(await requestPasswordReset(email.trim()));
                  setResetSent(true);
                });
                return;
              }
              if (newPassword.length < 8) { setError("Password must be at least 8 characters."); return; }
              if (newPassword !== confirmNewPassword) { setError("Passwords don't match."); return; }
              void run(async () => {
                await confirmPasswordReset(email.trim(), resetCode.trim(), newPassword);
                setInfo("Password updated — sign in with your new password.");
                setMode("login");
                setResetSent(false);
                setResetCode("");
                setNewPassword("");
                setConfirmNewPassword("");
                setPassword("");
              });
            }}
            style={{ display: "flex", flexDirection: "column", gap: 12, marginTop: 16 }}
          >
            <label className="field">
              Email
              <input type="email" required value={email} onChange={(e) => setEmail(e.target.value)} placeholder="you@example.com" />
            </label>
            {resetSent && (
              <>
                <label className="field">
                  6-digit reset code
                  <input required inputMode="numeric" value={resetCode} onChange={(e) => setResetCode(e.target.value.replace(/\D/g, "").slice(0, 6))} placeholder="123456" />
                </label>
                {devCode && <p className="muted">Local dev mode code: <code>{devCode}</code></p>}
                <label className="field">
                  New password
                  <input type="password" required value={newPassword} onChange={(e) => setNewPassword(e.target.value)} placeholder="At least 8 characters" />
                </label>
                <label className="field">
                  Confirm new password
                  <input type="password" required value={confirmNewPassword} onChange={(e) => setConfirmNewPassword(e.target.value)} placeholder="Repeat new password" />
                </label>
              </>
            )}
            <button type="submit" disabled={busy || !email.includes("@")}>
              {busy ? "Working…" : resetSent ? "Reset password" : "Send reset code"}
            </button>
            <button type="button" className="secondary" onClick={() => { setMode("login"); setError(null); }}>
              ← Back to sign in
            </button>
          </form>
        )}

        <p className="muted" style={{ marginTop: 16, marginBottom: 0 }}>
          Demo (local seed): partner@foodbuzz.demo • admin@foodbuzz.demo • rider@foodbuzz.demo
        </p>
      </div>
    </div>
  );
}

export default function App(){
 const [user,setUser]=useState(getStoredUser);
 async function signOut(){try{await logout()}finally{clearSession();setUser(null);location.hash=""}}
 return user?<Workspace user={user} logout={signOut}/>:<LoginForm onSuccess={setUser}/>;
}
