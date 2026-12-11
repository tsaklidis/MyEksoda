# Import pipeline

From a scanned or shared link to a stored receipt. Index: `OVERVIEW.md`. The receipt sources
themselves are in `providers.md`; the tables the pipeline writes are in `data-layer.md`.

## Intake (feature:scan, app)

- `ScanViewModel`: the camera skips a link already sent this session; a photo or a paste always
  sends it; a link whose submit failed unexpectedly is forgotten, so any of the three retries it.
- Photos: `PhotoQrReader` (zxing-cpp `QrImageDecoder`).
- Shares: `MainActivity` → `SharedReceipt.fromShare` → `AppLaunch.Share` → `ShareImportDialog` /
  `ShareImportViewModel`. Text with a link, or a picture or PDF from another app's content
  provider (never `file://` or Eksoda's own providers); a link in the text comes before a file
  shared beside it; anything else is `Unreadable` ("no receipt link").
- Files (`SharedReceipt.Files`) go through `SharedFileDecoder`: pictures by `QrImageDecoder`,
  PDFs by `PdfQrDecoder` (`PdfRenderer`, at most 8 pages: first two, last, then those between),
  then the other reader if the first found no link. A pipe that cannot be seeked is never saved
  to disk to read it.
- One rule picks the receipt's code among several (a page's codes, a PDF's pages, the readers,
  the shared files): `ReceiptLinks.receiptCode`, the first https link, else the first code.
- Bitmap limits: `QrBitmaps`.
- Scanner tuning (`QrReading`, `FrameQrReader`) is measured by `QrSampleSetTest`
  (`testing.md`).

## The pipeline

```
ReceiptRepository.importReceipt(url)          core:data repository/ReceiptRepositoryImpl
→ ImportService.submit(rawUrl)                core:data imports/ImportService
    engine.resolve(url): Rejected(code) on an invalid or unsupported link, nothing stored
    upsert import_job by (provider_code, url_identity) under WriteCoordinator
    → ImportSubmission.Queued / AlreadyImported / AlreadyPending / Rejected
    ImportScheduler.enqueue(jobId, userInitiated): unique work "import-<id>", KEEP, network
    CONNECTED; user-started runs are expedited from Android 12 only
→ ImportWorker (HiltWorker)                    core:data imports/ImportWorker
    claim → engine.read(link) [fetch → parse → validate] → Persister.persist + complete,
    one transaction: all of it or none
    failure → recordFailure: schedule [60s, 5m, 30m, 2h, 6h, 24h] ±10% as NEW delayed work
    (never Result.retry() for the schedule), or fail. Result.retry() only when the failure
    itself cannot be written (the claim's attempt count ends it)
→ Persister.persist                           core:data imports/Persister
    resolveMerchant → resolveStore → findExisting (duplicate) → receipt row → items
    (classify, match via mappings + code-reuse guard, createProductAndMapping with package
    suggestion, normalized prices)
→ ImportNotifier: opt-in, only when the app is not visible, never the URL
ImportStartup (app start): the after-update retry (ErrorCode.retriedAfterUpdate) once per
versionCode; requeue pending jobs.
```

- **Deleted receipts stay deleted.** A receipt deleted (a tombstone on any of its unique keys,
  local or synced) after the job's `requested_at` is not written; the job completes as
  `receipt_deleted` (`Persister.deletedSince`, read again in the write transaction).
  `requested_at` is set by a scan, share, paste or Retry (`ImportJobDao.requestAgain`), not by
  the after-update retry.
- **Try now.** A pending job with an error is waiting (`ImportJob.waiting`). "Try now"
  (`ImportService.retry`) or the link scanned or shared again (submit answers `Queued` and
  stores the new link, `ImportJobDao.relink`) makes it due now: `ImportJobDao.tryNow` (the
  coming attempt does not count against the schedule) and `ImportScheduler.runNow` (REPLACE
  with an expedited run). A job already due is left as it is (KEEP), so a second tap gives no
  second attempt.
- **Remedies.** A failed job's remedy (core:model `ImportRemedy`) is one rule, the engine's
  `ErrorCode.remedy` (`remedyFor`, mapped by `ImportService.remedyOf`): Retry when the user may
  (`userMayRetry`, which includes `RetryPolicy.ON_REQUEST` errors the worker does not retry by
  itself, such as `provider_refused`), else the after-update retry when promised, else "Scan
  again". `ImportService.retry` enforces it, and a resubmitted link whose remedy is not Retry is
  answered `Rejected(<its error>)` without fetching.
- **Remove** (after a confirmation) deletes only a failed job and its link
  (`ImportService.dismiss`, `ImportJobDao.deleteFailed`). Import jobs are not synced.
- Screens reach imports through `ImportRepository` (submit, list, pending counts, retry,
  remove), bound to `ReceiptRepositoryImpl`. Home counts importing and waiting apart
  (`ImportCounts`, one query: `ImportJobDao.observePendingCounts`); a waiting row says when it
  tries again (feature:scan `retryTime`).

## Engine entry point

`core/engine/.../engine/Engine.kt`: `resolve(rawUrl): ResolvedLink`,
`suspend read(link): ParsedReceipt(receipt: CanonicalReceipt, issues)`.

- Errors are the sealed `ReceiptException` (`ReceiptException.kt`): `code` (`ErrorCode`, which
  carries the retry policy both the worker and the user's Retry read) and `publicMessage`
  (never shown; the UI maps `code` with `importErrorRes`).
- A document that records no purchase (myData `NOT_A_PURCHASE_TYPES`, a printed "Δελτίο
  Αποστολής" in `vocabulary.DOCUMENT_TYPE_LABELS`) is refused as `not_a_purchase` by
  `mydata.requirePurchase`. Each layout calls it right after its identity checks, before
  reading amounts; `parseWithLayouts` calls it again, so a layout that forgets cannot store one.

## Fetcher

`engine/fetch/SafeFetcher.kt` is the only OkHttp client in the app (one instance, shared by
the `Engine` and `update/ReleaseChecker`):

- https/443 to allowlisted hosts only; a `Dns` that rejects non-public addresses
  (`PublicAddress.kt`); no redirects, cookies, cache or proxy.
- Timeouts 5/15/30 s; 2 MiB after decompression; `text/html` unless the provider asks for
  `XML_TYPES` or `JSON_TYPES`; one request per host at least 1 s apart.
- Statuses: 404 `receipt_not_found`; 408, 429, 5xx `provider_error` (retried); 401, 403, 451
  `provider_refused` (Retry); anything else, redirects included, `provider_format_changed`,
  unless the provider accepts and reads it (`acceptStatuses`).
- GET, or `postJson` (same rules) for a source whose page a script draws from a JSON API
  (Primer). `Fetcher.postJson`'s default refuses.
