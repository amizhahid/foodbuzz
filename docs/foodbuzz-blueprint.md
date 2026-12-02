# FoodBuzz — Project Blueprint

**What this is:** a build brief for a foodpanda-style delivery platform, covering Android and web, with four separate surfaces (customer, restaurant, rider, admin). Written to be pasted into Code mode as the opening brief.

**How to read it:** sections 1–4 are decisions and structure. Sections 5–8 are the screens each surface needs. Section 9 defines what a "valid order" is. Section 10 is the build order, and section 11 is the prompt to paste into Code mode.

---

## 1. Scope: v1 versus later

"All the features of foodpanda" is a multi-year product with a staff behind it. FoodBuzz ships as a complete, working loop for **one city, cash on delivery**, then grows. Everything below is deliberately chosen so that phase 1 is not throwaway work.

**v1 (the first release):**
- Customer: browse restaurants by category and area, search, menus with options and add-ons, cart, checkout to a saved address, live order status, order history, reorder, rate a restaurant.
- Restaurant: accept or reject orders, mark preparing / ready for pickup, manage menu and prices, toggle open/closed, see daily orders and totals.
- Rider: see assigned deliveries, accept, navigate to restaurant, confirm pickup, confirm drop-off, see earnings.
- Admin: approve restaurants and riders, manage categories and cities, view every order, set delivery fees and commission, basic dashboard totals.
- Platform: phone or email sign-up, roles, address book, realtime order status, push notifications, delivery fee by distance band, audit of every order state change.

**Deliberately deferred (phase 8+):**
Card and wallet payments, live rider tracking on a map for customers, promo codes and vouchers, loyalty and subscriptions, scheduled and pre-orders, multi-city zone pricing, restaurant payouts and invoices, driver surge/batching, analytics dashboards, in-app chat with the rider, Arabic/Urdu localisation.

**Explicit non-goals for v1:** no video, no A/B testing, no social features, no AWS. Keep the dependency count low enough that one person can reason about the whole system.

---

## 2. Tech stack

| Layer | Choice | Why |
| --- | --- | --- |
| Client apps | **Flutter** (Dart) | One codebase produces Android and web builds. Customer, restaurant, rider and admin all reuse the same packages, so a fix to models or the cart ships everywhere at once. |
| State management | **Riverpod** | Testable, no BuildContext coupling, works the same in apps and web. |
| Navigation | **go_router** | Deep links matter on web (shareable restaurant URLs) and for notifications. |
| Backend | **Supabase** (Postgres + Auth + Realtime + Storage + Edge Functions) | Auth, row-level security, realtime order updates and file uploads in one service, with SQL as the source of truth. |
| Server logic | **Edge Functions** (Deno/TypeScript) | Order placement, fee calculation, rider assignment and payment webhooks must not run on the client. |
| Maps / geocoding | **Google Maps** (flutter_google_maps or a map package) | Needed for address picking and rider navigation. Choose whichever package the Flutter version in use supports; check before committing. |
| Push | **Firebase Cloud Messaging** via `firebase_messaging` | The only reliable cross-platform push on Android, and works on web. |
| Images | Supabase Storage | Restaurant and menu photos. |
| Payments | Deferred. Design the order and payment tables so **Stripe** (cards) or a local gateway slots in without schema changes. | |
| CI | **GitHub Actions** | `analyze` + `test` on every push; a job that builds a debug APK on tags so you can install from GitHub. |

**Backend decision note:** Firebase is easier on day one but its query and pricing model hurts once you need joins like "orders for my restaurant in a date range" and per-role access rules. Supabase gives you real SQL and row-level security, which is what a four-sided marketplace needs. Take Supabase.

---

## 3. Repo structure

One repo, many apps, shared packages. The name is `foodbuzz`.

