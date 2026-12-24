// Read-only deployment check using the same readiness code as the dashboard.
// Never create a login, access token, or activation record.
import type { Env, UserRow } from "../src/env";
import { fullStatus, openingSummary, resolveFreshStart } from "../src/lib/freshStart";

function readOnly(id: string) {
  const path = `https://api.cloudflare.com/client/v4/accounts/${process.env.CLOUDFLARE_ACCOUNT_ID}/d1/database/${id}/query`;
  return {
    prepare(sql: string) {
      if ((!/^\s*SELECT\s/.test(sql) || sql.includes(";")) && sql !== "PRAGMA foreign_key_check")
        throw new Error("Only read checks allowed");
      let params: unknown[] = [];
      async function all() {
        const response = await fetch(path, {
          method: "POST",
          headers: { authorization: `Bearer ${process.env.CLOUDFLARE_API_TOKEN}`, "content-type": "application/json" },
          body: JSON.stringify({sql,params}),
        });
        if (!response.ok) throw new Error(`Staging readiness query failed (${response.status})`);
        const body = await response.json();
        if (!body.success || !body.result[0]?.success) throw new Error("D1 read failed");
        return body.result[0];
      }
      return {
        bind(...values: unknown[]) { params = values; return this; },
        all,
        async first() { return (await all()).results[0] ?? null; },
      };
    },
  } as unknown as D1Database;
}

const [source, candidate] = process.argv.slice(-2);
if (source === candidate || ![source,candidate].every(id => /^[0-9a-f-]{36}$/.test(id)))
  throw new Error("Invalid staging identifiers");
const env = await resolveFreshStart({
  ENVIRONMENT:"staging", FRESH_TEST_DATA:"true", FRESH_START_ID:candidate,
  DB:readOnly(source), FRESH_DB:readOnly(candidate),
  JWT_SECRET:"unused-source", FRESH_JWT_SECRET:"unused-candidate",
} as Env);
if (env.freshState !== "prepared") throw new Error("Expected an inactive staging candidate");
const admin = await env.DB.prepare("SELECT id,email FROM users WHERE role='admin' AND is_active=1 AND deleted_at IS NULL LIMIT 1").first<UserRow>();
if (!admin) throw new Error("Missing staging administrator");
const status = await fullStatus(env,admin,await openingSummary(env.DB, Date.now()));
if (status !== "test") throw new Error(`Staging readiness: ${status}`);
console.log("Fresh start preview verified: test copy ready, original staging still active.");
