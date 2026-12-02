# FoodBuzz

Food all in one place — a food delivery platform for Android and the web, with separate experiences for customers, restaurants, riders and admins.

> **Status: planning.** The repository currently contains the project blueprint. No application code has been written yet; Phase 0 in the blueprint scaffolds it.

## What FoodBuzz is

A four-sided delivery marketplace:

| Surface | Who it is for | Platform |
| --- | --- | --- |
| **Customer** | People ordering food — browse restaurants, build a cart, track the order | Android + Web |
| **Restaurant** | Kitchens taking and preparing orders, managing their menu | Android tablet + Web |
| **Rider** | Couriers picking up and delivering orders, tracking earnings | Android |
| **Admin** | Operations — approvals, orders, fees, zones, reports | Web |

## Planned stack

- **Clients:** Flutter (one codebase, Android and web targets), Riverpod for state, `go_router` for navigation
- **Backend:** Supabase — Postgres, Auth with row-level security, Realtime, Storage, Edge Functions
- **Push:** Firebase Cloud Messaging
- **Maps:** Google Maps for address picking and rider navigation
- **CI:** GitHub Actions (`analyze` + `test`, plus a debug APK build)

## Documentation

- [Project blueprint](docs/foodbuzz-blueprint.md) — scope, tech stack, repo structure, data model, every screen for all four surfaces, the order lifecycle, and the phased build order.

## Build phases

The blueprint defines nine phases, each with an explicit "done when" check:

0. Foundation — repo, shared packages, database schema, seed data, CI
1. Identity, roles, addresses
2. Discovery and menus (read only)
3. Cart, checkout, order placement
4. Restaurant console goes live
5. Dispatch and the rider app
6. Trust and retention — tracking, history, ratings, notifications
7. Admin back office completed
8. Launch hardening

The first usable milestone is Phase 3, where an order can be placed and read back. Phase 5 is the first time an order completes end to end.

## Getting started

Nothing to run yet. Once Phase 0 lands, this section will list the Flutter toolchain version, how to start each app, and how to point them at a Supabase project.

Environment secrets will live in a `.env` file that is git-ignored — no keys are committed to this repository.