```
foodbuzz/
├── README.md                     # what it is, how to run each app, env vars
├── .github/workflows/
│   ├── ci.yml                    # analyze + test on push
│   └── android-apk.yml           # debug APK artifact on tag
├── apps/
│   ├── customer/                 # Flutter — Android + Web (the shopper)
│   ├── restaurant/               # Flutter — Android tablet + Web (vendor console)
│   ├── rider/                    # Flutter — Android (the courier)
│   └── admin/                    # Flutter — Web only (back office)
├── packages/
│   ├── fb_core/                  # models, enums, order state machine, failures, validators
│   ├── fb_data/                  # Supabase client, repositories, DTO mapping, caching
│   ├── fb_ui/                    # design tokens, typography, shared widgets, empty/error states
│   └── fb_map/                   # address picking, distance, geocoding wrappers
├── supabase/
│   ├── migrations/               # numbered SQL: 0001_init.sql, 0002_orders.sql ...
│   ├── functions/
│   │   ├── place-order/          # validates cart, fees, creates order atomically
│   │   ├── assign-rider/         # picks a rider for a ready order
│   │   └── notify/               # fan-out push on state change
│   └── seed/                     # demo city, 3 restaurants, 20 menu items, 2 riders
├── docs/
│   ├── order-lifecycle.md
│   └── design-tokens.md
└── melos.yaml                    # workspace commands across apps and packages
```

**Rules that keep this sane:**
- Each app has its own `main.dart`, routing table and theme; it imports only from `packages/`.
- No app ever writes raw SQL or calls `from('table')` directly — all data access goes through `fb_data` repositories.
- Business rules that must not be bypassed (fees, order totals, permissions) live in Edge Functions and in row-level security, not in the UI.
- Every schema change is a numbered migration file, never a manual click in a dashboard.

---

## 4. Data model (v1)

Postgres tables. Every table has `id uuid default gen_random_uuid()`, `created_at timestamptz default now()`, and `updated_at` where rows mutate.

**People and roles**
- `profiles` — id (= auth user id), full_name, phone, email, role (`customer` | `restaurant` | `rider` | `admin`), avatar_url, is_active.
- `addresses` — profile_id, label (Home/Work), line1, area, city_id, lat, lng, instructions.
- `devices` — profile_id, fcm_token, platform. For push.

**Geography**
- `cities` — name, country, is_active.
- `zones` — city_id, name, delivery_fee, min_order, is_active. Restaurants and addresses belong to a zone; that is how fees and coverage work.

**Restaurants**
- `restaurants` — owner_profile_id, name, slug, description, logo_url, cover_url, address_id, zone_id, cuisine_category_id, rating_avg, rating_count, is_approved, is_open, is_active, prep_time_minutes, min_order, commission_pct.
- `restaurant_hours` — restaurant_id, weekday, opens_at, closes_at.
- `menu_categories` — restaurant_id, name, sort_order, is_active.
- `menu_items` — category_id, name, description, image_url, base_price, is_available, sort_order, is_veg (or a diet tag).
- `option_groups` — menu_item_id, name ("Size", "Add-ons"), is_required, min_select, max_select.
- `options` — option_group_id, name, price_delta, is_available.

**Orders**
- `orders` — customer_id, restaurant_id, rider_id (nullable), zone_id, address_snapshot (jsonb: line1, lat, lng, instructions — copy, never a live join), status, subtotal, delivery_fee, service_fee, discount, total, payment_method (`cod` | `card`), payment_status, placed_at, accepted_at, ready_at, picked_up_at, delivered_at, cancelled_at, cancel_reason, customer_note.
- `order_items` — order_id, menu_item_id, name_snapshot, unit_price_snapshot, qty, line_total.
- `order_item_options` — order_item_id, option_id, name_snapshot, price_delta_snapshot.
- `order_events` — order_id, from_status, to_status, actor_profile_id, note, created_at. Append-only history; this is your audit trail and the customer's timeline.
- `order_rejections` / cancellation reasons can live as `settings` values.

**Riders**
- `riders` — profile_id, zone_id, vehicle_type, is_approved, is_online, current_lat, current_lng, last_location_at, rating_avg.
- `rider_earnings` — rider_id, order_id, base_fee, tip, total, settled_at.

