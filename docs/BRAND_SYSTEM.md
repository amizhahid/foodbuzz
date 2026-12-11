# FoodBuzz brand system

Premium direction: **Midnight Plum + Warm Gold**. The identity is designed to feel polished and trustworthy while staying warm and food-led.

## Core palette

| Token | Hex | Use |
|---|---|---|
| Midnight Plum | #24132F | Primary brand, navigation, premium surfaces |
| Warm Gold | #C79A45 | Brand accent, highlights, premium actions |
| Champagne | #F4D58D | Gold highlight and subtle emphasis |
| Porcelain | #F8F3EA | Main light canvas |
| White | #FFFFFF | Cards and elevated surfaces |
| Ink | #241F27 | Primary text |
| Muted | #756B78 | Secondary text |
| Success | #23845D | Successful states |
| Danger | #B54747 | Error states |

## Design tokens

- Display / headings: Inter or system sans, weight 700–800, tight tracking.
- Body: Inter or system sans, 400–500.
- Small controls: 12–14px; body 14–16px; headings 20–32px.
- Radius: 12px controls, 18px cards, 26px feature panels.
- Spacing: 4px base scale (4, 8, 12, 16, 24, 32).
- Focus: 2px Warm Gold outline with visible offset.
- Motion: 150–220ms ease-out; never rely on animation to communicate state.

## Logo files

- `assets/brand/foodbuzz-logo.svg`: horizontal wordmark for web and documents.
- `assets/brand/foodbuzz-icon.svg`: square app / avatar mark.
- `apps/web/favicon.svg`: website favicon.
- Owner logo (adopted 2026-12-10): white chef-hat outline over an orange-gold swoosh "F" with speed lines on a deep plum tile (Android adaptive icon foreground + `ui/Logo.kt` mark use the same artwork as a vector drawable). Wordmark tagline: "GOOD FOOD. GOOD MOOD."

## Implementation notes

The Android Material 3 color scheme, web landing page, and React dashboard share the same semantic palette. Existing API contracts, navigation, authentication, payment flows, and business logic are intentionally untouched in this foundation pass.
