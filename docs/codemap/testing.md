# Testing

Test stacks, fakes, harnesses and coverage floors. Index: `OVERVIEW.md`. Every change ships
with tests for its new paths, warning and error paths included.

## Stacks

- `core:engine`: JUnit 5 + AssertK; fixtures in `testdata/fixtures/` (`providers.md`).
- Android modules: JUnit 4 + Robolectric, in-memory Room.
- No live network, except tests tagged `live` (excluded unless `-Plive`; CI never passes it).

## Coverage (Kover, in `make check`)

- `core:engine` ≥ 97% lines and ≥ 87% branches; `core:data` ≥ 95% lines and ≥ 79% branches;
  each feature's ViewModel classes ≥ 94% lines and ≥ 80% branches
  (`AndroidFeatureConventionPlugin`; composables and Hilt code are not counted, so a new
  ViewModel needs its test). The floors sit just under the measured coverage: raise them as tests
  are added, never lower them to let a change through.
- Pull requests: Codecov (`codecov.yml`) requires 90% of the changed lines covered and lets
  each flag drop at most 0.5%.
- One file's coverage: `./gradlew :core:engine:koverXmlReport`
  (`core/engine/build/reports/kover/report.xml`) or `:core:data:koverXmlReportDebug`
  (`core/data/build/reports/kover/reportDebug.xml`).

## ViewModel tests (`core:testing`)

- Every ViewModel has a `<Name>ViewModelTest`. Declare `MainDispatcherRule` first (it sets Main
  before the ViewModel's properties are built); `keepCollecting(state)` for a `WhileSubscribed`
  state; Turbine for effects; `asSnapshot()` for paged lists.
- `Fake<X>Repository` per core:data repository. Its reads fail (`NotFaked`) until the test sets
  them; its paged lists are `staticPage` (a bare `PagingData.from` never finishes loading and
  `asSnapshot` hangs). Its writes fail with `failNext("op")` (next call only),
  `failOperation("op", e)` or `failure` (all); every write is in `calls`.
- Intermediate states: `MainDispatcherRule(StandardTestDispatcher())` with `runCurrent` /
  `advanceUntilIdle` (`ScanPhotoTest`).

## core:data harnesses

- `ImportHarness`: the real import pipeline on the fixtures (in-memory Room seeded like the
  app, the WorkManager test driver, `FixtureFetcher` serving `testdata/fixtures/`).
- `CriticalJourneysTest` is what the app is for, end to end: every fixture with an expected
  output imports and stores as its parser reads it, and a receipt shows in the list, Home and
  Insights and leaves them all when deleted. A new provider's sample is checked there by itself.
- `ImportConsistencyTest` is the import's all-or-nothing contract (a write refused by an SQL
  trigger, a run cut short in the fetch with `FixtureFetcher.hold`, races, deletions during an
  import).
- `MadeReceipts` (`repository/`) stores receipts made for a test through the real Persister
  (chosen instant, total, kind, merchant, branch, lines); used by `ReceiptListBoundariesTest`
  and `AnalyticsBoundariesTest` for midnight, DST, month and year edges, refunds and ties.
- `ManualExpenseHarness` adds the manual expense, statistics and goals repositories.
- `MigrationTest` (core:database): `MigrationTestHelper` on Robolectric, schemas as test assets.
- `FakeAndroidKeyStore` stands in for the Keystore. `SyncDiscovery` runs on Robolectric's NSD
  and connectivity shadows; `SyncRuntimeTest` syncs two phones over loopback (`SyncTestPhone`,
  sockets with timeouts so a regression fails instead of hanging).

## core:engine

- `FixturesTest`: every fixture against its golden JSON; actual output written to
  `core/engine/build/golden/` on a difference.
- `DriftTest`: every fixture parsed again with each text blanked or garbled and each element
  removed, one at a time: a parser reads the page or throws a `ReceiptException`, never
  anything else.

## Not in `make check`

`QrSampleSetTest` (feature:scan, instrumented: zxing-cpp is native) measures the scanner's
settings (`QrReading`, `FrameQrReader`) on drawn hard codes with made-up links: `make
qr_samples` on a running emulator or device. Change the scanner's settings against its report.
A release-only change is tried on a device with `make install_rc`.
