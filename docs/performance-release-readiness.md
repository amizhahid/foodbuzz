# Workspace-performance changes — final release-readiness review

Date: 2026-12-11 · Commits reviewed: `e95abc9` (backend batch serializer,
live on staging), `1dbba49` (Android parallel loading), `558031b` (GET
dedupe + FBPerf instrumentation), plus this review's cancellable-execute
change. **No APK built in this review** (permanent no-APK rule).

## Critical issues

**None found.** No correctness, authorization, or data-loss defects in the
reviewed diffs. The one functional bug caught during the wider perf work
(hidden-state ETag suffix outside quotes) was in the announcement schedule
feature, fixed before deploy.

## Medium risks

1. **Blocking OkHttp (mitigated in this review, branch-only):**
   `execute()` blocked an IO thread until response/timeout, so cancelled
   screens’ requests lingered server-side. Now replaced with async
   `enqueue` + `suspendCancellableCoroutine` (`invokeOnCancellation →
   call.cancel()`), resume-once guarded, body read inside `use{}` before
   resume. Compile-verified both flavors; no device test exists — first
   authorized build should watch `FBPerf` logs during rapid switching.
2. **Early-unblock empty flashes:** Admin/Partner/Rider set `loading=false`
   after core data; secondary sections (banners, promos, reviews,
   categories, announcement config, earnings/history counters) fill in
   moments later and may briefly render their empty states. Cosmetic only;
   no wrong data is shown (core operational lists are awaited first).
3. **Re-entry refetch:** switching away and back re-runs loads by design
   (freshness). In-flight dedupe covers overlaps only while a request is
   actually running; rapid back-and-forth after completion refetches —
   bounded, parallel, and safe.

## Low risks / observations

- **FBPerf logs** contain method + path (IDs included, query strings
  excluded) + status + duration, Next builds only, no headers/bodies/
  tokens/PII. Standard flavor never logs (runtime-gated). Logcat is
  app-scoped on modern Android.
- **Dedupe edge cases reviewed:** failures propagate identically to all
  awaiters and clear the entry (next call retries fresh); cancelling one
  caller does not cancel the shared call for others; entry removal is
  identity-checked; keys include token hash (no cross-account leakage);
  POSTs excluded. One benign quirk: the first finisher removes the entry
  while other awaiters still hold the deferred — a late third caller may
  duplicate one network call (correctness unaffected).
- **Memory:** all polling loops are `LaunchedEffect`-bound (Home 60s +
  banner pager, Orders GPS 10s, Partner orders 20s, Rider GPS) — cancelled
  on dispose; no `GlobalScope`; dedupe map empties on completion; Coil
  cache is the existing singleton. No unbounded growth found.
- **Home load restructure:** restaurants failure cancels parallel siblings
  (same visible error behavior as before); address→discovery dependency
  preserved.

## Remaining technical debt

- Discovery handler TTFB ~0.6–0.74s on staging (sequential-by-design dedup
  semantics) — untouched; needs its own correctness-first pass.
- No skeleton screens for secondary dashboard sections (empty-state flash
  above) — polish item for a future approved build.
- Workspace state is recreated per switch by design (isolation > speed);
  parallel reload makes it cheap.
- `FBPerf` is logcat-only; no aggregation/alerting (by design for now).
- Device measurements still outstanding — first authorized build should
  capture `FBPerf` tap→frame + per-request lines for the six switch pairs.

## Tests actually performed

- Backend: `tsc` clean; reviews/orders suite green; vitest 16/16;
  batch-vs-single deep-equality local (customer+partner) and on live
  staging (disposable order, compared, cancelled).
- Android: both flavors compile after every change in `1dbba49`,
  `558031b`, and this review's cancellable-execute change. **No packaging
  task has been run** (compile tasks only).
- Staging health at review time: `/health` 200 (env=staging), `/v1/config`
  200 (~0.25s), discovery 200 (~0.6s), customer orders list (batch path)
  200. Live config is now **v9** (announcement edited to
  “Welcome to FoodBuzz, Enjoy your Food in Chandpur With FoodBuzz.” with
  `icon:"bell"` + `brand_name` present — published outside this session,
  consistent with owner testing of the new admin panel; deployed
  validator accepts the full current schema).

## Exactly what requires a future APK (all branch-only today)

1. Parallel dashboard loads + early shell unblock (`1dbba49`) — Admin,
   Partner, Rider, Home, probing.
2. In-flight GET dedupe + FBPerf instrumentation (`558031b`).
3. Cancellable OkHttp execute (this review).
4. Discovery error/retry card (`5638b99`).
5. Android admin Announcement tab (`04ec0f5`).

Already live without any APK: backend batch serializer (`e95abc9`),
announcement scheduling/schema (`fa2e158`), remote branding/content.

## Verdict

**Ready for an explicitly authorized build** from a risk standpoint:
no critical issues, medium risks are understood and bounded, and the
changes are compile-verified with staging proof for the backend half.
The build itself remains blocked solely by the owner’s authorization
phrase. Recommended first-build checks: install over v9, switch through
all four workspaces twice, confirm `FBPerf` tap→frame ≪ previous
experience and no error-state regressions, then announce comparisons
Customer↔Admin/Rider/Restaurant in both directions.