**Money and growth**
- `payments` — order_id, method, provider, provider_ref, amount, status, raw_payload. Even with cash only, log the row so refunds and cards slot in later.
- `coupons` / `coupon_redemptions` — schema now, logic later.
- `ratings` — order_id, restaurant_rating, rider_rating, comment, created_by.

**Operations**
- `settings` — key/value: default delivery fee, service fee pct, support phone, currency, max delivery radius. Admin-editable, no deploy needed.

**Indexes that matter from day one:** `orders(status)`, `orders(restaurant_id, created_at desc)`, `orders(customer_id, created_at desc)`, `orders(rider_id, status)`, `menu_items(category_id)`, and a trigram or full-text index on `restaurants.name` and `menu_items.name` for search.

---

## 5. Customer app (Android + Web)

Flutter app, `apps/customer`. Web is a first-class target: restaurant pages must have real URLs so a link can be shared.

**S1. Splash + location gate.** Detects location, or asks for a delivery address. If outside coverage, say so plainly and offer a nearby zone. Nothing else works until a zone is known.

**S2. Onboarding / sign-in.** Phone or email + OTP or password. Keep one account for both platforms. Skip-as-guest is allowed for browsing, forced at checkout.

**S3. Home.** Address bar at top (tap to switch address), search field, cuisine category chips, and restaurant cards: photo, name, rating, delivery time band, delivery fee, open/closed badge, promo badge. Sections: "Free delivery", "Top rated", "New". Pull to refresh.

**S4. Search.** Search across restaurant names and dish names. Recent searches, results grouped as Restaurants / Dishes. Empty state with suggestions.

**S5. Category listing.** All restaurants filtered by cuisine, sortable by rating, delivery time, fee.

**S6. Restaurant page.** Cover, name, rating, open state, delivery time and fee, minimum order, hours. Sections: menu categories with sticky tabs, item cards showing photo, name, description, price, veg/diet tag, availability. Closed restaurants show a banner and disable adding to cart.

**S7. Item detail.** Photo, description, price, quantity, option groups (required single-select, optional multi-select add-ons with price deltas), special instructions, live line total. Add to cart is one action.

**S8. Cart.** Single-restaurant cart, with a prompt to clear when switching restaurants. Line items editable, quantity steppers, note to restaurant, subtotal, delivery fee, service fee, discount placeholder, total. Sticky "Checkout" bar shows the total.

**S9. Checkout.** Address picker (saved addresses + new), delivery time (ASAP only in v1), payment method (cash on delivery only in v1), order summary, place order. The client never computes the total authoritatively — the server does, and a mismatch is refused.

**S10. Order placed / confirmation.** Order number, ETA, "Track order" CTA, summary. This screen is also the entry point to tracking.

**S11. Order tracking.** Vertical timeline driven by realtime status: placed → accepted → preparing → ready → picked up → delivered. Shows restaurant name, items, rider name and phone once assigned, cancel button while before `accepted` (with a reason picker), and a support link. Falls back to polling if realtime drops.

**S12. Orders history.** Active order pinned at the top, then past orders. Each row opens detail with reorder.

**S13. Order detail (past).** Full itemised receipt, fees, status history from `order_events`, "Rate this order", "Report a problem", "Reorder".

**S14. Rate order.** Stars for restaurant and rider, optional comment. One rating per order.

**S15. Profile.** Name, phone, email, saved addresses (add, edit, delete, set default), notifications on/off, language, legal links, sign out, delete account.

**S16. Address add/edit.** Map pin plus manual entry, label, instructions, zone validation ("we don't deliver here yet").

**S17. Notifications inbox.** List of order updates and announcements, each deep-linking to the order.

**S18. Support / FAQ.** Static FAQ list and a contact action (phone or WhatsApp link) from settings.

**Shared states every screen needs:** loading skeleton, empty, offline banner, error with retry. Do not ship a screen that can only render when the happy path works.

---

## 6. Restaurant dashboard (Android tablet + Web)

`apps/restaurant`. Built for a kitchen counter: large tap targets, sound on new orders, no accidental taps within reach of the accept button.

