# Code map: start here

How the app is built, so a session finds the right files without reading them. This is the
index: read it, then only the topic file your task touches.

**Lookup order:** this file → one topic file → `rtk grep -n '<narrow pattern>'
docs/codemap/SYMBOLS.md` (generated: every declaration with its file and line; thousands of
lines, never open it whole; grep `'class ImportService'`, not `Receipt`) → open only that line
range of the source.

| Topic file | Read it when the task touches |
|---|---|
| `import-pipeline.md` | scan, share, photo or paste intake; ImportService, ImportWorker, Persister; retries, remedies, Try now; the engine entry point; SafeFetcher |
| `providers.md` | a receipt source: the registry, link forms, parsers, sanitizers, fixtures, text helpers |
| `data-layer.md` | tables, migrations, fixed-point columns, paging and list SQL, stored receipt JSON, repositories, DI, the database key, manual expenses, chain logos, backup |
| `sync.md` | household sync: merge and shape, pairing, connection, VAT repair |
| `ui.md` | ViewModel, Route and Screen; navigation; tab header; strings and formatting; periods |
| `testing.md` | test stacks, fakes, harnesses, coverage floors, drift and QR sample tests |

Design documents: `docs/design/ui-redesign.md` (the look; UI work only) and
`docs/design/household-sync.md`.

## What the app promises

Receipts never leave the phone: no account, no analytics, no crash reporting. Network traffic
is HTTPS to the receipt providers' hosts (`providers.md`), the household's phones on the local
network when sync is on (`sync.md`), and `api.github.com` only when the user taps the version
in Settings (core:engine `update/ReleaseCheck.kt`). Data is in a SQLCipher database; cloud
backup is off (`allowBackup=false`, `dataExtractionRules`); the user's encrypted export is the
only backup.

Not built yet: backup reminder, restore from onboarding, app lock, hide content
(`FLAG_SECURE`), delete all data, light theme, the app's own baseline profile and a
macrobenchmark. What is left of sync: `docs/design/household-sync.md`, "Not built yet".

## Modules and dependency rules

```
app                Application, MainActivity, AppViewModel, nav graph (ui/EksodaApp.kt,
                   ui/Destinations.kt, ui/MainTabs.kt), Hilt root
core:engine  (JVM) Pure Kotlin rules: providers, fetcher, matching, prices, analytics math,
                   sync merge. NO android.*. Explicit API
core:model   (JVM) Domain types the UI sees (Receipt, Money, ImportJob, Period, filters…)
core:database      Room + SQLCipher: entities, DAOs, migrations, CategorySeed
core:data          Repositories (interface + Impl), imports/, backup/, sync/, KeyManager,
                   WriteCoordinator, Fixed, DI modules (di/)
core:designsystem  Theme, components (SectionCard, StatRow, TabHeader, navigation bar/rail…),
                   chart/
core:ui            Shared composables and text helpers (formatMoney, importErrorRes…),
                   ReceiptLink.kt, MerchantLogos.kt
core:testing       Test-only: MainDispatcherRule, keepCollecting, Fake<X>Repository, staticPage
feature:*          Screens. See only core:data interfaces, core:model, core:ui,
                   core:designsystem (the eksoda.android.feature plugin)
build-logic        Convention plugins; Quality.kt (Spotless, detekt, Kover); NoTelemetryCheck.kt
```

Packages: `io.eksoda` (app), `io.eksoda.engine`, `io.eksoda.core.<module>`,
`io.eksoda.feature.<feature>`, under `src/main/kotlin/`. Short paths in these files drop that
prefix: `core/data/util/Fixed.kt` is `core/data/src/main/kotlin/io/eksoda/core/data/util/Fixed.kt`.
SDK: `minSdk` 26, `targetSdk` 36, `compileSdk` 37.

## Hard rules that are easy to break (beyond CLAUDE.md)

- `BigDecimal` from `String`/`Long` only (detekt; only `core:designsystem/chart` converts to
  Float, for drawing). Compare with `compareTo`.
- No `android.util.Log`, `println`, `GlobalScope`, `java.util.Date`/`Calendar` (detekt).
  Inject `Clock` and dispatchers.
- Receipt URLs are stored only in `receipt.source_url` and `import_job.submitted_url`; never in
  nav args, the clipboard or on screen. Log host + `fingerprint(url).take(12)` only. They leave
  the app only through core:ui `openReceiptLink` after `ConfirmOpenReceiptLinkDialog`.
- OkHttp only in `core:engine`. No Firebase, ML Kit or GMS (`:app:checkNoTelemetry`).
- Release builds are minified by R8 (arm ABIs only): a class looked up or stored by name needs a
  keep rule in `app/src/main/keepRules/*.keep`. Try release-only changes with `make install_rc`.

## Keeping the map current

- A change that alters a module, a pipeline step, a pattern or a rule updates its topic file in
  the same change. A new area gets a topic file and a row in the table above.
- Write rules and entry points (a symbol and one line), not what the code and its tests already
  say; the history of a decision goes in CHANGELOG or a code comment.
- Keep this index under 6 KB.
- Run `make codemap` after adding, moving or renaming declarations; `make check` regenerates
  SYMBOLS.md and CI fails when the committed one is stale.
