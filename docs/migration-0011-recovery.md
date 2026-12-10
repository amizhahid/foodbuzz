# Migration 0011 — Global Categories: Recovery / Rollback Procedure

Scope: `apps/api/migrations/0011_global_categories.sql`
(additive: `global_categories` table, `menu_items.global_category_id`,
`discovery_collections.cuisine_ids`, seeded registry, name mapping).

## What the migration changes

1. Creates `global_categories` and seeds 15 permanent IDs
   (`biryani`, `grill-kebab`, `burgers`, `pizza`, `bengali`, `haleem`,
   `tea-coffee`, `healthy`, `drinks`, `desserts`, `chicken`, `beef`,
   `fish`, `snacks`, `other`).
2. Adds `menu_items.global_category_id` (FK → `global_categories.id`).
3. Maps existing items by exact normalized category name or the
   documented synonym list in the migration file. Ambiguous/custom
   names (`biriyani`, `tea & drinks`, `Sides`, `Cafe`, `Bowls`,
   `Fast Food`, `Fries`, `Specials`) are intentionally NOT mapped.
4. Adds indexes `idx_menu_items_global_category`,
   `idx_global_categories_active`.
5. Adds `discovery_collections.cuisine_ids` (default `'[]'`).

Original `menu_items.category_id` values are never modified.

## Rollback (return to pre-0011 behavior)

Order matters: **redeploy the previous Worker first** (the pre-0011
code does not read the new columns; the 0011 code requires them).

1. Roll back the Worker deployment (previous version via
   `wrangler deployments list` / rollback, or redeploy the previous
   commit). Verify `GET /v1/health` and a public menu fetch.
2. Run the data rollback (D1, remote or local as appropriate):

   ```sql
   DROP INDEX IF EXISTS idx_menu_items_global_category;
   DROP INDEX IF EXISTS idx_global_categories_active;
   UPDATE menu_items SET global_category_id = NULL;
   ALTER TABLE menu_items DROP COLUMN global_category_id;
   ALTER TABLE discovery_collections DROP COLUMN cuisine_ids;
   DROP TABLE global_categories;
   ```

   The index drops must come first (SQLite refuses to drop a column
   still referenced by an index — verified during the audit).
3. Verify:
   - `SELECT COUNT(*) FROM menu_items` unchanged vs. pre-rollback.
   - `SELECT COUNT(*) FROM menu_items WHERE category_id IS NOT NULL`
     unchanged (custom assignments intact).
   - Partner menu (`GET /v1/partner/menu`) and public menu render
     with pre-0011 shapes.

## Forward recovery (re-apply after rollback)

1. Redeploy the 0011 Worker version.
2. Re-run `0011_global_categories.sql` verbatim:
   - `INSERT OR IGNORE` restores the 15 seeded globals.
   - `ADD COLUMN` succeeds (columns were dropped).
   - The mapping UPDATEs deterministically restore the seeded mapping
     (locally verified: 18 of 33 items; exact counts depend on data).
3. **Known loss boundary (by design):** global categories created by
   admins *after* the original migration, and explicit assignments to
   them / to seeded globals made after the migration, are not
   recreated by the migration. Recreate those categories via
   `POST /v1/admin/categories` and reassign items via the partner
   menu APIs. Item totals and custom `category_id` assignments are
   never affected either way.

## Data-only rollback (fastest safe option)

If the schema itself is fine but mapped data is wrong:

```sql
UPDATE menu_items SET global_category_id = NULL;  -- keep columns/table
```

Then re-run only the mapping UPDATE block from the migration file to
restore the deterministic mapping. No redeploy needed.

## Verified procedure

Exercised on a disposable copy of the local D1 database
(2026-12-10 audit): snapshot → rollback SQL → pre-0011 SELECT shapes
still work, totals and custom assignments preserved → forward
re-apply → deterministic mapping restored exactly (18 mapped),
`cuisine_ids` column restored. See PR #16 Update 40.