**R1. Sign-in + approval gate.** Email/password. If `is_approved` is false, show a "pending approval" screen with what is missing — never a broken dashboard.

**R2. Orders — live.** The default screen. Columns or tabs per status: New (needs action), Preparing, Ready, Completed, Cancelled. New orders arrive without a refresh: realtime subscription, a chime, and a badge count. Each card: order number, items with options, customer note, delivery or pickup, total to collect, elapsed timer. Actions: Accept / Reject (reason required) on new; Mark preparing; Mark ready for pickup.

**R3. Order detail.** Itemised ticket, customer contact (masked until accepted), rider details once assigned, state history, and a printable/thermal-friendly view.

**R4. Menu manager.** Categories list → item list → item edit. Item edit covers name, description, price, photo upload, availability toggle, veg/diet tag, options and add-ons (required/optional, min/max, price deltas), sort order. Bulk toggle "out of stock" from the item list.

**R5. Pause / resume store.** One prominent switch: open, or paused with a duration (15 / 30 / 60 min). Paused stores are hidden from customers but keep their live orders.

**R6. Store profile.** Name, description, cover and logo, cuisines, address (read-only after approval), phone, prep time, minimum order, opening hours per weekday.

**R7. Today / reports.** Orders count, revenue, average order value, top items, cancellations, for today / 7 days / custom range. Refund and commission lines shown, so the number they see is what they actually earn.

**R8. Ratings.** List of ratings and comments, with the restaurant's reply.

**R9. Settings + sign out.** Notification sound toggle, invoice details, support contact.

---

## 7. Rider app (Android)

`apps/rider`. Android first; it is used one-handed on a moving scooter. Two buttons per order, maximum.

**D1. Sign-in + approval gate.** Same pattern as the restaurant: unapproved riders get a status screen, not a dashboard.

**D2. Online / offline toggle.** Home screen's primary control. Going offline while holding an active delivery is blocked.

**D3. Available deliveries.** Orders that are ready for pickup in the rider's zone, with restaurant, distance to restaurant, distance to customer, total fee, and estimated time. Accept assigns the rider (first come, first served in v1).

**D4. Active delivery.** Two-stage: 1) to restaurant — call restaurant, open maps; "I've picked it up" confirms pickup; 2) to customer — call customer, open maps; "Delivered" with an optional delivery photo or note. What the rider may see of the customer (name, phone, address) is gated by order status on the server.

**D5. Delivery history.** Past deliveries with fee earned and status, by day.

**D6. Earnings.** Today / this week / this month totals, per-delivery breakdown, settlement history. Read-only in v1.

**D7. Profile + docs.** Photo, vehicle type, phone, documents (licence, ID) with upload and approval status, sign out.

**D8. Location heartbeat.** While online, send location at a throttled interval (not a tight loop) so the admin board and the customer's ETA can eventually use it. Stop on offline.

---

## 8. Admin back office (Web)

`apps/admin`. Destructive actions are explicit and confirmed; every state change is written to `order_events`.

**A1. Login.** Admin-role only, no public sign-up. Bootstrap the first admin by hand in the database.

**A2. Dashboard.** Live counters: orders today, GMV, active riders, open restaurants, unassigned orders, cancellation rate. An "unassigned orders" queue that needs attention is the most important widget here.

**A3. Orders.** Filterable table (status, restaurant, rider, date, zone) with a detail drawer: full ticket, timeline, assign or reassign a rider, cancel with reason, refund note, contact both parties.

**A4. Restaurants.** Applications awaiting approval, per-restaurant detail (documents, menu preview, commission percentage), approve / reject, force-close, edit commission and zone, see their order history.

**A5. Riders.** Applications, documents, approve / reject, suspend, view active delivery on a map, earnings summary.

**A6. Customers.** Search by phone or email, order history, disable account, view support tickets.

**A7. Catalogue.** Cuisine categories (name, image, sort order, active) and zones (name, delivery fee, minimum order, boundary radius, active).

