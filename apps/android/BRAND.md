# FoodBuzz Android design system

Current and Next use `FoodBuzzTheme` at the activity root. The source below
is relative to `app/src/main/java/com/foodbuzz/ui`.

- `FoodBuzzDesign.kt` owns the palette, typography, shapes and `Buzz` dimensions.
  Use `MaterialTheme.typography` and allow text to grow vertically for Bangla.
  Use burgundy for primary actions, dark text on gold, cream backgrounds and
  white `BuzzCard` surfaces. Use `BuzzNotice` for results and `OrderBadge`
  for order states; keep the original API state as the input.
- `WorkspaceChrome.kt` provides the unified `FoodBuzzAppHeader`, navigation,
  fields, `FoodBuzzPrimaryButton`, icons and empty states. Keep status bar
  insets in the shell. `Common.kt` provides `BrandLoader` and `formatTaka`.
- Use `BuzzDialog` for short confirmations, `BuzzSheet` for long forms with
  pinned actions and `BuzzOption` for single-choice payment rows. Preserve
  busy, permission and payment checks in the calling screen.
- `CatalogPhoto` uses the merchant image with local category artwork underneath.
  The two promotional WebPs are reserved for `FoodBuzzBanner`. They are
  resized copies of Pexels photos [1624487](https://images.pexels.com/photos/1624487/pexels-photo-1624487.jpeg)
  and [7625056](https://images.pexels.com/photos/7625056/pexels-photo-7625056.jpeg)
  ([license](https://www.pexels.com/license/)). Keep the official logo assets.

Add translated labels in both `res/values/brand.xml` and `res/values-bn/brand.xml`.
Keep wire keys, merchant copy and user messages separate from display labels.
Language selection is available at sign-in and in shared profile settings.
Android 13+ uses the platform app locale; older versions use an activity preference.
Some validation messages, operational forms and secondary actions remain in English.

## Verification

From `apps/android`, run:

```sh
./gradlew :app:compileStandardDebugKotlin :app:compileNextDebugKotlin \
  :app:testStandardDebugUnitTest :app:testNextDebugUnitTest
```

Inspect `app/build/reports/paparazzi/{standardDebug,nextDebug}/index.html`.
`BrandScreenshotTest.kt` renders sign-in, location onboarding, promotional
artwork, payment and order states, including narrow Bangla controls at 115%
font scale. These are host renders. Validate locale changes, system splash,
keyboard, push notifications, rider location and live order flows on devices.
