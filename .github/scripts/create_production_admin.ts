// One-time production admin creation. Password and pepper arrive via job env
// (GitHub production environment secrets); nothing secret is printed.
import { hashPassword } from "../../apps/api/src/lib/password";

const account = process.env.CLOUDFLARE_ACCOUNT_ID;
const token = process.env.CLOUDFLARE_API_TOKEN;
const uuid = "02a2153a-bb5c-4984-a9cb-4933cad273cc";
const email = "admin@foodbuzz.com.bd";
const password = process.env.ADMIN_PASSWORD;
const pepper = process.env.PASSWORD_PEPPER;
if (!account || !token || !password || !pepper) throw new Error("Missing launch credentials");

const url = `https://api.cloudflare.com/client/v4/accounts/${account}/d1/database/${uuid}/query`;
async function query(sql: string, params: unknown[] = []) {
  const response = await fetch(url, {
    method: "POST",
    headers: { authorization: `Bearer ${token}`, "content-type": "application/json" },
    body: JSON.stringify({ sql, params }),
  });
  const body = await response.json();
  if (!response.ok || !body.success || !body.result[0]?.success) throw new Error("D1 admin query failed");
  return body.result[0].results;
}

const existing = await query("SELECT id FROM users WHERE email = ?", [email]);
if (existing.length) {
  console.log("Production admin already present.");
  process.exit(0);
}
const hash = await hashPassword(password, pepper);
const now = Date.now();
await query(
  `INSERT INTO users (id, email, display_name, role, is_active, password_hash, created_at, updated_at)
   VALUES (?, ?, ?, 'admin', 1, ?, ?, ?)`,
  [crypto.randomUUID(), email, "FoodBuzz Admin", hash, now, now],
);
console.log("Production admin created.");
