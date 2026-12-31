# Code map: read this instead of the codebase

How the app is built, so a session can find the right files without reading them. Written by
hand; `SYMBOLS.md` beside it is generated (`make codemap`) and lists every declaration with its
line. UI rules are in `docs/design/ui-redesign.md`.

**Lookup order:** this file → `rtk grep -n '<Name>' docs/codemap/SYMBOLS.md` → open only that
line range. Keep this file current when a change adds a module, a pipeline step or a pattern.

## What the app promises

Your receipts never leave the phone: no account, no analytics, no crash reporting.
The only network traffic is HTTPS GETs to the receipt providers (Impact, s1ecos, Entersoft,
AADE, Epsilon Digital, Parochos, RapidSign, iView, Pegasus, ESKAP; and Primer, asked with a JSON POST of the
receipt's UID to its API host), and, only when the user turns household sync on, encrypted sessions with
the household's phones on the local network (private addresses, never the internet).
The one other request is the update check: a GET to `api.github.com` for the latest release,
only when the user taps the version in Settings (core:engine `update/ReleaseCheck.kt` through
`SafeFetcher`; the links it offers are this repository's only; the Settings data hint says so).
Data is in a SQLCipher database; Android cloud backup is off (`allowBackup=false`,
`dataExtractionRules`); the user's own encrypted export is the only backup.

Not built yet: backup reminder, restore from onboarding, app lock, hide content
(`FLAG_SECURE`), delete all data, light theme, the app's own baseline profile and a
macrobenchmark (the release build is minified and carries the libraries' profiles). What is
left of household sync is under "Not built yet" in `docs/design/household-sync.md`.

## Modules and dependency rules

```
app                    Application, MainActivity, AppViewModel, nav graph (ui/EksodaApp.kt,
                       ui/Destinations.kt), Hilt root. Depends on the features it shows.
core:engine   (JVM)    Pure Kotlin rules: parsers, fetcher, matching, prices, analytics math.
                       NO android.*. Explicit API.
core:model    (JVM)    Domain types the UI sees (Receipt, Money, ImportJob, Period, filters…)
core:database          Room + SQLCipher: entities (entity/Entities.kt), DAOs, CategorySeed
core:data              Repositories (interface + Impl), imports/ pipeline, backup/, KeyManager,
                       WriteCoordinator, Fixed, DI modules (di/)
core:designsystem      Theme (dark scheme + EksodaColors, Inter + IBM Plex Mono, shapes),
                       components (SectionCard, ChangeBadge, HeroAmount, StatRow, OverlineText,
                       PeriodSelector, SegmentedToggle, navigation bar/rail + ScanButton,
                       CategoryTile/Icon, MerchantAvatar, groupedItem, Button), chart/
                       (MinMaxBar, RangeDotPlot, BarChart, LineChart, DonutChart, ShareBar),
                       text/monoNumbers
core:ui                Shared composables (EmptyState, MoneyText, HeroMoney) and text helpers
                       (formatMoney, formatAmount, formatPercent, formatMultiple,
                       currencySymbol, dayLabel, importErrorRes, categoryNameRes);
                       openReceiptLink and ConfirmOpenReceiptLinkDialog
                       (component/ReceiptLink.kt); chain logos
                       (component/MerchantLogos.kt, res/drawable/merchant_logo_*.xml)
core:testing           Test-only (testImplementation of app and the features, never production):
                       MainDispatcherRule, keepCollecting, a Fake<X>Repository per core:data
                       repository (Recorder: calls, failNext/failOperation/failure), staticPage,
                       test<Model> builders
feature:*              Screens. See only core:data interfaces, core:model, core:ui,
                       core:designsystem (wired by the eksoda.android.feature plugin).
                       feature:household: the Sync screen (`sync/`, opened from Settings).
build-logic            Convention plugins: eksoda.android.{application,library,compose,
                       feature,room}, eksoda.jvm.library, eksoda.hilt; Quality.kt (Spotless,
                       detekt, Kover); NoTelemetryCheck.kt
```

Package roots: `io.eksoda` (app), `io.eksoda.engine` (engine), `io.eksoda.core.<module>`,
`io.eksoda.feature.<feature>`. Sources are under `src/main/kotlin/`. Short paths here drop that
prefix: `core/data/util/Fixed.kt` is `core/data/src/main/kotlin/io/eksoda/core/data/util/Fixed.kt`.
SDK: `minSdk` 26, `targetSdk` 36, `compileSdk` 37.

Chain logos: `core:engine` `merchants/Brand.kt` (`merchantBrand`) maps a merchant's VAT number
to a chain (never the name alone: the chain names are also surnames). A VAT number two chains
share (METRO ΑΕΒΕ: My Market and Metro Cash & Carry) shows the logo until the household renames
the merchant to something that does not name the chain. core:data reads it from the merchant's
own row on every screen (`repository/Brands.kt`; the receipt queries select the merchant's
country, VAT and rename flag) into `Merchant.brand` / `MerchantSummary.brand`; `MerchantAvatar`
tints the logo with the ink color instead of the initials. Logos are alpha masks (white paths,
dim parts as `fillAlpha`, holes for cutouts) from Wikimedia Commons, My Market's redrawn from a
supplied image; source and license are in each drawable's header. A new chain: a `Brand` entry
and its VAT number (engine), the same-named `MerchantBrand` (model; a test keeps them in step),
a drawable and its arm in `core:ui` `MerchantLogos.kt` (the `when` will not compile without it).

## The import pipeline (the heart of the app)

```
Scan/paste/share/photo (feature:scan; ScanViewModel: the camera skips a link already sent this
 session, a photo or paste always sends it, a link whose submit failed unexpectedly is forgotten
 so any of the three retries it; photos are read through PhotoQrReader, zxing-cpp's QrImageDecoder.
 A share (MainActivity → SharedReceipt.fromShare → AppLaunch.Share → ShareImportDialog/
 ShareImportViewModel) is text with a link, a picture or PDF from another app's content provider
 (SharedReceipt.file: never file:// or Eksoda's own providers, even as `0@io.eksoda…`; the
 provider's type before the sender's; a link in shared text comes before a file shared beside
 it), or Unreadable (answered "no receipt link"). Files (SharedReceipt.Files, one or more) are
 read by SharedFileDecoder: pictures by QrImageDecoder, PDFs by PdfQrDecoder (PdfRenderer on
 white, one page at a time: the first two, the last, then those between, 8 at most; whether a
 descriptor can be read is the renderer's call, and a pipe it cannot seek in is never saved
 to read it), then the other reader unless the first found a link. One rule picks the
 receipt's code everywhere, among a page's codes, a PDF's pages, the two readers and the
 shared files (ReceiptLinks.receiptCode: the first https link, else the first other code).
 Bitmap sizes: QrBitmaps, a photo's side within 2048, a long picture's narrow side within 1280
 and its pixels within 8 MP.)
 → ReceiptRepository.importReceipt(url)               core:data/repository/ReceiptRepositoryImpl
 → ImportService.submit(rawUrl)                       core:data/imports/ImportService
     engine.resolve(url)  (Rejected(code) on InvalidUrl/Unsupported*: nothing stored)
     upsert import_job by (provider_code, url_identity) under WriteCoordinator
     → ImportSubmission.Queued / AlreadyImported / AlreadyPending / Rejected
     ImportScheduler.enqueue(jobId, userInitiated)  unique work "import-<id>", KEEP, network
     CONNECTED; user-started runs are expedited from Android 12 only (why: ImportScheduler)
 → ImportWorker (HiltWorker)                          core:data/imports/ImportWorker
     claim → engine.read(link) [fetch → parse → validate] → Persister.persist + complete
     (one transaction: all of it or none). A receipt deleted after the job's requested_at
     (a scan, share, paste or Retry; not the after-update retry), by any of its unique keys in
     a tombstone, local or synced, is not written: the job completes as receipt_deleted
     (Persister.deletedSince; requested_at is read again in the write transaction, so a
     "Try now" or rescan made while the attempt ran counts)
     failure → recordFailure: retry schedule [60s,5m,30m,2h,6h,24h] ±10% as NEW delayed
     work (never Result.retry() for the schedule), or fail; a run that cannot even write its
     failure returns Result.retry() (the job is still pending; the claim's attempt count ends it)
     A job waiting for its next attempt after an error (pending, with an error) tries now when
     the user asks: "Try now" on its row (ImportService.retry) or its link scanned or shared
     again (submit answers Queued, not AlreadyPending, which is left for a first attempt, and
     stores the link just scanned, ImportJobDao.relink, as a failed job's resubmission does).
     ImportJobDao.tryNow makes it due now without counting the coming attempt against the
     schedule; ImportScheduler.runNow REPLACEs its delayed run with an expedited one. One
     already due (tried now before, or its attempt running) is left as it is: its run is kept
     (enqueue, KEEP), so a second tap neither cancels it nor gives back a second attempt.
     Asking again always records the request (ImportJobDao.requestAgain sets requested_at),
     apart from the once-per-wait tryNow
 → Persister.persist (one transaction)                core:data/imports/Persister
     resolveMerchant → resolveStore → findExisting (duplicate) → receipt row →
     items (classify, match via mappings + code-reuse guard, createProductAndMapping with
     package suggestion, normalized prices)
 → ImportNotifier (opt-in, only when app not visible, never the URL)
ImportStartup (app start): after-update retry of format_changed/inconsistent/internal
failures once per versionCode; requeue pending jobs, keeping queued runs (this runs even
when the after-update retry fails). `requeueStale`, `STALE_SWEEP_DELAY_MILLIS` after the start
(the start may be WorkManager waking the app for a run, which claims its job meanwhile),
replaces the queued run of a job on its first attempt untouched for `STALE_MILLIS`, unless its
run is running (`ImportScheduler.requeue`, `isRunning`). The worker records any Throwable but cancellation as an
internal error (an Error left the job "importing" forever, issue #108); a run that cannot claim
its job returns `Result.retry()`. Scanning a link still on its first attempt (`AlreadyPending`)
enqueues it again (KEEP), so a lost run is never left stuck.
A failed job's remedy (core:model `ImportRemedy`) is one rule, the engine's `ErrorCode.remedy`
(`remedyFor(code)`, mapped by `ImportService.remedyOf`): Retry when its error's policy lets the
user (`userMayRetry`: transient, not found, internal, and the provider answers no receipt page
may change, `RetryPolicy.ON_REQUEST`: blocked destination, a refusal (`provider_refused`: HTTP
401, 403 or 451, a firewall or bot check), unexpected content type, response too large, which
the worker does not retry by itself), else the after-update retry when the
engine promises one (`ErrorCode.retriedAfterUpdate`, the list ImportStartup uses), else
scanning the right link (a document that is no purchase).
The imports list shows it (`ImportJob.remedy`: the hint, and Retry or "Scan again", which takes
the list's place), ImportService.retry enforces it, and a resubmitted link whose failed job's
remedy is not Retry is answered `Rejected(<its error>)` without fetching (scan and share show
the error). Remove (after a confirmation) deletes only a failed job and its stored link
(ImportService.dismiss, `ImportJobDao.deleteFailed`; import jobs are not synced, no tombstone);
the link can then be tried anew. Screens reach imports through `ImportRepository` (submit, list,
pending counts, retry, remove), bound to `ReceiptRepositoryImpl` like `ReceiptRepository`.
A pending job whose last attempt failed is waiting (`ImportJob.waiting`), not importing: its
row has its own icon, says when it tries again with the day when it is not today
(feature:scan `retryTime`), explains a receipt not published yet, and offers "Try now"; Home
counts importing and waiting apart (`ImportCounts`, one query: `ImportJobDao.observePendingCounts`).
```

Engine entry point: `core/engine/.../engine/Engine.kt`: `resolve(rawUrl): ResolvedLink`,
`suspend read(link): ParsedReceipt(receipt: CanonicalReceipt, issues)`. Errors are the
sealed `ReceiptException` (`ReceiptException.kt`) with `code` (`ErrorCode`, which carries the
retry policy: the worker's schedule and the user's Retry both read it) and `publicMessage`
(never shown; UI maps `code` with `importErrorRes`). A document that records no purchase
(`mydata` `NOT_A_PURCHASE_TYPES`: 9.3, a delivery note; from a printed title only the exact
"Δελτίο Αποστολής", `vocabulary` `DOCUMENT_TYPE_LABELS`: an invoice that is also the delivery
note is a sale) is refused as `not_a_purchase` (`mydata.requirePurchase`). Each layout calls it
right after its identity checks and before reading amounts, which a delivery note may not carry
(Impact, Epsilon/Parochos, Entersoft, AADE FHM); `parseWithLayouts` calls it again on the
parsed receipt, so a layout that forgets cannot store one.

Providers: `engine/providers/{impact,s1ecos,entersoft,aadefhm,epsilon,parochos,rapidsign,iview,primer,pegasus,eskap}/` each with
`Urls.kt` (recognize), `Parser.kt` (layouts → `CanonicalReceipt`), `Sanitize.kt`; Impact also
`Labels.kt`, `Views.kt`. Shared: `Base.kt` (`Provider`, `Layout`, `UrlIdentity`,
`maskUrl`), `Registry.kt` (`REGISTRY`), `Html.kt` (`textOf`, `linesOf`: text split at `<br>`,
Jsoup), `Sanitizing.kt`.
The registry finds a provider by exact host (`Provider.hosts`), then by `Provider.hostPattern`
(only Epsilon has one). One host, one provider: a listed host matching another provider's
pattern fails at startup, and a host two patterns match is refused. A provider with a pattern
must bring its own `fetchDocument` (it allows the link's own host only). A pattern host that
serves no receipts fails at the fetch like any unreadable link; one that does not resolve is
retried like any network failure (DNS cannot tell a host that does not exist from a resolver
outage, so a DNS failure never refuses a link).
Epsilon Digital (any `epsilondigital-<name>.epsilonnet.gr` or numbered
`epsilondigital<n>.epsilonnet.gr` host, `HOST_PATTERN`; the hosts known to serve receipts, one
merchant's such as `-sklavenitis`, `-abmarket`, `-marketin` or shared ones such as `-3rd`,
`-3rdpartb` and `epsilondigital30`, are `HOSTS`) is not
read from its viewer page (behind a Cloudflare Turnstile check) but from the receipt's detailed
myDATA XML (`/filedocument/GetInvoiceDocDetailed/<uuid>`, Jsoup XML parser). The XML has no
time of day (the time is the date only) and often no merchant name (merchant hosts never send
one, shared hosts usually do; Masoutis on `3rdpartb` does not). A name in the XML wins;
otherwise it comes from `ISSUER_NAMES` in `epsilon/Urls.kt`, keyed by issuer VAT and valid on
every Epsilon host. Without either the receipt is still read with an empty legal name, and the
merchant is called by its VAT number until a receipt names it (`merchants/Merchants.kt`
`defaultDisplayName`; an empty name never overwrites a known one). A new Epsilon host needs no
code to be read; add it to `HOSTS` once it is seen serving receipts (the record), and its
issuer's legal name to `ISSUER_NAMES` when the name is verified.
Parochos (`srv.parochos.gr`, `srv2`, `srv3`; pharmacies) runs Epsilon Digital's platform under
its own hosts: the same `/fd/` and `/DocViewer/` links (`epsilon/Urls.kt` `splitLink`, with the
host rule as a parameter) and the same detailed XML, read by Epsilon's layout, sanitizer and
fetch under its own provider code and parser version (`epsilon/Parser.kt` `Site`: code,
version, link rule, issuer names; `parseXmlDocument`; `epsilon/Sanitize.kt` `fetchXml`). Its
viewer is a Blazor app drawn over a websocket, so the XML is the only readable form. Its XML
never names the issuer either: `parochos/Urls.kt` `ISSUER_NAMES` (the name is in the receipt's
UBL, `/filedocument/getfile?fileType=4&documentId=<uuid>`, which is not fetched). A link on an
Epsilon host is Epsilon's and one on a Parochos host is Parochos's: each refuses an XML that
prints the other's link.
Impact: two link forms on every host of the platform (`impact/Links.kt` `splitLink`, the host
as a parameter): `/p/<prefix><VAT>/<40-hex id>/<GUID>`, printed in the page's tax view, and the
QR's `/v/<prefix><VAT>-<number>-<40-hex authentication code>-<GUID>`. The `/p/` id is usually
the myDATA UID but not always, and the `/v/` code never is; when the link's id is not the UID,
the page's tax view must print the receipt's link: the same issuer and access GUID, and the
same id when both links have the same form (`printsPlatformLink`). The tax view's VAT category
decides a line's rate; the commercial "Κατηγορία Φ.Π.Α" column, a rate ("24", or "24.0" with a
decimal point in any culture) or the category's name with its mainland and island rates
("ΦΠΑ Κανονικός (24/17)%"), must allow it (`lineRate`). When the views count different lines,
a commercial line's parts are the shortest run of consecutive tax-view lines of one coded item
(the same code, description, quantity and VAT category) whose nets add up to its net; their
amounts are added up before the views are compared, and the lines are then numbered in order
(`itemParts`; a carrier bag and its environmental fee). Unit prices
are with VAT unless more of the receipt's lines fit them before VAT (`inferPriceBasis`; e-shops).
A line without a `Total` column takes its gross from the "Τελικό" column
(`Labels.LINE_FINAL_ELISE`), only when it is the line's net plus its taxes (beside a `Total`
column it is not read and is reported as an unknown field); on a page without a discount column,
the receipt's allowances become line discounts when they are exactly the lines' shortfall from
quantity × unit price (`withAllowances`). A link of either form with the page title glued to
its GUID (`…<GUID><prefix><VAT>_<date>_…`, as some shares produce; `GLUED_TITLE`) is the same
receipt; the canonical link drops the title.
Buyer data is never read: a party table other than the issuer's, the address table nested in it,
the commercial recipient (`.Recipient`) and the delivery address (tax header
`OtherDeliveryNoteHeaderDeliveryAddress`, commercial `section-distributiondetails-destination`,
`Labels`); the sanitizer replaces the same cells, but keeps a VAT number of zeros (no buyer
VAT). A pickup at the store (`isPickup`: either view prints the place the goods left from, same
street and postal code, as where they went) tells where the buyer was: the parser does not read
the tax view's loading address then, and the sanitizer fakes both addresses in both views. A
shop value (its header, the place the goods left from) is faked where the buyer's data or a
pickup repeats it, but is not a secret looked for elsewhere.
s1ecos (`einvoice.s1ecos.gr`) serves Impact's pages under its own host: its own provider code and
parser version, read by Impact's layout (`impact/Parser.kt` `Site`: code, version, printed-link
rule; `parsePage`), links (`impact/Links.kt`) and sanitizer. Neither 40-hex id is the myDATA UID
there.
A line of myDATA type 7 ("negative sign of values", `NEGATIVE_VALUES_LINE_TYPE`: a discount
line) prints its amounts unsigned in the tax view and signed in the commercial one; the parser
negates a positive tax-view amount of such a line (`signed`; one printed with its sign is read as
printed) before the views are compared. A page that names a buyer also has the buyer's VAT number
in its `<title>` (`{issuer}_{buyer}_{date}_{series}_{number}`), which the sanitizer fakes. A
delivery note's other party ("Λοιπές συσχετιζόμενες οντοτήτες") is kept only when it is the
carrier the commercial view names (`div.Transporter`, the same VAT number), else faked like the
buyer; the order details' order number and reference code (`section-distributordetails`, never
read) are faked wherever the page repeats them, the receipt element's id included.
AADE FHM (cash-register check, `/tameiakes/myweb/q1.php?SIG=…`) is read on `www1.aade.gr` and
on its older name `www1.gsis.gr`, which some QR codes still link (`aadefhm/Urls.kt` `HOSTS`);
the check is fetched from the link's own host, and both hosts give the same `fhm:` identity. A
receipt AADE has no record of ("δεν έχει διαβιβαστεί") is `receipt_not_found`.
Entersoft (`e-invoicing.gr`) has two link forms (`entersoft/Urls.kt` `EntersoftLink`): the
current `/edocuments/ViewInvoice/<ofenm>/<uuid>_<token>` (`DocumentLink`; some receipts print a
document format after it, such as `/EN16931`, accepted once and dropped from the fetched link) and, printed until
2025, `/edocuments/ViewInvoice?ct=…&id=<40 hex>&s=…&h=<token>` (`LegacyLink`; its id is the
receipt's AuthenticationCode, not the myDATA UID). Either opens a shell page whose frame
(`/api/GetInvoice?…`) must name the same receipt (`framedBy`). The issuer VAT is the nine
digits that start the "Α.Φ.Μ" line; Sklavenitis prints its phone and ΓΕΜΗ after them.
Entersoft does not say whether its unit prices include VAT (LIDL's do, Masoutis' do not). The
parser (`entersoft/Parser.kt` `unitPriceBasis`) takes the issuer's basis when it is known
(`NET_PRICED_ISSUERS`, by VAT number); otherwise the basis more of the receipt's lines fit
(`validation/Validation.kt` `inferPriceBasis`), with VAT on a tie. R5 checks a price before VAT
with the line's VAT rate added. A merchant found printing prices before VAT is added to
`NET_PRICED_ISSUERS`.
Some merchants' documents are drawn as a report instead (`entersoft/ReportLayout.kt`
`EntersoftReportLayout`, 2026-12-30): one table of sized cells, a template per merchant (an A4
page with a lines table and the totals beside the VAT analysis; a receipt roll with "code -
description" then "qty X price = total rate %" rows). It is read as rows of non-empty cells
(`reportRows`), fields by their labels (a "label:" cell, a "label: value" cell, a two-cell row;
a date may sit on the row under its label); numbers take a decimal comma or point, both on one
page (`reportNumber`). The issue time is the printed time, else the same-day transmission time.
A "ΚΑΤΗΓΟΡΙΑ" VAT column is kept as the rate only when net × rate gives the VAT. The customer
block (its title to the lines: name, address, loyalty card and points) is never read; the
sanitizer fakes it, the signature and cashier, and the inline images (the QR).
RapidSign (`invoices.rapidsign.gr`, MAT Advanced Technology): the QR link is
`/invoices/preview/qr/<issuer VAT>/<document UUID>`, printed in capitals (`rapidsign/Urls.kt`);
the UUID is the access token, not the UID. The page shows the till's printout as text
(`div#RAWReceipt`, 32 columns, one `<br>` per line), read line by line (`linesOf`): issuer, document type (the line before the date), items with their amount and VAT
rate (a quantity other than one on a second line), total (must equal the items' amounts, else
`inconsistent_source`), payments, total quantity (must equal the items'), MARK and UID. No net, VAT amounts or VAT breakdown are printed. The page's QR script
holds its own link, which must name the same issuer and UUID; the sanitizer keeps that script
(`stripActiveContent`'s `keep`) with the UUID zeroed. A UUID RapidSign does not hold answers
"synchronization pending" (`receipt_not_found`, retried).
iView (`www.iview.gr`, Oxygen Pelatologio; the bare `iview.gr` redirects to it): the link is
`/<20-digit document code>`, the access token, not the UID (`iview/Urls.kt`). The page has a
summary card (`#company_afm`, `#uid_code`, `#mark_code`, two `p#price_value`) and the printable
document (`#printable_html_pdf`), which is read (`iview/Parser.kt`): the provider block (MARK,
UID), the header cell of labeled lines (type, series, number, date, payment method), the issuer's
cell, the lines table by its column labels (unit price and values before VAT: `PriceBasis.NET`),
the totals and the VAT breakdown. The card must agree on issuer, UID, MARK, total and amount
payable (`crossChecked`). Amounts have a decimal point; the date has no time of day
(`DATE_ONLY`). The printed link must carry the link's code. The buyer's cell, the delivery
details (`#transfer_data`), the remarks and the customer balance are never read; the sanitizer
fakes them, the code everywhere it appears, the QR image and the CSRF token. An unknown code
answers "Δεν βρέθηκε παραστατικό" (`receipt_not_found`).
Since 2026-12-29 the page is an app (`iview/AppLayout.kt` `IviewAppLayout`, `iview/2`): an empty
shell whose `script[data-page=app]` holds the receipt as JSON (Inertia.js). `props.document` is
the summary (code, issuer VAT, amount, UID, MARK), cross-checked against `props.sheet`, the
printable document (title, labeled meta, issuer, lines as columns and rows, totals, VAT
breakdown, printed link); the printed receipt's header gives the time of day (`EXACT`). An
unknown code has `document` and `sheet` null (`receipt_not_found`). The sanitizer fakes the
JSON in place (`APP_SPOTS`: codes, buyer, authentication code, terms, notes, balance, QR) and
keeps the script.
Primer (`primer.gr/mydatasearch/<40-hex>`, or the viewer `mydata.primer.gr/<40-hex>` it
redirects to): the 40-hex id is the myDATA UID and all the viewer needs, so the UID is the
credential (fixtures zero it). The viewer is a script; the receipt is read from its API instead
(`primer/Sanitize.kt` `fetchDocument`: `postJson` of `{"identifier": "<UID>"}` to
`mydata-backend.primer.gr/api/public/mydatasearch`, that host only). The answer is JSON
(`primer/Parser.kt` `parseJson`, no layouts): `data`, Primer's view in myDATA's names and codes
(issuer, header with date and time, lines with net and VAT, payments, totals; a line's total is
myDATA's gross composition, as for Epsilon), and `originalJson`, the document as submitted,
which must have the same UID, MARK, number and total (`crossChecked`; read without it when
absent). Amounts are JSON numbers read from their text. A UID Primer does not hold answers
status "400", "δεν βρέθηκε" (`receipt_not_found`; an HTTP 400 answer is read, not refused:
`postJson`'s `acceptStatuses`). The sanitizer works by JSON path
(`sanitizeJson`; a path to an object fakes every value under it): the UID and authentication
code zeroed, the buyer (`counterpart`, in the view and the submitted document), notes, device, user and
the issuer's representative and contacts faked (a sole trader's, which are the business's own
name and VAT, stay). Its fixtures are `.json` (`FixturesTest`, `DriftTest`: each value blanked
or garbled, each key and item removed; core:data `FixtureFetcher.serveJson`).
Pegasus e-invoicing (`e-invoicing.pegcloud.io`, TESAE): the link is `/d/<29 letters and
digits>`, the access token in any case (canonicalized to upper case), not the UID, and the page
never prints it, so there is no link to compare (`pegasus/Urls.kt`). The page is one Bootstrap
document (`div.invoice.search-invoice`, `pegasus/Parser.kt`): the issuer's block (name, address
with "ΤΚ.", GEMI, VAT and tax office), the header row (type label, series and number, issue date
and time: `EXACT`), the lines by their heading's labels (net, VAT rate, VAT, total; item code
under each line), the payments ("<method> <amount>"), the VAT breakdown, the totals in bold-label
rows, and the UID ("Αναγνωριστικό") and MARK. Each line is printed twice, as a desktop row and a
mobile list of labeled values, and the two must agree (`crossChecked`). Amounts have a decimal
comma. Type labels carry their abbreviation ("Απόδειξη Λιανικής Πώλησης (ΑΛΠ)"): `documentType`
looks a label up again without a trailing "(…)", so a delivery note "Δελτίο Αποστολής (ΔΑ)" is
refused as one. The cancellation note is always on the page, hidden (`d-none`) unless the
document is cancelled (any note with its wording), which is refused (`not_a_purchase`). The
loading and delivery blocks (the delivery address is the buyer's) are never read; the sanitizer
fakes every "Στοιχεία …" block but the movement details, the signature (any case or length;
also in the print button's `onclick`), the inline images (the QR image encodes the signature),
every text in the payment rows beside the method and amount (`rowsAfterTitle`, shared with the
parser), and removes HTML comments. An unknown token answers the search page, "Το Παραστατικό που επιλέξατε δεν
υπάρχει" (`receipt_not_found`).
ESKAP (`www.eskap.gr`, Kappa Development; the bare `eskap.gr` has no certificate for its name):
the link is `/invoice/<32 letters and digits>`, the access token in any case (canonicalized to
upper case), not the UID; the receipt page never prints it, so there is no link to compare
(`eskap/Urls.kt`). The page is one Bootstrap document of titled boxes (`eskap/Parser.kt`
`section`): the issuer (name; unlabeled lines: the store, told by its colon, "<name>: <address>"
read as the branch, the address, the last other line, "<street> - <town> - <postal code>" or kept
whole as the street, and the activity, a line before it; labeled VAT and tax office), the document (a list of
labels beside a list of values: type abbreviation, transmission time, issue date, series,
number), the lines (`table#materialTable`, by column labels), the totals, and "Σήμανση" (UID,
the provider's authentication code, MARK). Only the issue date is printed; the myDATA
transmission time on the same day stands in for it (`APPROXIMATE`). Amounts have a decimal comma
and a euro sign; quantities, unit prices (before VAT: `PriceBasis.NET`) and VAT rates a decimal
point, so each line column has its own culture (`LINE_COLUMNS`); the discount (only "0" seen) is
read by its separator (`discountCulture`). A blank total is absent (the payment falls back to the
gross). The one payment method ("Πληροφορίες") is paid the amount payable; with several methods
no payment is read. The buyer's box, the card transactions and every other "Πληροφορίες" row are
never read (an unknown row is named in the unknown fields without its value). The sanitizer fakes
every text of those boxes but their title, labels and known values (`Sanitizing.kt`
`fakeTexts`, so a layout not seen before is faked too; the card transaction's time, amount and
tip stay), removes HTML comments (`removeComments`, shared with Pegasus), and fakes the
authentication code (it opens the print view; also in the print handler), any `/invoice/<token>`
address (the not-found page's `og:url` echoes the token) and the QR image. An unknown token
answers "Το αρχείο δεν βρέθηκε" (HTTP 200, `receipt_not_found`).
Fixtures: `testdata/fixtures/<provider>/` (sample page + expected JSON), edited with the parser.
`EpsilonTest` compares its fixture with the golden JSON and, on a difference, writes the
actual output to `core/engine/build/golden/` for review.

Fetcher: `engine/fetch/SafeFetcher.kt`, the only OkHttp client in the app (one instance,
shared by the `Engine` and the update check's `update/ReleaseChecker`): https/443 to
allowlisted hosts, a `Dns` that rejects non-public addresses (`PublicAddress.kt`), no
redirects/cookies/cache/proxy, timeouts 5/15/30 s, 2 MiB after decompression, `text/html`
only (a provider may ask for other types: `XML_TYPES`, `JSON_TYPES`), one request per host at
least 1 s apart. Statuses: 404 is `receipt_not_found`; 408, 429 and 5xx `provider_error`
(retried); 401, 403 and 451 `provider_refused` (Retry); any other, redirects included,
`provider_format_changed`, unless the provider accepts it (`acceptStatuses`) and reads it. A GET, or `postJson` (a JSON body, same rules) for a source whose page a
script draws from a JSON API (Primer); `Fetcher.postJson`'s default refuses, so only fetchers
that serve such a source implement it.

Text helpers (stored keys depend on their exact behavior; reuse them, don't reinvent):
`text/PyStrings.kt` (`pySplit`, `pyStrip`, `pyIsDigit`, `pyRegex` = Unicode-aware regex),
`text/PyDecimal.kt` (`pyDivide` = 28 digits HALF_EVEN, `pyStr`), `text/PyTime.kt`
(`pyIsoFormat`, `pyLocalToOffset`), `text/Text.kt` (`normalizeText`, `stripDiacritics`,
`collapseWhitespace`, `fingerprint`), `text/Numbers.kt` (`parseDecimal`, `parseDate`),
`text/SequenceMatcher.kt`.

## Data layer

- **Tables** (`core/database/.../entity/Entities.kt`, `HouseholdEntity.kt`,
  `BudgetEntity.kt`, `ManualExpenseEntity.kt`): household (with `annual_income_minor`), category
  (19 system ones seeded), budget (id `total` or the category's id), merchant, store, product,
  merchant_product_mapping, receipt, receipt_item, manual_expense, import_job, tombstone. One DB file = one household (no
  `household_id`). UUID `TEXT` ids, `created_at`/`updated_at` epoch ms UTC, plus
  `issued_local_date` (`YYYY-MM-DD` in the household zone). Deletes write a `tombstone` row
  (a receipt's with its `natural_key`, `SyncSchema.naturalKey`; merged products' with
  `replaced_by`, the product kept). `receipt.source_url` is null on a receipt that came from
  another phone by sync.
  Local to the phone (`SyncEntities.kt`): sync_peer (paired phones) and sync_event (the sync
  history); never backed up and never synced.
- `EksodaDatabase` version **10**, `exportSchema = true`; schema JSON in
  `core/database/schemas/`. Version 4 shipped in 0.1.1, so **every schema change needs a
  migration** that keeps the data: an `AutoMigration` when Room can derive it (4 → 5,
  5 → 6, 6 → 7 and 9 → 10 are), else a manual `Migration` in `core/database/Migrations.kt`, added in
  `DatabaseModule.addMigrations` (`MIGRATION_7_8` adds `receipt.has_warnings`, seeded in SQL;
  a migration never reads receipt JSON, so one damaged row cannot stop the database opening;
  `MIGRATION_8_9` adds `import_job.requested_at`, seeded from `updated_at`, null only in a job
  restored from an older backup, where `updated_at` stands in),
  plus a case in `core/database` `MigrationTest`
  (`MigrationTestHelper` on Robolectric, schemas as test assets). There is no destructive
  fallback: a missing migration fails to open. A new table also goes in `BackupArchive.TABLES`
  (household data) or `BackupArchive.LOCAL_TABLES` (about this phone: not exported, left as it
  is by a restore).
- **Decimals:** columns are fixed-point `Long` with a suffix: `_minor` (2), `_e2` (2),
  `_e4` (4), `_e6` (6). Convert only with `core/data/util/Fixed.kt`
  (`Fixed.toLong(v, Fixed.E4)`, `Fixed.toDecimal(l, Fixed.MINOR)`).
- **Long lists** (receipts, products, review, imports) page with `listPagingConfig`
  (`repository/ListPaging.kt`): no placeholders, pages loaded one page ahead. Filters go in
  the query, not in Kotlin over a loaded list. The product list has one query per ordering
  (`ProductDao.pagingByName` walks the `normalized_name` index; never a `CASE` in ORDER BY).
- **Counts and pickers** get their own light query (`ImportJobDao.observePendingCounts`,
  `CatalogRepository.getCategoryList`, `ReceiptOptionsRepository`), never a full row list
  mapped and thrown away. One-shot reads are `suspend` queries (`HouseholdDao.get`), never
  `observe().first()`. A ViewModel that derives two flows from one cold repository flow
  shares it (`shareIn`) instead of collecting it twice.
- **Writes** touching receipts/products/mappings: `WriteCoordinator.write { }` (Mutex +
  transaction). Reads: `Flow` from Room; lists use Paging (`PagingSource` in the DAO,
  `Pager` in the repository).
- Dynamic list SQL: `repository/ReceiptQuery.kt` builds `SimpleSQLiteQuery` with bound
  args on top of `ReceiptDao.LIST_SELECT` (the `ReceiptListRow` projection: never
  `source_data` or the URL, only `from_other_phone`, whether it is null: synced receipts carry
  `core:ui` `FromOtherPhoneMark` in the list and on Home); `ROW_SELECT` (`receipt.*`) is for one receipt (detail). Search
  is `instr(normalized_col, :key) > 0` on `normalizeText(query)`. Orderings end with the id in
  the same direction, matching the `(issued_at, id)` and `(gross_total_minor, id)` indexes.
- The detail's payments, VAT analysis, time precision and warnings come from the row's JSON
  (`source_data`, `validation_warnings`) through core:engine `persist/StoredReceipt.kt` (next to
  the writer, `sourceData`), mapped to core:model in `ReceiptRepositoryImpl`: the receipt
  always opens (its total and lines are columns); a part that cannot be read (invalid JSON, wrong
  shape or type, a malformed or missing required amount) is left out, `StoredReceipt.damaged`
  is set and the detail gets one `ReceiptWarning.STORED_DATA_UNREADABLE` warning (core:model),
  shown with the others. Absent optional fields keep defaults; unreadable ones keep them too
  (a payment's method, a VAT rate, a warning's line number), and are reported. Texts and
  amounts must be JSON strings, flags JSON booleans and line numbers JSON numbers, as the writer
  stores them; another type is damage. The e-payment total reads payments the same way
  (`electronicPartOf` on `StoredReceipt.payments`), so it counts what the screen shows. An
  `issued_local_date` that is not exactly a `YYYY-MM-DD` date (`storedLocalDate`) is derived
  again from `issued_at` in the household zone whenever the row is written
  (`ReceiptWarningFlags.repairedDay`: the importer's own rule, in `HouseholdZone.of`, the one
  reader of the household's zone, Athens for an unknown one), as a version just newer than the
  stored one (`REPAIRED_VERSION`, like VatRepair): every phone derives the same day and version,
  and the repair wins over a damaged copy on a phone that has not updated yet. Until then it is damage and shows as the day of `issued_at`
  (`issuedDateOf`), and SQL that ranges over days (list date filters, `AnalyticsDao`, the backup
  manifest's dates) keeps `ReceiptDao.READABLE_DAY`, the same rule, so it is counted on no day
  rather than a wrong one. Every other strictly read column has a stated fallback (the comment
  above the mapping in `ReceiptRepositoryImpl`): unknown codes read as unknown, an import job
  with an unknown status is left out by the query (`ImportJobDao.pagingRows`' known statuses,
  before paging); one row never breaks the list or the detail.
- **Manual expenses** (schema 10, issue #50): a purchase without a receipt to scan (or a paper
  receipt without a QR code), entered by hand. Its own tables, never a fake receipt (no
  provider, document or receipt identity, so duplicates never see it): `manual_expense` (amount,
  day `spent_local_date` and `spent_at`, payment method cash/card/bank/other, optional
  category, optional shop `merchant_id` (one of the household's merchants, `SET NULL`),
  description, note, "not in stats") and `manual_expense_item` (its lines: a product, quantity
  in piece/kg/l, amount, and the normalized price columns a receipt line has, worked out by
  core:data `products/ManualLinePrices` `withPrices` with the engine's `normalize`). With lines,
  the amount is their sum. The rules are core:engine `expenses/ManualExpenses` (amount above 0,
  in cents, at most 1 000 000; lines: at most 100, quantity, unit, amount; the offered payment
  methods; no day after today; text cleaning; `spentAt`: the day chosen at the time of day it
  was entered, so it sorts among the day's receipts). `ManualExpenseRepository` saves (refusals
  are `ManualExpenseException(ManualExpenseError)`, core:model): a line names a product, or a new
  name becomes a product in the expense's category (an existing product of that normalized name
  is reused); lines keep their ids by position and lines removed get a tombstone, so household
  sync sees edits. It deletes with a tombstone (lines cascade) and includes or excludes. The
  receipt list and Home's latest show them among the receipts: `ReceiptQuery` adds
  `ReceiptDao.MANUAL_LIST_SELECT` (the same columns as `LIST_SELECT`, in its order,
  `manual = 1`, the shop joined as `merchant`) with `UNION ALL` unless a filter only receipts
  can match is set (store, review, warnings, a kind other than purchases; an allow-list), and
  then the query is the receipts' alone, unchanged. A shop, product, category (the expense's, a
  line product's, the shop's default) and text (description, shop, line product names) filter
  them too. Rows are `HistoryEntry` (core:model: `Receipt` or `ManualExpense`). Analytics count
  them next to the receipts, in separate `AnalyticsDao` queries (`manual*`, `MANUAL_PARTS`)
  that core:data adds: spending, purchases and the average (not `receiptCount`;
  `PeriodTotals.manualCount`), the trend and Home pace, categories by part (each line in its
  product's category, else the expense's, else the shop's default; what the lines do not cover
  in the expense's, else the shop's default; else uncategorized:
  `combineCategoryBuckets(manual = …)`) and the category detail (`CategoryDetail.manual`), the
  shop's spending (`manualMerchantTotals`), Top products (one union with the receipt lines), and
  the e-payment goal when paid by card or bank. Their lines are in the product's price history
  (`ProductDao.observePrices`, `PriceEntry.manual`; only those at a shop are compared across
  shops), its line count, merges and package changes (`ReviewService`), and keep it from being
  an orphan. Synced (`SyncSchema` `manual_expense`, no unique key; `manual_expense_item`, keyed
  by expense and line number) and backed up like the receipts; an older backup has none. The
  form is feature:receipts `manual/` (`ManualExpenseDestination(expenseId?)`; the shop, the
  lines and their add dialog in `ManualExpenseLines.kt`; the choices kept across a recreated
  process in `KeptChoices.kt`), opened from the Scan screen's bottom bar (it takes the scanner's
  place), the receipt list's top bar, a manual row, and a manual line in a product's history.
- **Has warnings** is one answer everywhere: `receipt.has_warnings` (schema 8, a local column)
  is `StoredReceipt(...).hasWarnings`, kept by `repository/ReceiptWarningFlags` (always through
  `ReceiptWarningFlags.of`, never a copy of the rule): Persister on import, `SnapshotStore.apply`
  for a receipt new to the phone or whose data changed (VatRepair included; the others keep
  theirs), `BackupArchive.restore` (the file's value is not trusted), and
  `ReceiptWarningRefresh` at the first start under each `StoredReceipt.RULES` (after the 7 → 8
  migration's seed, and whenever what counts as damage changes: raise RULES with the rule).
  `refreshBatch` reads its batch in one pass and, if a row cannot be read at all, the rest one
  at a time, marking each row whose values cannot be read (however many): never fatal to a start
  or a restore. When a row's values fail, its id alone is read again; if even that fails, the
  database itself is at fault and the error is thrown, so nothing is marked and the start tries
  again.
  The start runs `BATCH` receipts per transaction, so imports, sync and edits wait at most one
  batch; a restore runs `refreshAll` inside its own transaction. The list's mark and the "has warnings" filter read the column; the detail sets its
  mark from its own warnings. A new receipt writer must set it (no Kotlin default on
  `ReceiptEntity.hasWarnings`).
- Database key (`db/KeyManager.kt`, the only code touching keys): 32 random bytes, wrapped by an
  AES-GCM Android Keystore key in `noBackupFilesDir`, passed in raw-key form
  (`sqlCipherRawKey`, no PBKDF2 per connection). If unwrapping fails, never create a new empty
  database over the old file.
- Repositories return `core:model` types, `Result<T>` for suspend calls, `Flow` for reads.
  Mapping entity/row → model is private in the `*Impl` (`toModel()`), using
  `HouseholdZone.current()` for dates.
- DI: `di/AppModule.kt` (Engine, WorkManager, DataStore, `@ApplicationScope`,
  `RepositoryModule` @Binds; `di/SyncModule.kt` for sync), `di/DatabaseModule.kt` (DB + one
  `@Provides` per DAO),
  `di/CoreModule.kt` (`Clock`, `@IoDispatcher`, `@DefaultDispatcher`). Parsing and analytics
  on Default, database and network on IO.
- Repositories: Receipt, Import (receipt links and their jobs, the same `ReceiptRepositoryImpl`),
  ReceiptOptions, ReceiptFilterStore (the receipt list's last filters
  in DataStore, ids only, names re-read from the database), Household, Product, Review (queue,
  link, create, reclassify), Catalog (categories, merchant rename and default category;
  refusals are `CatalogException`), Analytics (summary, by category with buckets, by merchant,
  top products, monthly trend, Home pace, over `AnalyticsDao`; `changes()` re-emits on table
  changes), Settings (preferences shown in Settings), Backup (export, open, restore; errors are
  `BackupException(BackupError)`), Update (the update check in Settings: core:engine
  `ReleaseChecker` with the installed version, the release APK offered only to a
  non-debuggable build; errors are `UpdateCheckException(UpdateCheckError)`). Each has an
  `*Impl`. `sync/MerchantVatRepair` (every
  start, and after every sync merge in `SyncMerger` and every backup restore, in a transaction
  of its own so a failed repair never undoes them; one query when there is nothing to do)
  moves receipts the first Entersoft parser (`entersoft/1`, before 0.3.10) saved under a Greek
  VAT followed by more digits to the right merchant. Only with that parser's receipts as
  evidence, never from a VAT's shape alone, and never for a merchant with another provider's
  receipts. The rule and its query (`NEEDS_REPAIR_SQL`) are core:engine `sync/VatRepair`; a
  core:data test checks they agree. `VatRepair.patch` gives the corrected rows, each just newer
  than its stored copy, merged in with `SyncMerge` like another phone's copy, so merchants,
  stores, mappings and products join and the household converges; the merchant whose details
  are kept is the one the user renamed, else the one already under the right VAT.
  `products/AutoCategoryBackfill`
  categorizes old products and merchants once (versioned in preferences). Goals (budgets and
  the e-payment target: `GoalsRepository`; the rules are core:engine `analytics/Budgets.kt`
  and `analytics/EPayments.kt`; the annual income is set through `HouseholdRepository`). The
  e-payment total counts `payment_method` card/bank receipts whole and `mixed` ones by their
  card and bank payments, read from `source_data` by core:engine `electronicPartOf` (credit
  notes subtract; unreadable data counts 0). Home and Insights pass the month's category
  spending they already loaded to `getMonthBudgets` instead of querying it twice.
  Sync (`SyncRepository`: the on/off flag in DataStore, off by default, turning it on makes
  the household key; paired phones; the paged history; the last successful sync for the
  Settings row; `pairingCode`, `join`, `leave`).
- **Household sync merge** (docs/design/household-sync.md): core:engine `sync/` is pure:
  `SyncSchema.TABLES` (per synced table: unique keys, foreign keys with their `ON DELETE`,
  local columns such as `receipt.source_url`; parents first, the same order as
  `BackupArchive.TABLES`, a test checks), `Snapshot` / `SnapshotCodec` (gzip JSON lines,
  values as stored), `SyncMerge.merge(local, remote)` (same result whichever phone merges;
  copies of one thing under two ids become the smaller id; later `updated_at` wins;
  tombstones by id or natural key). core:data `sync/SnapshotStore` reads the snapshot and
  applies a `MergeResult` (removals children first, then only changed rows parents first,
  then import jobs repointed); `SyncMerger` runs both under `WriteCoordinator`. A schema
  change to a synced table may need its `TableSpec` updated. Phones sync when their
  `SyncSchema.SHAPE` (the database version in which a synced column last changed, 10: the
  manual_expense table) is
  equal, not their database version, so local columns can be added without splitting a
  household between versions; core:data `SyncShapeTest` compares each synced table (columns
  with type, NOT NULL and default, primary key, unique indices, foreign keys; local columns left
  out) with the exported schema of SHAPE and fails until SHAPE is raised. A `TableSpec` change
  also raises SHAPE.
- **Household sync pairing:** the household key (`HouseholdKey`, 32 bytes) is held by
  core:data `sync/SyncDevice` (`KeystoreSyncDevice`: wrapped by its own Keystore alias in
  `noBackupFilesDir`, next to the device id; tests use a fake). The QR text is core:engine
  `PairingCode`. feature:household draws it with zxing core (`HouseholdCodeDialog`, a
  secure window) and reads it with its own zxing-cpp scanner (`JoinScanner`). The code holds
  the key: never in saved state, a destination, a log or `toString()`.
- **Household sync connection:** core:engine `SyncSession` is the protocol (hellos sealed
  with the household key, then a per-session key; the client sends its snapshot, the server
  merges and answers with its own) over `Frames`; `LocalNetwork.isLocal` is the address rule.
  core:data `sync/SyncRunner` runs one session at a time over a TCP socket and writes the
  history and paired phones; `SyncDiscovery` (behind `PeerDiscovery`) is NSD
  (`_eksoda._tcp`, device id and household tag) and the Wi-Fi address (`localAddress`);
  `SyncRuntime` (started by
  `EksodaApplication`) listens on the Wi-Fi address and discovers only while the app is in
  the foreground, sync is on and a key is held (`SyncDevice.keyVersion`: a new key restarts
  it), and syncs automatically or on "Sync now". A sync already running answers `busy`;
  nothing a session throws escapes (`internal`); history entries are always finished. The
  repository reaches it through `SyncControl`.
- **Backup** (`core:data/backup/`): `BackupFile.kt` writes `EKSODABK` | header length (uint32
  BE) | header JSON (format, app version, created at, PBKDF2-HMAC-SHA256 600k iterations +
  16-byte salt, 12-byte nonce) | AES-256-GCM ciphertext; the header is the GCM additional data
  and the passphrase is NFC-normalized, never stored. `BackupArchive.kt`: a ZIP of
  `manifest.json` (schema, counts, household, receipt date range) + `<table>.ndjson`, rows by
  column name (older files restore), decimals as strings without the scale suffix
  (`"gross_total": "32.10"`). `TABLES` is parents first and a test checks it lists every table.
  Restore replaces everything in one `WriteCoordinator` transaction (deferred foreign keys,
  then `foreign_key_check`), then requeues pending import jobs. Export and restore run in
  `@ApplicationScope`, not WorkManager: worker input is stored unencrypted, and the passphrase
  must never reach disk. Passphrase fields use `remember`, not `rememberSaveable`. Files go
  through the Storage Access Framework (`CreateDocument` / `OpenDocument`).

## UI pattern (follow `feature/receipts`, `feature/scan`, `feature/products`, `feature/home`)

- ViewModel: `@HiltViewModel class XViewModel @Inject constructor(repo…)`,
  `val state: StateFlow<XUiState>` (immutable data class or sealed Loading/Loaded/Missing),
  `fun onEvent(event: XEvent)` with a `sealed interface XEvent`, one-shot effects through
  `Channel<XEffect>(BUFFERED)` exposed as `val effects = _effects.receiveAsFlow()`.
  `stateIn(viewModelScope, WhileSubscribed(5_000), initial)`.
- Screen file: `fun XRoute(onBack…, viewModel: XViewModel = hiltViewModel())` collects
  with `collectAsStateWithLifecycle()` and effects in a `LaunchedEffect`; it calls a
  stateless `fun XScreen(state, onEvent, …)`; sub-parts are `private`/`internal`
  composables (big screens split into `XSections.kt`). Components have a `@Preview`.
- Navigation: `@Serializable` destinations in `app/ui/Destinations.kt` (ids only, **never a
  receipt URL**), wired in `MainNavHost` in `app/ui/EksodaApp.kt`; top-level sections are tabs
  in `app/ui/MainTabs.kt` (`EksodaNavigationBar` under 600 dp, `EksodaNavigationRail` wider,
  Scan as the raised button); add the feature to `app/build.gradle.kts` dependencies. Elements
  that travel between screens use `Modifier.sharedBoundsIfAvailable(SharedKeys…)` (`core:ui`
  `motion/`). Back on a tab other than Home returns to the previous tab; only Back on Home
  leaves the app.
- Insights cards fold to their title (`FoldableCard` in feature:insights, `SectionCard`'s
  `expanded`/`onToggleExpanded`): a chevron, and a tap on the title; the folded set is kept in
  `SettingsRepository.foldedInsightsCards`. The summary card at the top does not fold.
- Home opens Insights on "This month" from its budget alert (`showThisMonth`) and from "Where
  it went", which also scrolls to the categories card once that period has loaded
  (`showCategories`; `MainTabs` keeps both flags, Insights clears them).
- Changes in words: below double, a percentage (`formatPercent`); from double up, a multiple
  (`formatMultiple`, "27 times as much"), since thousands of percent read as a decimal in
  Greek. `formatPercent` never groups thousands either ("2632%", not "2.632%").
- A category row in Insights opens `CategoryDetailDestination(categoryId, from, to, step)`
  (feature:insights `category/`): the category over that period by product and by shop, from
  `AnalyticsRepository.getCategoryDetail`. Its total equals the row's: product lines plus what
  the receipts of merchants whose default it is hold beyond their lines (`AnalyticsDao`
  `categoryProducts`, `categoryLinesByMerchant`, `categoryRemaindersByMerchant`; core:engine
  `categoryShopTotals`). The "Uncategorized" row opens it with a null `categoryId`: product
  lines with no product category at shops with no default (SQL `IS :categoryId`), to sort.
- **Look: `docs/design/ui-redesign.md`** (color meanings, type, charts). Colors from
  `MaterialTheme.colorScheme` or `EksodaTheme.colors`, never a hex in a screen. Cards are
  `SectionCard`, small labels `OverlineText`, figures `StatRow`.
- **Compose stability:** `config/compose/stability.conf` (applied by `eksoda.android.compose`)
  marks every `core:model` type stable, so list rows skip redrawing when their data is equal.
  Keep `core:model` immutable (no `var`, no mutable collections). List rows are plain
  `Row`s, not `ListItem` (see `ReceiptRow`).
- **Periods:** `core:model` `PeriodPreset` (Today, This week from Monday, This month, Last month,
  3 months, This year) serves Insights (`soFar(today)`) and the receipt filter (`range(today)`,
  the whole calendar period). Custom ranges use `core:ui` `DateRangeDialog`.
- **Comparisons:** a `Period` carries a `PeriodStep` (a preset's `step`; `Period.Month` is
  `MONTH`, a custom `Period.Range` `SAME_LENGTH`). The summary and the category detail compare
  with core:engine `Period.comparison(step)`: the same days one week, month, 3 months or year
  back (days a shorter month lacks become its last day; a period ending on its month's last day
  compares with a whole month), or the days of equal length just before. The engine's
  `PeriodStep` mirrors the model's (core:data `PeriodStepTest`). Home's pace line compares the
  same day of last month (`totalBySameDay`).
- Screens without a `Scaffold` (Home, Insights) set `LocalContentColor` to `colors.ink`
  themselves, or plain `Text` draws black.
- **Scrolling content in a `ModalBottomSheet`** (a `LazyColumn` or a `verticalScroll` column)
  takes `Modifier.nestedScroll(rememberSheetScrollFling(state))` before its scroll modifier
  (core:designsystem). Without it, a fast fling into an end of the content springs the sheet
  and taps are lost while it moves.
- **Top-level tabs share one header:** core:designsystem `TabHeader` (optional overline, the
  title as a heading, actions on the same line; they move above the title when both do not
  fit). Home and Insights put it at the top of their scroll, Receipts and Products in the
  `Scaffold`'s `topBar` with `windowInsetsPadding(TopAppBarDefaults.windowInsets)`. A single
  action is a `HeaderTileButton`, several are `TooltipIconButton`s. Every icon-only header
  action has a tooltip with its label (`TooltipIconButton`, or `LabelTooltip` around another
  anchor); new icon-only actions elsewhere should use them too. Scan, the raised bottom-bar
  button, is the only primary action: no FAB on a tab (Products' "New product" is a header
  action). Empty states: a title without a final period, and the action that fills the screen
  (Scan, New product) wherever the user can act.
- Strings: per module, every string in `values/`, `values-el/` and `values-en/` (lint fails
  otherwise). Plurals for counts. The app's language is chosen in Settings
  (`core:ui` `AppLanguage`: `LocaleManager` on 13+, `wrap()` in `attachBaseContext` before).
  Error codes → `importErrorRes(code)`; money → `MoneyText` / `formatMoney(money, appLocale())`;
  category names → `categoryNameRes(slug)`.
- Receipt text (descriptions, merchant names) is shown as printed, never translated.
- Helpers in `core:ui`: `dateFormatter(pattern, locale)` (cached; never
  `DateTimeFormatter.ofPattern` in a composable), `dayTimeLabel(instant)` ("Today, 14:20"),
  `searchKey(text)` for accent-free matching
  of in-memory lists, `DelayedProgressIndicator` (no spinner flash on fast loads), and
  `EmptyState` with a one-line description, and `AmountDialog` for typing money
  (`parseMoneyInput` reads "18.000" as 18000 in either convention); `IncomeDialog` (on top of
  it) is the one annual-income dialog, shared by Insights and Settings. Text fields keep their text
  in the screen
  (`rememberSaveable`) and send changes to the ViewModel; never feed a `TextField` from a
  Flow. Lazy rows use `Modifier.animateItem()`.
- The splash screen stays up while `AppState` is `LOADING` (`MainActivity`).

## Hard rules that are easy to break (beyond the ground rules)

- `BigDecimal` from `String`/`Long` only (detekt enforces; only `core:designsystem/chart`
  converts to Float, for drawing). Compare with `compareTo`.
- No `android.util.Log`, `println`, `GlobalScope`, `java.util.Date`/`Calendar` (detekt).
  Inject `Clock` and dispatchers.
- Receipt URLs are stored only in `receipt.source_url` and `import_job.submitted_url`; never
  in nav args or the clipboard. Log host + `fingerprint(url).take(12)` only. They leave the app
  only through core:ui `openReceiptLink` (a Custom Tab, sharing off) after the user confirms
  in core:ui `ConfirmOpenReceiptLinkDialog` (one wording for every screen):
  a receipt's "Open original" (`ReceiptRepository.originalLink`) and the "Receipt page" of
  an import not done yet (`ImportRepository.pendingImportLink`); never printed on screen.
- OkHttp only in `core:engine` (configuration fails elsewhere). No Firebase/ML Kit/GMS
  (`:app:checkNoTelemetry`).
- The release build is optimized by R8 (`optimization { enable = true }` in
  `app/build.gradle.kts`: code and resource shrinking, obfuscation) and ships arm ABIs only;
  debug builds and all tests are not minified. In release, class names read at runtime
  (`::class.simpleName`, `javaClass.name`, reflection) are obfuscated: a class looked up or
  stored by name needs a keep rule in `app/src/main/keepRules/*.keep` (none are needed today;
  the libraries' consumer rules keep `ImportWorker`, whose name WorkManager stores, and the
  SQLCipher and zxing-cpp JNI classes). Try a release-only change on a device with
  `make install_rc`. Stack traces from a release are retraced with the `mapping.txt` of the
  same tag built again (R8 output is deterministic).
- Tests: JUnit 5 + AssertK in `core:engine` (fixtures in `testdata/fixtures/`); JUnit 4 +
  Robolectric in Android modules (in-memory Room). Every change ships with tests for its new
  paths, warning and error paths included. Coverage (Kover, in `make check`): `core:engine`
  ≥ 97% lines and ≥ 87% branches, `core:data` ≥ 95% lines and ≥ 79% branches, each feature's
  ViewModel classes ≥ 94% lines and ≥ 80% branches (`AndroidFeatureConventionPlugin`; composables
  and Hilt code are not counted, so a new ViewModel needs its test). The floors sit just under
  the measured coverage: raise them as tests are added, never lower them to let a change
  through. On pull requests Codecov (`codecov.yml`)
  requires 90% of the changed lines covered and lets each module (flag) drop at most 0.5%
  (status checks need the Codecov GitHub App). Check a file
  with `./gradlew :core:engine:koverXmlReport` (`core/engine/build/reports/kover/report.xml`)
  or `:core:data:koverXmlReportDebug` (`core/data/build/reports/kover/reportDebug.xml`).
  Every ViewModel has a `<Name>ViewModelTest` on `core:testing`: declare `MainDispatcherRule`
  first (it sets Main before the ViewModel properties are built), `keepCollecting(state)` for a
  `WhileSubscribed` state, Turbine for effects, `asSnapshot()` for paged lists. A fake's reads
  fail (`NotFaked`) until the test sets them, and its paged lists are `staticPage` (a bare
  `PagingData.from` never finishes loading, and `asSnapshot` hangs). A fake's writes fail with
  `failNext("op")` (the next call only: fail, then succeed on retry), `failOperation("op", e)`
  or `failure` (all); every write, `importReceipt` too, is in `calls`. To see intermediate
  states, pass `MainDispatcherRule(StandardTestDispatcher())` and step with `runCurrent` /
  `advanceUntilIdle` (`ScanPhotoTest`).
  `core:data` `CriticalJourneysTest` is what the app is for, end to end: every fixture with an
  expected output is imported through the real pipeline and stored as its parser reads it (a
  new provider's sample is checked there by itself), and a receipt shows in the list, Home and
  Insights and leaves them all when deleted.
  `core:data` tests run the real import pipeline on the fixtures with `ImportHarness`
  (in-memory Room seeded like the app, WorkManager test driver, a fetcher serving
  `testdata/fixtures/`); paged lists are read with `asSnapshot()` (paging-testing).
  `ImportConsistencyTest` is the import's all-or-nothing contract: a write refused by an SQL
  trigger (`RAISE(ABORT)`), a run cut short in the fetch (`FixtureFetcher.hold`), runs and
  links racing for one receipt, and deletions racing an import.
  `MadeReceipts` (core:data tests, `repository/`) stores receipts made for a test through the
  real Persister: copies of a parsed fixture at a chosen instant, total, kind, merchant, branch
  and lines; `ReceiptListBoundariesTest` and `AnalyticsBoundariesTest` use it for days around
  midnight and the DST changes, month and year edges, refunds, ties in paging and search.
  `ManualExpenseHarness` adds the manual expense, statistics and goals repositories over
  `ImportHarness`.
  `FakeAndroidKeyStore` stands in for the Android Keystore (KeyManager, KeystoreSyncDevice);
  `SyncDiscovery` runs on Robolectric's NSD and connectivity shadows; `SyncRuntimeTest`
  syncs two phones over loopback through a fake `PeerDiscovery` (`SyncTestPhone` is the
  shared test phone; its sockets time out, so a regression fails instead of hanging). In `core:engine`,
  `DriftTest` parses every fixture again with each text blanked or garbled and each element
  removed, one at a time: a parser reads the page or throws a `ReceiptException`, never
  anything else.
  The receipt scanner's settings (feature:scan `QrReading`: frame size and zxing-cpp options,
  shared by the camera and photos; `FrameQrReader` gives every third frame the thorough reading)
  are measured by `QrSampleSetTest`, an instrumented test (zxing-cpp is native) on drawn hard
  codes with made-up links: `make qr_samples` on a running emulator or device, not part of
  `make check`. Change the scanner's settings against its report.