**A8. Fees and settings.** Delivery fee bands per zone, service fee percentage, currency, support phone and WhatsApp, max delivery radius, order auto-cancel timeout. Editable without a deploy.

**A9. Reports.** Orders, revenue, commission per restaurant, rider payouts, cancellations by reason, export to CSV, by date range.

**A10. Notifications / announcements.** Broadcast to customer segments (deferred past v1, but screen designed).

---

## 9. Order lifecycle (the contract every surface obeys)

One state machine lives in `packages/fb_core` as an enum plus a transition table. Nothing else may invent a status.

| From | To | Who can do it | Notes |
| --- | --- | --- | --- |
| — | `placed` | Customer (via `place-order` function) | Server computes fees and totals; client total is ignored. |
| `placed` | `accepted` | Restaurant | Sets `accepted_at`, assigns ETA. |
| `placed` | `rejected` | Restaurant | Reason required; refunds any pre-auth, notifies customer. |
| `placed` | `cancelled_by_customer` | Customer | Only before acceptance. |
| `placed` | `cancelled_timeout` | System | Cron after N minutes (from `settings`). |
| `accepted` | `preparing` | Restaurant | |
| `preparing` | `ready_for_pickup` | Restaurant | Enters the rider queue. |
| `ready_for_pickup` | `picked_up` | Assigned rider | Rider must be the assigned one. |
| `picked_up` | `delivered` | Assigned rider | Sets `delivered_at`, opens rating, writes `rider_earnings`. |
| `accepted`/`preparing`/`ready_for_pickup` | `cancelled_by_admin` | Admin | Reason required. |
| `delivered` | `refunded` | Admin | Payment-era concern; row exists in v1. |

**Rules:**
- Every transition writes an `order_events` row with the actor and timestamp. The customer timeline and the admin audit both read from it.
- Transitions are enforced server-side (Edge Function or a Postgres trigger with RLS). A client that sends `delivered` on a `placed` order gets a refusal, not a silent success.
- Status changes broadcast on a per-order realtime channel (and a per-restaurant channel for the console) after the database write succeeds.
- Timers: auto-cancel unaccepted orders, flag orders stuck in `ready_for_pickup` with no rider, and never let a delivered order be edited.
- Money is stored as integer minor units (paisa/cents). Never floats.

---

## 10. Build order (phases)

Each phase ends with something you can open and use, and a commit that passes CI. Do not start a phase before the previous one's "done when" is true.

### Phase 0 — Foundation (repo, backend, CI)
Deliver: monorepo scaffold, four apps that launch to a placeholder screen, shared packages, Supabase project, migration `0001_init.sql` with every v1 table and RLS policies, seed data (1 city, 1 zone, 3 restaurants, 20 items, 2 riders, 1 admin), design tokens in `fb_ui`, `ci.yml` running `flutter analyze` + `flutter test`, README with run instructions.
**Done when:** the customer app runs on an Android emulator *and* in a browser, shows seeded restaurants from the database, and CI is green on the first push.

### Phase 1 — Identity, roles, addresses
Deliver: customer sign-up/sign-in (S1, S2), profile and address book with map picker and zone validation (S15, S16), approval-gate screens for restaurant and rider (R1, D1), admin login (A1). RLS on all four roles.
**Done when:** a customer account can save an address, and a customer token cannot read another customer's addresses.

### Phase 2 — Discovery and menus (read only)
Deliver: home, categories, search, listing, restaurant page, item sheet (S3–S7), admin categories and zones (A7), read-only menus.
**Done when:** you can browse from home to an item with options and see correct prices, on phone and web, with shareable restaurant URLs on web.

### Phase 3 — Cart, checkout, order placement
Deliver: cart (S8), checkout (S9), `place-order` Edge Function with fee and total computation, order confirmation (S10), settings-driven fees.
**Done when:** a real order row exists in the database with correct totals, duplicate submits are impossible (idempotency key), and a tampered client total is rejected.

### Phase 4 — Restaurant side goes live
Deliver: live order feed with accept/reject/preparing/ready (R2, R3), menu manager with photos and options (R4), open/pause switch (R5), store profile (R6).
**Done when:** an order placed in the customer app appears in the restaurant console without a refresh, and accepting it moves the customer's order to accepted.

