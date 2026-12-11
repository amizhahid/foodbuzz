# FoodBuzz reference UI implementation brief

Source of truth: the two UI reference screenshots supplied by the owner on 2026-12-10. Re-attach both screenshots to any AI coding session; they are visual acceptance references, not repository assets.

## Objective
Implement the real FoodBuzz product UI to match the supplied reference: premium Bangladesh food delivery + grocery, deep Midnight Plum surfaces, Warm Gold actions, warm cream backgrounds, high-quality food imagery, compact rounded cards, status chips, and phone-first layouts. Apply one coherent visual system to Android customer/rider/restaurant/admin workspaces, public website, and web admin/partner console. This is implementation work, not another mockup.

## Non-negotiable constraints
- Preserve API contracts, endpoints, payloads, auth/session, OTP/password, cart/checkout calculations, payment verification, order transitions, rider assignment, role permissions, and database schema.
- Do not fabricate functionality, data, ratings, offers, payment confirmations, ETAs, or map positions. Use live API data and existing demo fixtures only.
- No paid services or infrastructure; retain Cloudflare Free compatibility and current dependencies unless essential.
- Preserve loading, empty, error, retry, validation, accessibility, and permission states.
- Keep Customer, Rider, Restaurant Partner, and Admin roles distinct and permission-gated.
- Use Bangladesh conventions: ৳ BDT, +880/local phone formats, bKash/Nagad/Cash on Delivery only where already supported.
- Do not use foodpanda branding/assets/logos. Reference layout only; FoodBuzz owns its identity.
- Prefer existing libraries/components; avoid unnecessary dependencies and large image bundles.

## Brand tokens (already merged; do not replace with the separate unimplemented orange/purple logo concept)
| Token | Hex | Use |
|---|---|---|
| Midnight Plum | #24132F | Login, headers, navigation, admin sidebar |
| Warm Gold | #C79A45 | Primary CTA, selected states, accents |
| Champagne | #F4D58D | Highlights, soft selected surfaces |
| Porcelain | #F8F3EA | Main canvas |
| White | #FFFFFF | Cards and inputs |
| Ink | #241F27 | Main text |
| Muted | #756B78 | Secondary text |
| Success | #23845D | Success/delivered/online |
| Danger | #B54747 | Errors/destructive actions |

Use Inter/system sans. Headings bold and compact; body 14–16px; metadata 12–13px. Controls radius ~12px, cards ~18px, feature panels 24–28px. Use a 4px spacing scale, subtle borders/shadows, visible focus, accessible contrast. Gold buttons need dark/plum text, not low-contrast white.

## Screen inventory and target design

### Android customer
1. **Login / OTP:** full plum branded background, FoodBuzz logo/wordmark, concise welcome copy, existing phone/email auth, gold primary action, alternate sign-in only if supported, clear validation/resend states.
2. **Workspace chooser:** only eligible workspaces; Customer, Rider, Restaurant Partner, Admin cards with warm icon tile, concise description, chevron. Server permissions remain authoritative.
3. **Home:** location row, notification affordance, rounded search, food promo hero, cuisine/category shortcuts, popular restaurants with real images where available, rating/delivery/minimum metadata, favourites, offers/status chips, persistent bottom navigation.
4. **Restaurant detail/menu:** large cover image, back/favourite/share, real rating/meta only, delivery time/fee/minimum, Menu/Offers/Reviews/Info sections, category chips, item rows with thumbnail/name/description/price/add control, sticky cart CTA.
5. **Search & grocery:** search input, Restaurants/Grocery switch, category/essential product shortcuts, popular nearby results; clearly distinguish restaurant search from grocery inventory.
6. **Cart & checkout:** item rows/quantity controls, voucher, subtotal/delivery/discount/total, delivery address, supported payment methods, clear place-order CTA. Preserve server price calculations and validation.
7. **Orders:** All/Ongoing/Completed/Cancelled filters, cards with restaurant, item summary, total, date, status chip, detail action.
8. **Tracking/detail:** map/route only when available, status stepper (confirmed/preparing/picked up/on the way/delivered), ETA only from backend, rider contact only if implemented, payment/order summary.
9. **Account:** profile, addresses, favourites, payment methods, order history, notifications, help, settings, logout. Every destination must work.

### Rider
10. Dashboard: availability toggle, today deliveries/earnings/rating, active delivery, pickup/drop details, Navigate action, Active/Upcoming/Completed where supported.
11. Delivery detail: order/customer/restaurant, status progression, map/navigation/contact only if supported; safe status confirmation.
12. Earnings/history/profile: existing data, account and availability controls.

### Restaurant partner
13. Dashboard: restaurant identity/open status, key metrics, incoming orders, sales, quick actions.
14. Order board: incoming/accepted/preparing/ready; actions match current API.
15. Menu management: categories/items, availability, price, description, image only if API supports it.
16. Sales/reports/settings: existing capabilities only; never invent metrics or settings.

### Admin (Android and web)
17. Overview: KPI cards, order overview/status distribution/recent orders; date ranges only if backed by data.
18. Orders/dispatch: order list, status, payment and rider assignment per existing API.
19. Restaurants/riders/customers: searchable management, verification/active controls, details.
20. Payments/verification/reports/settings: only existing supported functions.

### Public website
21. Responsive landing page: branded hero, food + grocery proposition, categories, how it works, partner/rider calls to action, footer. Do not claim unavailable features.

## Visual rules
- Login is the strongest plum surface. Transaction screens use porcelain/cream backgrounds and white cards; plum for headers/navigation/selected strong panels.
- Gold is primary action/active state. Use plum/dark-gold text on gold.
- Use repository-approved imagery or existing safe image sources. Do not leave emoji as final food photography if real assets exist; if none exist, use tasteful neutral fallbacks and preserve layout.
- Consistent header heights, card radii, spacing, bottom nav, icon weight and typography.
- Sticky bottom actions only where useful; respect system insets and never obscure content.
- Web dashboard: plum fixed sidebar, gold active nav, cream canvas, white elevated panels, KPI cards/charts/tables, responsive mobile navigation.
- Tables must remain usable on phones (responsive cards or horizontal scroll).

## Implementation order
1. Audit navigation, screen files, API models and design tokens; map every screen above to current code.
2. Extend shared primitives (logo, buttons, chips, cards, section headers, loading/empty/error, status stepper).
3. Implement Android customer first, then rider, partner and admin without changing API calls.
4. Polish web partner/admin and public landing page.
5. Refresh preview docs with real implementation screenshots; label static/demo data.
6. Run formatting/lint/type checks and Android/API/web/dashboard tests/builds. Fix regressions.
7. Review phone and desktop breakpoints and gold/plum contrast.

## Definition of done
- Each listed screen is implemented or explicitly marked unsupported by current backend.
- Navigation, forms, buttons, status transitions, cart totals, payment selection and permissions work.
- No inert placeholder controls.
- No unapproved backend/auth/payment/order changes.
- Android debug, API tests/build, web build and dashboard build pass.
- PR summary lists exact screens/files, tests run and known gaps.

## Instructions to another AI
Read this file and `CHATGPT.md` before coding. Inspect current source; this brief is a target, not proof that screens already exist. Treat the two owner screenshots as visual acceptance references and compare each real screen against them. Work on branch `design/full-foodbuzz-reference-ui`, use small reviewable commits, and open a PR rather than pushing to `main`. Report exact files changed and actual test/build results. Never claim a mockup is implemented until code and build confirm it.
