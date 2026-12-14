# Data layer

Room, repositories, manual expenses and backup (core:database, core:data). Index:
`OVERVIEW.md`. What the import writes is in `import-pipeline.md`; synced tables are in
`sync.md`.

## Tables and migrations

- **Tables** (`core/database/.../entity/Entities.kt`, `HouseholdEntity.kt`, `BudgetEntity.kt`,
  `ManualExpenseEntity.kt`): household, category (19 system ones seeded, `CategorySeed`),
  budget (id `total` or the category's id), merchant, store, product,
  merchant_product_mapping, receipt, receipt_item, manual_expense, manual_expense_item,
  import_job, tombstone. Local to the phone (`SyncEntities.kt`, never backed up or synced):
  sync_peer, sync_event.
- One database file is one household (no `household_id`). UUID `TEXT` ids;
  `created_at`/`updated_at` epoch ms UTC; `issued_local_date` is `YYYY-MM-DD` in the household
  zone (`HouseholdZone`).
- Deletes write a `tombstone` row (a receipt's with its `natural_key`,
  `SyncSchema.naturalKey`; a merged product's with `replaced_by`).
- `receipt.source_url` is null on a receipt that came from another phone by sync.
- `EksodaDatabase` (version in the class), `exportSchema = true`, schema JSON in
  `core/database/schemas/`. **Every schema change needs a migration that keeps the data**: an
  `AutoMigration` when Room can derive it, else a `Migration` in `core/database/Migrations.kt`
  added in `DatabaseModule.addMigrations`; plus a case in `MigrationTest`. There is no
  destructive fallback. A migration never reads receipt JSON (one damaged row must not stop the
  database opening).
- A new table goes in `BackupArchive.TABLES` (household data) or `BackupArchive.LOCAL_TABLES`
  (about this phone). A synced one also needs a `SyncSchema` `TableSpec` (`sync.md`).

## Columns and queries

- **Decimals** are fixed-point `Long` columns with a suffix: `_minor` (2), `_e2` (2), `_e4` (4),
  `_e6` (6). Convert only with `core/data/util/Fixed.kt` (`Fixed.toLong(v, Fixed.E4)`,
  `Fixed.toDecimal(l, Fixed.MINOR)`).
- **Long lists** (receipts, products, review, imports) page with `listPagingConfig`
  (`repository/ListPaging.kt`). Filters go in the query, never in Kotlin over a loaded list.
  One query per ordering (`ProductDao.pagingByName` walks the `normalized_name` index; never a
  `CASE` in ORDER BY).
- **Counts and pickers** get their own light query (`ImportJobDao.observePendingCounts`,
  `CatalogRepository.getCategoryList`, `ReceiptOptionsRepository`). One-shot reads are
  `suspend` queries, never `observe().first()`. A ViewModel deriving two flows from one cold
  flow shares it (`shareIn`).
- **Writes** touching receipts, products or mappings go through `WriteCoordinator.write { }`
  (Mutex + transaction). Reads are Room `Flow`s; lists are Paging (`PagingSource` in the DAO,
  `Pager` in the repository).
- **Receipt list SQL:** `repository/ReceiptQuery.kt` builds a `SimpleSQLiteQuery` with bound
  args on `ReceiptDao.LIST_SELECT` (the `ReceiptListRow` projection: never `source_data` or the
  URL, only whether it came from another phone). `ROW_SELECT` is for one receipt. Search is
  `instr(normalized_col, :key) > 0` on `normalizeText(query)`. Orderings end with the id in the
  same direction, matching the `(issued_at, id)` and `(gross_total_minor, id)` indexes.

## Stored receipt data

- The detail's payments, VAT analysis, time precision and warnings come from the row's JSON
  (`source_data`, `validation_warnings`) through core:engine `persist/StoredReceipt.kt` (next to
  the writer, `sourceData`), mapped in `ReceiptRepositoryImpl`. The receipt always opens: a part
  that cannot be read is left out, `StoredReceipt.damaged` is set and the detail shows one
  `ReceiptWarning.STORED_DATA_UNREADABLE`. The fallback for every strictly read column is in
  the comment above the mapping in `ReceiptRepositoryImpl`; one row never breaks a list.
- A damaged `issued_local_date` is derived again from `issued_at` whenever the row is written
  (`ReceiptWarningFlags.repairedDay`, `REPAIRED_VERSION`); until then SQL over days keeps
  `ReceiptDao.READABLE_DAY`, so it counts on no day rather than a wrong one.
- **Has warnings** is one answer everywhere: `receipt.has_warnings`, always set through
  `ReceiptWarningFlags.of` (Persister, `SnapshotStore.apply`, `BackupArchive.restore`), and
  refreshed by `ReceiptWarningRefresh` at the first start under each `StoredReceipt.RULES`
  (raise RULES when what counts as damage changes). A new receipt writer must set it (no Kotlin
  default on `ReceiptEntity.hasWarnings`).

## Repositories and DI

- Repositories return `core:model` types: `Result<T>` for suspend calls, `Flow` for reads.
  Mapping is private in the `*Impl` (`toModel()`), with `HouseholdZone.current()` for dates.
- Receipt, Import (the same `ReceiptRepositoryImpl`), ReceiptOptions, ReceiptFilterStore
  (last filters in DataStore, ids only), Household, Product, Review (queue, link, create,
  reclassify), Catalog (categories, merchant rename and default category;
  `CatalogException`), Analytics (over `AnalyticsDao`; `changes()` re-emits on table changes),
  Goals (budgets and the e-payment target; rules in core:engine `analytics/Budgets.kt`,
  `analytics/EPayments.kt`), Settings, Backup (`BackupException(BackupError)`), Update
  (core:engine `ReleaseChecker`; `UpdateCheckException`), ManualExpense, Sync (`sync.md`).
- The e-payment total counts card/bank receipts whole and `mixed` ones by their card and bank
  payments (core:engine `electronicPartOf`).
- `products/AutoCategoryBackfill` categorizes old products and merchants once (versioned in
  preferences).
- DI: `di/AppModule.kt` (Engine, WorkManager, DataStore, `@ApplicationScope`,
  `RepositoryModule` @Binds), `di/SyncModule.kt`, `di/DatabaseModule.kt` (the database and one
  `@Provides` per DAO), `di/CoreModule.kt` (`Clock`, `@IoDispatcher`, `@DefaultDispatcher`).
  Parsing and analytics on Default, database and network on IO.
- Database key: `db/KeyManager.kt`, the only code touching keys. 32 random bytes wrapped by an
  AES-GCM Android Keystore key in `noBackupFilesDir`, passed as a raw key (`sqlCipherRawKey`).
  If unwrapping fails, never create a new empty database over the old file.

## Manual expenses

A purchase without a receipt to scan, entered by hand: its own tables (`manual_expense`,
`manual_expense_item`), never a fake receipt, so duplicate detection never sees it.

- Rules: core:engine `expenses/ManualExpenses` (amount limits, lines, payment methods, no future
  day, text cleaning, `spentAt`). Line prices: core:data `products/ManualLinePrices`.
- `ManualExpenseRepository` saves (refusals are `ManualExpenseException(ManualExpenseError)`):
  a new line name becomes a product in the expense's category (or reuses one of that normalized
  name); lines keep their ids by position, removed ones get a tombstone.
- The receipt list unions them in (`ReceiptDao.MANUAL_LIST_SELECT`, same columns as
  `LIST_SELECT`) unless a receipt-only filter is set; rows are `HistoryEntry`. Analytics add
  them in separate `AnalyticsDao` queries (`manual*`, `MANUAL_PARTS`); categories by part via
  `combineCategoryBuckets(manual = …)`. Their lines are in a product's price history
  (`PriceEntry.manual`).
- Synced and backed up like receipts. The form is feature:receipts `manual/`
  (`ManualExpenseDestination(expenseId?)`).

## Chain logos

core:engine `merchants/Brand.kt` (`merchantBrand`) maps a merchant's VAT number to a chain,
never its name alone. core:data `repository/Brands.kt` fills `Merchant.brand` /
`MerchantSummary.brand`; `MerchantAvatar` draws the logo. A new chain: a `Brand` entry (engine),
the same-named `MerchantBrand` (model; a test keeps them in step), a drawable
(`res/drawable/merchant_logo_*.xml`, source and license in its header) and its arm in `core:ui`
`MerchantLogos.kt`.

## Backup (`core:data/backup/`)

- `BackupFile.kt`: `EKSODABK` | header length (uint32 BE) | header JSON (format, app version,
  created at, PBKDF2-HMAC-SHA256 600k iterations + 16-byte salt, 12-byte nonce) | AES-256-GCM
  ciphertext. The header is the GCM additional data; the passphrase is NFC-normalized and never
  stored.
- `BackupArchive.kt`: a ZIP of `manifest.json` + `<table>.ndjson`, rows by column name (older
  files restore), decimals as strings without the suffix (`"gross_total": "32.10"`). `TABLES`
  is parents first; a test checks it lists every table.
- Restore replaces everything in one `WriteCoordinator` transaction (deferred foreign keys,
  then `foreign_key_check`), then requeues pending import jobs.
- Export and restore run in `@ApplicationScope`, not WorkManager (worker input is stored
  unencrypted; the passphrase must never reach disk). Passphrase fields use `remember`, not
  `rememberSaveable`. Files go through the Storage Access Framework.
