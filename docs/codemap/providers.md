# Receipt providers

How each receipt source is read. Index: `OVERVIEW.md`. To add a source or a layout, follow the
`add-provider` skill (`.claude/skills/add-provider/SKILL.md`). The fetcher's rules are in
`import-pipeline.md`.

## Layout of the code

`engine/providers/{impact,s1ecos,entersoft,aadefhm,epsilon,parochos,rapidsign,iview,primer,pegasus}/`,
each with `Urls.kt` (recognize a link), `Parser.kt` (layouts → `CanonicalReceipt`) and
`Sanitize.kt`; Impact also has `Labels.kt` and `Views.kt`. Shared: `Base.kt` (`Provider`,
`Layout`, `UrlIdentity`, `maskUrl`), `Registry.kt` (`REGISTRY`), `Html.kt` (`textOf`; `linesOf`:
text split at `<br>`), `Sanitizing.kt`.

- The registry finds a provider by exact host (`Provider.hosts`), then by
  `Provider.hostPattern` (only Epsilon has one). One host, one provider: a listed host that
  matches another provider's pattern fails at startup; a host two patterns match is refused.
- A provider with a pattern brings its own `fetchDocument`, which allows the link's own host
  only. A DNS failure is retried like any network failure, never a refusal.
- Every parser refuses a page that names another receipt than its link (`InconsistentSource`):
  where the page prints its link, the link must match.
- Buyer data, loyalty codes, card and terminal ids and signatures are never read; the sanitizer
  fakes them in the fixture.

## Per provider

- **Impact** (`impact/`): the link's 40-hex id is usually the myDATA UID, not always; when it
  differs the tax view must print the link. The tax view's VAT category decides a line's rate;
  the commercial "Κατηγορία Φ.Π.Α" column must allow it (`lineRate`). Unit prices are with VAT
  unless more lines fit before VAT (`inferPriceBasis`). A line without `Total` takes its gross
  from "Τελικό" (`Labels.LINE_FINAL_ELISE`); allowances become line discounts when they are
  exactly the lines' shortfall (`withAllowances`). A myDATA type 7 line (discount) is unsigned
  in the tax view and is negated before the views are compared (`signed`). A `/p/` link with
  the title glued to its GUID is the same receipt (`gluedTitle`, s1ecos too).
- **s1ecos** (`einvoice.s1ecos.gr`): Impact's pages under its own host, code and parser
  version, read by Impact's layout and sanitizer (`impact/Parser.kt` `Site`, `parsePage`). QR
  link `/v/<prefix><VAT>-<number>-<40-hex auth code>-<GUID>`; the page prints the `/p/` form,
  which must carry the same issuer and GUID (`printsLink`). Neither 40-hex id is the UID.
- **Entersoft** (`e-invoicing.gr`): two link forms (`entersoft/Urls.kt` `EntersoftLink`):
  `DocumentLink` (`/edocuments/ViewInvoice/<ofenm>/<uuid>_<token>`) and the pre-2025
  `LegacyLink` (`?ct=…&id=<40 hex>&s=…&h=<token>`; the id is the AuthenticationCode). A shell
  page whose frame (`/api/GetInvoice?…`) must name the same receipt (`framedBy`). The issuer VAT
  is the nine digits that start the "Α.Φ.Μ" line. Price basis: `NET_PRICED_ISSUERS` by VAT
  when known, else `inferPriceBasis` (VAT on a tie); add a merchant found printing net prices.
- **Epsilon Digital** (`HOST_PATTERN`: `epsilondigital-<name>.epsilonnet.gr` or
  `epsilondigital<n>.epsilonnet.gr`; known receipt hosts in `HOSTS`): read from the myDATA XML
  (`/filedocument/GetInvoiceDocDetailed/<uuid>`), not the viewer (Cloudflare Turnstile). The
  XML has the date only, no time of day. The merchant name comes from the XML, else
  `ISSUER_NAMES` in `epsilon/Urls.kt` (by issuer VAT), else the merchant is shown by its VAT
  (`merchants/Merchants.kt` `defaultDisplayName`; an empty name never overwrites a known one).
  A new host needs no code; add it to `HOSTS` once seen serving receipts.