### Phase 5 — Dispatch and the rider app
Deliver: rider queue and accept (D2–D4), rider history and earnings (D5, D6), `assign-rider` function, admin order assignment (A3, minimal), rider location heartbeat (D8).
**Done when:** an order can complete end to end: customer orders → restaurant accepts and readies → rider accepts, picks up, delivers → customer sees delivered.

### Phase 6 — Trust and retention
Deliver: realtime customer tracking with timeline and cancel window (S11), order history and receipt (S12, S13), ratings for restaurant and rider (S14, R8), reorder, notifications inbox (S17), push via `notify` function.
**Done when:** status changes arrive on the customer's phone as notifications and in-app, and a rating updates the restaurant's average.

### Phase 7 — Admin back office completed
Deliver: dashboard counters (A2), restaurant and rider approvals (A4, A5), customers (A6), settings and fees (A8), reports with CSV export (A9), cancellation and reassignment flows.
**Done when:** you can run a day of orders entirely from the back office without touching the database by hand.

### Phase 8 — Launch hardening
Deliver: crash and error reporting, an empty/offline/error audit of every screen, session refresh and logout correctness, `android-apk.yml` producing a signed release APK, Play Store listing assets, privacy policy, support channel, database backup schedule, rate limits on Edge Functions.
**Done when:** a stranger can install the APK, sign up, and place an order unaided, and you have a way to find out when it breaks.

**Phase 9+ (post-launch, one at a time):** card payments, live rider map for customers, coupons, scheduled orders, multi-city zones, restaurant payouts, loyalty.

---

## 11. Prompt to paste into Code mode

Start a session by pasting this, then work one phase per session:

> I'm building **FoodBuzz**, a food delivery platform — Flutter apps for customer (Android + Web), restaurant console (Android tablet + Web), rider (Android), and an admin web back office, backed by Supabase (Postgres, Auth with row-level security, Realtime, Storage, Edge Functions). One monorepo, shared packages for models/data/UI/maps. The full brief is in `docs/foodbuzz-blueprint.md` (sections 1–10: scope, stack, repo structure, data model, screens, order lifecycle, phases).
>
> **Task now: Phase 0 only.** Do not build any screens beyond placeholders yet. Scaffold the monorepo exactly as in section 3, create the Supabase migration with every v1 table and RLS policy from section 4, add the seed data, implement the design tokens, wire CI, and write the README. Then run it: customer app must launch on the Android emulator and in the browser and list the seeded restaurants from the database. Commit and push when CI is green.
>
> Rules: money as integer minor units; all order status changes go through the transition table in section 9; no app queries Supabase tables directly, everything goes through `fb_data` repositories; every schema change is a numbered migration; do not add dependencies beyond what section 2 lists without asking me first.

Then, for each later phase: *"Now Phase N from section 10: [paste that phase's deliver line]. Its 'done when' is the acceptance test — show me it passing before you commit."*

---

## 12. Rules of engagement for the build

1. **One phase per session.** Long-running sessions blur and produce half-built features across five surfaces.
2. **A phase is done when its stated check passes, not when code is written.** Ask for the check to be demonstrated.
3. **Commit small, push often.** Every green CI run is a restore point.
4. **Protect the database.** Migrations only, and test a destructive migration against a copy before applying it.
5. **Keep the seeded demo data** — it is how you test without waiting for real partners.
6. **Never let the client be the authority on money, permissions or state.** If a rule matters, it lives in Postgres or an Edge Function.
7. **Test the unhappy path once per feature**: order rejected, restaurant closed, rider unapproved, address outside zone, network dropped mid-checkout.

---

## 13. What to expect

Phase 0–3 is a browsing-and-ordering product; that is the point where friends can try it. Phase 4–7 makes it a real marketplace that can run a shift. A single focused developer working with an AI pair should count in weeks per phase, not hours — and the honest measure of progress is the phase check list above, not the number of screens that exist.