- **Parochos** (`srv.parochos.gr`, `srv2`, `srv3`; pharmacies): Epsilon's platform under its
  own hosts, code and parser version (`epsilon/Parser.kt` `Site`, `parseXmlDocument`;
  `epsilon/Sanitize.kt` `fetchXml`). Its XML never names the issuer: `parochos/Urls.kt`
  `ISSUER_NAMES`. Each of Epsilon and Parochos refuses an XML that prints the other's link.
- **RapidSign** (`invoices.rapidsign.gr`): `/invoices/preview/qr/<issuer VAT>/<UUID>`, printed
  in capitals; the UUID is the access token. The till's 32-column printout
  (`div#RAWReceipt`) is read line by line (`linesOf`); total and total quantity must equal the
  items', else `inconsistent_source`. No net or VAT amounts are printed. The page's QR script
  must name the same issuer and UUID (the sanitizer keeps it with the UUID zeroed). An unknown
  UUID ("synchronization pending") is `receipt_not_found`, retried.
- **iView** (`www.iview.gr`; `iview.gr` redirects): `/<20-digit document code>`, the access
  token. The printable document (`#printable_html_pdf`) is read (`iview/Parser.kt`; prices
  `PriceBasis.NET`; date only, `DATE_ONLY`) and the summary card must agree on issuer, UID,
  MARK, total and payable (`crossChecked`). The printed link must carry the link's code.
- **Primer** (`primer.gr/mydatasearch/<40-hex>` or `mydata.primer.gr/<40-hex>`): the id is
  the UID and the credential. Read from the API (`primer/Sanitize.kt` `fetchDocument`: `postJson`
  of `{"identifier": "<UID>"}` to `mydata-backend.primer.gr`, that host only), parsed by
  `primer/Parser.kt` `parseJson` (no layouts): `data` (Primer's view) cross-checked with
  `originalJson` when present. A missing UID answers HTTP 400 "δεν βρέθηκε", read through
  `acceptStatuses` as `receipt_not_found`. Sanitized by JSON path (`sanitizeJson`); fixtures are
  `.json` (`FixtureFetcher.serveJson` in core:data).
- **Pegasus** (`e-invoicing.pegcloud.io`): `/d/<29 letters and digits>`, the access token
  (canonicalized to upper case), never printed on the page. One Bootstrap document
  (`pegasus/Parser.kt`); each line is printed as a desktop row and a mobile list, which must
  agree (`crossChecked`). `documentType` retries a label without its "(…)" abbreviation. A
  cancelled document (the always-present, normally hidden cancellation note shown) is
  `not_a_purchase`. An unknown token answers the search page (`receipt_not_found`).

## Fixtures

`testdata/fixtures/<provider>/`: the sanitized sample page, its `.meta.json` and
`expected/<name>.json`, edited together with the parser. `FixturesTest` (and `EpsilonTest`)
compare the parse with the golden JSON and, on a difference, write the actual output to
`core/engine/build/golden/` for review. `DriftTest` is in `testing.md`.

## Text helpers

Stored keys depend on their exact behavior: reuse them, don't reinvent.
`text/PyStrings.kt` (`pySplit`, `pyStrip`, `pyIsDigit`, `pyRegex`: Unicode-aware regex),
`text/PyDecimal.kt` (`pyDivide`: 28 digits HALF_EVEN, `pyStr`), `text/PyTime.kt`
(`pyIsoFormat`, `pyLocalToOffset`), `text/Text.kt` (`normalizeText`, `stripDiacritics`,
`collapseWhitespace`, `fingerprint`), `text/Numbers.kt` (`parseDecimal`, `parseDate`),
`text/SequenceMatcher.kt`.
