# Changelog

What changed in each release of Eksoda. Earlier releases are described on the
[Releases](https://github.com/tsaklidis/MyEksoda/releases) page.

## 0.3.31 - S1, iView and e-invoicing receipts

### New

- Retail exchange-card receipts on `einvoice.s1ecos.gr` now import. Earlier refused receipts
  were not saved; scan them again to import them.
- Receipts on `www.iview.gr`'s new page (a pharmacy's e-shop receipt, for one) import again,
  now with the time of purchase.
- Receipts on `e-invoicing.gr` drawn as a printed report (Intersport's store receipts, a
  pharmacy's e-shop receipts) now import.

Receipts that failed because their company changed its page are tried again by themselves
when you install this version.

### Fixed

- An import could stay "Importing…" for days without ever failing or finishing. It now ends
  with an error you can act on, and scanning its link again, or opening the app, gets it
  going.

## 0.3.30 - Safety checks, tested further

A maintenance release with one fix you can feel. Install it over 0.3.29 as usual: your data
stays.

### Fixed

- Scrolling fast to the end of the list of categories, when you change a product's category,
  no longer makes the list jump and ignore your tap. The same goes for the other lists that
  slide up from the bottom: picking or merging products, the product form and the receipt
  filter.
- The check that keeps Eksoda from reaching addresses on your own network or device now reads
  every form of an internet address correctly. It already refused all the private ones; a
  public address written in one rare IPv6 form was refused as well, and is now allowed.

### Under the hood

- More tests guard the checks that protect you: which receipt links are accepted, how much a
  receipt site may send, how your details are removed from a page you send in a bug report,
  and how refunds and cancellations are told apart from purchases.

## 0.3.29 - Receipts from ESKAP

Receipts from one more e-receipt site now import. Install it over 0.3.28 as usual: your data
stays.

### New

- **ESKAP receipts** (`www.eskap.gr`, a supermarket's receipt, for one): the receipt's lines,
  VAT rates, total and payment are read from the page ESKAP shows. The page gives only the
  date of the purchase, so its time is taken from when the receipt was sent to AADE that day.
  Your details as the buyer and the card payment's details are not saved.
- Receipts from this site that Eksoda refused before ("not supported") were not saved: scan
  their QR codes again to import them.

## 0.3.28 - More receipt links recognized

Install it over 0.3.27 as usual: your data stays.

### Fixed

- **Impact receipts scanned from their QR code** (`einvoice.impact.gr/v/…`, Kotsovolos, for
  one) now import. When a shop splits an item into several lines on the receipt, such as a
  carrier bag and its environmental fee, they are added up into the one item you bought.
- **AADE cash-register checks on `www1.gsis.gr`**, AADE's older site name that some QR codes
  still print, now import like those on `www1.aade.gr`.
- **Entersoft receipts whose link ends in a document format** (`e-invoicing.gr/…/EN16931`,
  printed by IKEA, Leroy Merlin and some pharmacies) are now recognized instead of being
  refused as an unknown link. Thanks to @konet-gr for the fix.
- Receipts from these links that Eksoda refused before were not saved: scan their QR codes
  again to import them.

## 0.3.27 - Easier category choice

Install it over 0.3.26 as usual: your data stays.

### Changed

- **Choosing a product's category.** Editing a product no longer shows every category as a
  crowded row of chips. The category is one field with its icon and name; tap it to open a
  list with a search field (accents and capitals do not matter, so "γαλα" finds
  "Γαλακτοκομικά"). "No category" comes first, then your own categories and the built-in
  ones, each by name with its icon. The current category is highlighted and in view when the
  list opens, and one tap picks it.
- **A shop's default category** is chosen from the same list.
- **The Categories screen** sorts names the same way as the list, so accented names appear
  in the same order in both.

## 0.3.26 - Receipts from Pegasus and more Epsilon Digital shops

Receipts from two more e-receipt sites now import. Install it over 0.3.25 as usual: your data
stays.

### New

- **Pegasus receipts** (`e-invoicing.pegcloud.io`, an online shop's receipt, for one): the
  receipt's lines, VAT rates, total and payment are read from the page Pegasus shows. Your
  details as the buyer and the payment's bank details are not saved. A document Pegasus marks
  as cancelled is not imported as a purchase.
- **Epsilon Digital receipts on numbered sites** (`epsilondigital30.epsilonnet.gr`, used by
  online shops) now import. Each receipt is still fetched only from its link's own site.
- Receipts from these sites that Eksoda refused before ("not supported") were not saved: scan
  their QR codes again to import them.

### Fixed

- **Delivery notes printed with their short name**, such as "Δελτίο Αποστολής (ΔΑ)", are now
  recognized as delivery notes and not imported as purchases.

## 0.3.25 - E-shop receipts from Impact

Install it over 0.3.24 as usual: your data stays.

### Fixed

- **E-shop receipts from Impact import.** Some online shops on Impact (einvoice.impact.gr),
  such as a pharmacy's e-shop, print their receipts without a total per line and show the
  discount only for the whole receipt. These were refused as a changed page. They now import,
  and each line shows what it cost before the discount and how much was taken off. Receipts that
  waited for this update are imported by themselves the first time you open the app: nothing to
  scan again.
- **Shared receipt links with the receipt's name stuck to them.** When an Impact or s1ecos link
  arrives with the receipt's name ("EL…_2026-12-09_…") glued to its end, Eksoda now recognizes
  the receipt and fetches it from the link without the name.

## 0.3.24 - Clearer scanning and imports

Install it over 0.3.23 as usual: your data stays.

### Improved

- **Scan actions have names.** Under the camera, "Paste a link", "From a photo" and "Without a
  receipt" are written out under their icons, with "Done" below them. The flashlight and
  "Imports" moved to the top of the screen.
- **You feel each saved receipt.** A saved scan now gives two firm pulses instead of a light
  tap, so you notice it while holding the phone over a receipt. Your phone's touch feedback
  setting still applies: with it off, the phone stays still.
- **"Where it went" shows where it went.** Tapping it on Home opens Insights on this month,
  scrolled to the categories and their chart.
- **Products start with your latest.** The Products tab now opens on "Recently added": the
  products you entered most recently come first, including those on your latest receipt. Sorting by name or by most bought is
  still in the sort menu.
- **More about an import that is still waiting.** Each one says when you added it, and "Receipt
  page" shows the receipt in your browser, so you can tell which one it is. The app asks
  first, because the receipt link works like a password, and it never shows or copies the link.

### Fixed

- **Large changes read correctly.** A rise to 27 times last month's spending showed as
  "2.632%" in Greek, which looks like a small number. From double upwards Home and Insights now
  say "27.3 times as much", and large percentages, such as a budget used many times over, are
  written without a thousands dot ("2632%").

## 0.3.23 - No stuck import notification on older phones

Install it over 0.3.22 as usual: your data stays.

### Fixed

- **The "Importing receipt…" notification no longer stays forever.** On some phones with
  Android 11 or older (such as Xiaomi phones with MIUI), the notification shown while a receipt
  was imported could stay after the import had finished, and it could not be swiped away. On
  these phones imports now run without that notification. A receipt scanned or shared with the
  app open still imports at once. If you leave the app right away, it can take a little longer,
  but it is never lost. A notification that is already stuck goes away when you install this
  update. Android 12 and newer work as before.

## 0.3.22 - A smaller, faster app and fairer comparisons

Install it over 0.3.21 as usual: your data stays.

### Improved

- **A much smaller download.** The app file is about 11 MB instead of 36 MB, and it starts a
  little faster. Nothing changes in what the app does or in what it connects to.
- **Clearer screens.** The tabs share one header that never cuts off its title, every icon
  button shows its name when you press and hold it, and Settings lines up its labels.
- **Empty screens tell you what to do.** With no receipts yet, Home and Receipts offer "Scan a
  receipt" and Products offers "New product". Home no longer shows a comparison with last month
  before you have spent anything.
- **New product moved.** On Products, "New product" is now the + at the top, so the Scan button
  is the only large button on the tab.

### Fixed

- **Insights compares like with like.** "This month" is now compared with the same days of last
  month (1–4 December with 1–4 November), "this week" with the same days of last week and "this
  year" with the same days of last year. Before, it was compared with the days just before it.
  A category opened from Insights compares the same way.
- **Period chips.** In Insights, the chosen period is always scrolled into view, and the chips
  scroll to the edge of the screen instead of being cut off at the margin.

## 0.3.21 - iView receipts without a series

Install it over 0.3.20 as usual: your data stays.

### Fixed

- **iView receipts without a series.** Receipts from www.iview.gr that print only a number,
  with no series (such as some e-shop receipts paid through Skroutz), no longer fail with
  "The company changed its receipt page". Receipts that failed this way are tried again
  automatically after the update, so there is no need to scan them again.

### Improved

- **Clearer privacy note.** The data and privacy note in Settings now also says that Eksoda
  keeps no usage statistics, as well as sending none.

## 0.3.20 - Safer update checks

Install it over 0.3.19 as usual: your data stays.

### Improved

- **Clearer update checks.** Settings shows progress and explains connection, server, and unreadable-release errors. The check runs only when you tap the version and uses the app's safe HTTPS fetch rules. GitHub receives the release request and your IP address; no expense data is sent. Links are restricted to this repository, and debug builds open the release page instead of an APK that would install as a second app.

## 0.3.19 - Check for updates in Settings

Install it over 0.3.18 as usual: your data stays.

### New

- **Check for updates.** Tap the version in Settings to see whether a newer release is available. If there is one, open its APK download or the release page. Only that tap contacts GitHub for release information; no app or expense data is sent.

## 0.3.18 - Imports that no longer look stuck

An import that has to wait now says so, and you can try it again at once. Install it over
0.3.17 as usual: your data stays.

### New

- **Try now.** A receipt the provider has not published yet (common with AADE right after the
  purchase), or one whose site was down, waits for its next try, up to a day later. Its row in
  the imports list now has a "Try now" button, and scanning or sharing its link again does the
  same. Trying now does not push the next automatic try further away.
- **Waiting is not importing.** An import waiting to try again has its own icon, says when it
  tries again with the day ("Retrying tomorrow at 09:12", not just "09:12"), and, for a receipt
  not published yet, explains that a receipt can appear a few hours after the purchase and
  that Eksoda keeps checking by itself. Home shows these apart: "1 receipt waiting to try
  again" instead of counting them as importing.

### Fixed

- **Retry when the receipt's site refuses the request.** A site that turned Eksoda away (a
  firewall or a bot check in front of it) was taken for a changed receipt page: the import
  failed, said an app update would fix it, and offered no Retry. It now says the site refused
  the request and offers Retry, and scanning its link again tries it again.

## 0.3.17 - Three more receipt providers

Receipts from RapidSign, iView and Primer now import. Install it over 0.3.16 as usual: your
data stays.

### New

- **RapidSign receipts** (`invoices.rapidsign.gr`, a mini market's till receipt, for one): the
  receipt's lines, VAT rates, total and payment are read from the printout RapidSign shows.
- **iView receipts** (`www.iview.gr`, from shops that invoice with Oxygen, such as Olympian
  Gods): lines, VAT breakdown, totals and payment. iView shows no time of day, so the receipt
  is on its date only.
- **Primer receipts** (`primer.gr`, Pharmaverse, for one): Primer's page is only a viewer, so
  Eksoda asks Primer's own server for the receipt, sending the receipt's code from the QR
  code and nothing else.
- Receipts from these providers that Eksoda refused before ("not supported") were not saved:
  scan their QR codes again to import them.

## 0.3.16 - Receipts shared as a PDF or a picture

Share a receipt's PDF or picture to Eksoda, and failed imports that tell you what to do next.
Install it over 0.3.15 as usual: your data stays.

### New

- **Share a receipt as a PDF or a picture.** A shop's app that shares its e-receipt as a PDF or
  an image (Lidl Plus, for one), a screenshot of a receipt, or several of them at once: Eksoda
  is now in the share menu for them. It finds the receipt's QR code on your phone, on any of a
  PDF's first pages, and asks to import it, as it does for a shared link. Nothing is sent
  anywhere to read the file.
- **Failed imports tell you what to do.** Each failed import in the imports list says why it
  failed, when, and what helps: Retry when trying again can work, "Scan again" when this link
  will not import (scan the receipt's own QR code), or nothing at all when the next app update
  retries it by itself. Remove takes a failed import off the list; no receipt is deleted, and
  you can scan its link again.

### Fixed

- **s1ecos receipts with a discount line.** An invoice with a discount (a Nespresso order, for
  one) failed with "conflicting information"; it is now imported, the discount included.
- **A delivery note is not a purchase.** The QR code of a delivery note ("Δελτίο Αποστολής",
  which an e-shop may send beside the invoice) is now answered with a clear message: scan the
  purchase's receipt or invoice instead. It used to fail as a changed receipt page.
- **The receipt's code among several.** In a photo or a shared file with more than one QR code,
  the receipt's link is picked, not a loyalty or app code printed above it.
- **Scanning a link that cannot import again answers at once.** A link whose import failed for a
  reason trying again cannot change is answered with that reason, without downloading it again.
- **Retry when the shop's site answered with something else.** An import that failed because
  the site sent back no receipt page (a maintenance page, a page too large, or an address Eksoda
  does not connect to) can now be retried, or its code scanned again.

## 0.3.15 - Expenses without a receipt

Record what you paid without an e-receipt, and imports that keep a deleted receipt deleted.
Install it over 0.3.14 as usual: your data stays. The update adds the new expenses to the
database on your phone. **Household sync needs 0.3.15 on every phone**: a phone still on
0.3.14 says the two phones have different versions of Eksoda until it is updated too.

### New

- **Expenses without a receipt.** Add what you paid in cash at the market, a paper receipt
  without a QR code, or anything else with no e-receipt: "Enter without a receipt" in the
  scanner, or the new button in the receipts list. Write the amount, the date, how you paid
  and, if you like, a category, a description and a note. Such an expense shows in the
  receipts list marked "No receipt", and counts in your spending on Home, in Insights, in its
  category, and (paid by card or bank) in the year's e-payment total. Tap it to change it,
  swipe it to leave it out of your statistics, like a receipt.
- **A shop and its products, for a paper receipt.** An expense can be at a shop you already
  have receipts from: it then counts in that shop's spending and, without a category of its
  own, in the shop's category. Add the receipt's items (product, quantity in pieces, kilos or
  liters, and price): the amount becomes their sum, each product counts in its own category,
  and its price shows in the product's price history, marked as a purchase without a receipt.
  A product you have not bought before is added to your products.
- **Backups and household sync carry them.** Expenses without a receipt are in your backups,
  and sync to the household's other phones like your receipts.

### Fixed

- **A receipt you deleted stays deleted.** A receipt can arrive while its import is still
  waiting to be retried: from another phone of the household, or from another link to it. If
  you deleted it (on any of the household's phones), the import brought it back when it
  finished; it no longer does, nor does the retry of old failed imports after an update. Scan
  it again and it is saved as usual.
- **An import that could not save its error is retried at once.** When a failed import could
  not even record its failure, it waited for the next time you opened the app; it is now tried
  again right away.

## 0.3.14 - Receipts with damaged details still open

Fixes for receipts whose saved details are damaged. Install it over 0.3.13 as usual: your
data stays. The update makes one change to the database on your phone: each receipt now keeps
a note of whether it has warnings, worked out on the phone and never sent to your other phones.
Because of that, household sync keeps working between 0.3.13 and 0.3.14.

### Fixed

- **A receipt with damaged saved details opens.** If some of a receipt's saved details could
  not be read (after a failed update, for example, or from an older version), the receipt
  screen said the receipt was not there, though it was still in the list. It now opens with its
  shop, total and items, leaves out only what could not be read (payments or the VAT
  breakdown), and says so with the receipt's other warnings.
- **The receipt list marks the same receipts as their screens.** A receipt whose saved
  details were damaged showed a warning on its own screen but had no warning mark in the list,
  and the "Has warnings" filter left it out. The list's mark, the filter and the receipt
  screen now agree. Your receipts are checked once, the first time the app starts after the
  update.
- **A receipt with a damaged date opens, and gets its date back.** A receipt whose saved day
  could not be read failed to open, and could break the month's spending pace on Home or a
  backup. Its day is now worked out again from the receipt's time, the way the app does when it
  saves a receipt, so it shows, filters and counts on that day.
- **The e-payment total counts only the payments you can see.** A payment the receipt screen
  leaves out because its saved amount could not be read no longer counts toward the year's
  card and bank total.
- **The Imports list shows all its imports.** An import saved by a newer version of the app
  (brought back with a backup, for example) could leave the list looking empty. Such imports
  are now left out without hiding the others.

## 0.3.13 - Scan a receipt again after it failed to save

A small fix to the scanner. Install it over 0.3.12 as usual: your data stays, and household
sync keeps working between 0.3.12 and 0.3.13.

### Fixed

- **A receipt that failed to save can be scanned again.** If saving a receipt from a photo or
  a pasted link failed, scanning the same QR code with the camera did nothing until you left
  the scanner. It now tries again, as it already did for a code scanned with the camera first.
  Picking the photo or pasting the link again still works too.

## 0.3.12 - A better scanner, and e-shop receipts from Impact

A small update to the scanner and to receipts from Impact (`einvoice.impact.gr`). Install it
over 0.3.11 as usual: your data stays, and household sync keeps working between 0.3.11 and
0.3.12.

### Improved

- **More QR codes read from the camera.** The scanner looks at the camera picture in four times
  the detail, so small receipt codes, codes held far from the phone and slightly blurry ones
  read where they did not before. Worn thermal print, with gaps in the code, and codes shown on
  a phone screen in dark mode now read too, from the camera and from photos.
- **Tap to focus, pinch to zoom.** Tap the picture to focus where you tapped (a ring shows
  where), and zoom with two fingers for a small or distant code.

### Fixed

- **E-shop receipts from einvoice.impact.gr.** Some shops print the VAT category by name
  ("ΦΠΑ Κανονικός (24/17)%") instead of the rate, and their receipts failed with "the
  provider changed its page". They are now read. Scan them again: nothing was saved for them.
- **Your address is not saved.** On receipts that print the buyer's address or a delivery
  address (online orders), the address is no longer saved with the receipt.
- **Prices before VAT.** Shops that print unit prices before VAT no longer get a price
  warning, and the price is read as before VAT.
- **A camera picture the reader cannot take no longer stops the scanner.** It is skipped, and
  scanning goes on with the next one; before, it could close the app.

## 0.3.11 - Pharmacy receipts from Parochos

A small update that reads receipts from more shops. Install it over 0.3.10 as usual: your data
stays, and household sync keeps working between 0.3.10 and 0.3.11.

### New

- **Receipts on `srv2.parochos.gr`** now import, for example pharmacies'. They were refused
  as an unsupported provider. Parochos's other receipt sites (`srv.parochos.gr`,
  `srv3.parochos.gr`) are read too, and each receipt is fetched only from its link's own
  site. These receipts do not carry the shop's name, so most pharmacies show their VAT number
  until you rename them. Scan receipts that were refused before again: nothing was saved for them.

## 0.3.10 - Older LIDL receipts and Sklavenitis from e-invoicing.gr

A small update for receipts from Entersoft (`e-invoicing.gr`). Install it over 0.3.9 as usual:
your data stays, and household sync keeps working between 0.3.9 and 0.3.10.

### Fixed

- **Older e-invoicing.gr receipts.** Links printed until 2025
  (`e-invoicing.gr/edocuments/ViewInvoice?ct=…&id=…`), such as LIDL's, were refused as an
  unsupported link. They are now read. Scan receipts that were refused before again: nothing
  was saved for them.
- **Sklavenitis receipts from e-invoicing.gr under their own shop.** The VAT number was read
  together with the phone and ΓΕΜΗ numbers printed next to it, so these receipts went to a
  new shop named by a long number instead of Sklavenitis. New receipts get the right VAT
  number, and the ones already saved move to the right shop by themselves when the app
  starts, keeping your names and categories. On household phones that have not updated yet,
  the empty extra shop goes once they update.

## 0.3.9 - AB Vasilopoulos and Market In receipts

A small update that reads receipts from more supermarkets. Install it over 0.3.8 as usual: your
data stays, and household sync keeps working between 0.3.8 and 0.3.9.

### New

- **AB Vasilopoulos and Market In receipts.** Their e-receipts come from Epsilon Digital, on
  hosts of their own (`epsilondigital-abmarket.epsilonnet.gr`,
  `epsilondigital-marketin.epsilonnet.gr`), and were refused as an unsupported provider. They
  are now read like Sklavenitis' and Masoutis' receipts. AB Vasilopoulos is named from its
  first receipt; a Market In shop shows its VAT number until you rename it. Scan receipts that
  were refused before again: nothing was saved for them.
- **New Epsilon Digital shops work without an update.** Any
  `epsilondigital-<name>.epsilonnet.gr` link is now read, and the receipt is fetched only from
  that link's own site. If the site can't be reached, the import is tried again later like
  any other receipt, and the imports list shows what went wrong.

## 0.3.8 - Clearer product prices

A small update to a product's price page. Install it over 0.3.7 as usual: your data stays, and
household sync keeps working between 0.3.7 and 0.3.8.

### Fixed

- **The same price is the same price.** A product bought twice at 9,95 €/kg could show a
  rising chart, "2 διαφορετικές τιμές" and "▲ 0,00 € ακριβότερο από την προηγούμενη αγορά",
  because prices per kilo differed after the second decimal. Prices are now compared in
  cents, so the chart is flat and the page counts one price.
- **No more "0,00 €" changes.** The badge under the price appears only when the price went
  up or down since the last purchase, and "Πού είναι φθηνότερο" no longer says a shop is
  0,00 € cheaper.
- **The cheapest shop is the cheapest.** Two shops that both show the same average are now
  ranked by which is really cheaper, not by their names.
- **The same cents everywhere.** A price is rounded the same way on the receipt and on the
  product page.

### Improved

- **A tidier price chart.** A change of a cent is a gentle slope instead of a line from the
  bottom to the top, the lowest price's label no longer covers the values on the left, and
  the legend moves to a new line instead of breaking "Υψηλότερη" in two. When every purchase
  had the same price, the chart's legend no longer lists the lowest and highest.

## 0.3.7 - Warnings where the items are

A small update: a receipt's warnings now point at the items they are about. Install it over
0.3.6 as usual: your data stays, and household sync keeps working between 0.3.6 and 0.3.7.

### Improved

- **Items with a warning are marked in the list.** An item whose amounts don't agree shows a
  small "Διαφορά ποσού" tag in its row; tap it to read what doesn't add up. The card at the
  top of the receipt now says how many items are marked, and "Εμφάνιση" takes you to the first
  one, instead of listing the items' names there.
- **A calmer sign in the receipt list.** A receipt with warnings shows a small ⓘ next to the
  shop's name instead of the "⚠ Προσοχή" tag.

## 0.3.6 - Clearer receipt warnings

A small update: fewer false warnings on receipts, and the ones that remain say what they mean.
Install it over 0.3.5 as usual: your data stays, and household sync keeps working between
0.3.5 and 0.3.6.

### Fixed

- **Masoutis receipts from `e-invoicing.gr` no longer warn on every item.** These receipts
  print the unit price before VAT (3,90 for a yogurt that costs 4,40 with 13% VAT), and
  Eksoda took it for the price with VAT, so every item showed "Η τιμή μονάδας μιας γραμμής
  δεν ταιριάζει με το ποσό της". Receipts imported before this version keep the warning:
  delete such a receipt and scan it again.

### Improved

- **Receipt warnings are easier to read.** When a receipt's amounts don't agree with each
  other, a calm card explains it and says the amounts are shown exactly as the shop printed
  them. Warnings of the same kind are shown once, naming the items they concern, instead of
  one "Γραμμή 1, Γραμμή 2…" line each, and every message says what doesn't add up.
- **Warnings that deserve a closer look stand out.** A QR code whose data or amount differs
  from what AADE holds, a receipt without a MARK, a receipt not in euros or of an unknown
  type each get their own message in a highlighted card.

## 0.3.5 - Masoutis receipts and supermarket logos

A small update: Masoutis receipts now import, and the big supermarket chains show their logo.
Install it over 0.3.4 as usual: your data stays, and household sync keeps working between
0.3.4 and 0.3.5.

### New

- **Receipts on `epsilondigital-3rdpartb.epsilonnet.gr`** now import, for example Masoutis'.
  Scan the receipt's QR code as usual. Scan these receipts again: the earlier attempt was
  refused before anything was saved.
- **Supermarket logos.** AB Vasilopoulos, Sklavenitis, Masoutis, Lidl and My Market show
  their logo instead of their initials in Home, Receipts and the shop list, drawn in the app's
  own colors. Other shops keep their initials. My Market's receipts are issued by METRO ΑΕΒΕ,
  which also runs Metro Cash & Carry under the same tax number: if that shop is Metro Cash &
  Carry for you, rename it (for example "Metro Cash & Carry") and it shows its initials again.

### Fixed

- **Epsilon Digital receipts without the shop's name** now import instead of being refused.
  Until a receipt names the shop, it is shown by its tax number (ΑΦΜ); you can rename it.
- **Shops named Ταξιάρχης** (or ταξίδια, travel agencies) are no longer taken for taxis: a
  new shop such as "Φούρνος Ταξιάρχης" gets the bakery category. Shops already in the app keep
  the category they have; change it on the shop's page if needed.
- **Initials are shown as the shop's name is written**, never turned into capitals.

## 0.3.4 - A way to support Eksoda

A small update. Install it over 0.3.3 as usual: your data stays, and household sync keeps
working between 0.3.3 and 0.3.4.

### New

- **Support Eksoda.** Eksoda is free. If you find it useful, Settings → About now has a
  "Support Eksoda" link that opens `paypal.me/stsaklidis` in your browser, where you can make
  a donation. It is optional, unlocks nothing, and the app sends nothing to PayPal: it only opens
  the link when you tap it.

### Under the hood

- More tests for how receipts are stored and how household sync finds the other phones. Nothing
  changes in how the app works.

## 0.3.3 - Discounts on receipts

A small update: discounted items on receipts from `einvoice.impact.gr` (My Market, for example)
now import with their discount. Install it over 0.3.2 as usual: your data stays, and household
sync keeps working between 0.3.2 and 0.3.3.

### Fixed

- **Discounted items no longer show a unit price warning.** The discount column of these
  receipts ("Έκπτ. 1") is now read, so an item at 30% or 50% off no longer shows "Η τιμή
  μονάδας μιας γραμμής δεν ταιριάζει με το ποσό της". The receipt's total discount is read too. Receipts
  imported before this version keep the warning: delete such a receipt and scan it again.

### Improved

- **A discount that cannot be read is shown as such.** If a receipt prints a discount in a way
  Eksoda does not recognize yet, the receipt still imports, leaves that discount out, and says
  so in its warnings.

## 0.3.2 - One more receipt site, and synced receipts at a glance

A small update: receipts from one more e-receipt site now import, and the lists show which
receipts came from another phone of the household. Install it over 0.3.1 as usual: your data
stays, and household sync keeps working between 0.3.1 and 0.3.2.

### New

- **Receipts on `einvoice.s1ecos.gr`** now import, for example Sephora's. Scan the receipt's
  QR code as usual; the link printed on the receipt's page works too. Scan these receipts
  again: the earlier attempt was refused before anything was saved.

### Improved

- **Receipts from another phone are marked in the lists.** With household sync on, a receipt
  that another phone of the household scanned shows a small ⇄ mark next to the shop's name,
  in Receipts and in Home's recent receipts, so you can tell before opening it. Inside the
  receipt, the note about where it came from stays as it was.

## 0.3.1 - More receipts import

A small update for receipts that some shops' e-receipt pages kept from importing. Install it
over 0.3.0 as usual: your data stays, and household sync keeps working between 0.3.0 and
0.3.1.

### Fixed

- **Impact receipts that said "The receipt page has conflicting information"** now import.
  Some shops put an id of their own in the receipt link instead of the receipt's official one.
  The app now accepts such a receipt when its page names the scanned link as its own
  ([#6](https://github.com/tsaklidis/MyEksoda/issues/6)). Receipts that failed this way are
  tried again automatically after the update, so there is no need to scan them again.
- **Epsilon Digital receipts from smaller shops**, such as fuel stations (links on
  `epsilondigital-3rd.epsilonnet.gr`), are now supported. The shop's name is shown as the
  receipt prints it, which may be the station's label (for example "R203-ΚΟΖΑΝΗ"); you can
  rename the shop in the app. Scan these receipts again: the earlier attempt was refused before
  anything was saved.

### Improved

- **Payments on Impact receipts are checked more carefully.** The amount and the tip must
  match in both parts of the receipt page; a page whose payment details disagree is refused
  instead of being saved with the wrong amount. The receipt shows the payment method as
  printed (for example "EPAY A80").

## 0.3.0

### New: household sync

The phones of a household can now share one set of receipts, directly with each other over the
same Wi-Fi. There is still no server and no account, and nothing goes over the internet.

- **Off by default.** Turn it on in **Settings → Household sync**. Everything about sync is on
  that screen.
- **Pairing with a QR code.** On one phone tap **Add a phone**; on the other tap **Join a
  household** and scan the code. Pair each phone of the household once. The code works like a
  password for the household's data, so the app does not allow screenshots of it.
- **What is shared:** receipts and their lines, products, categories, shops, budgets and the
  household's settings. A receipt imported on two phones appears once, and so does a product
  both phones created. Edits and deletions reach the other phones; when the same thing was
  changed on two phones, the later change wins.
- **When it syncs:** automatically when two phones of the household have Eksoda open on the
  same Wi-Fi, or at once with **Sync now**.
- **History:** every sync is listed with its time, the other phone, how many items were added,
  changed or deleted, and the reason when it failed.
- **Receipt links stay on the phone that scanned them.** A receipt that came from another phone
  says so, and has no "Open original".
- **Leave household sync** at any time: the phone stops syncing and forgets the paired phones.
  Your data stays on the phone.
- **Private by design:** each sync is encrypted with the household's key, only phones on the
  local network are contacted, and phones without the key are refused.

Good to know:

- Both phones need this version. With an older version on one of them, the sync stops and
  asks you to update the app on both.
- Sync needs Wi-Fi (or Ethernet), with Eksoda open on both phones. Guest networks and some
  routers keep devices from seeing each other; the Sync screen then says that no phone was
  found.

### Other changes

- **Settings → Data and privacy** now mentions household sync among the app's connections.
- The database is upgraded automatically on the first start (schema 7). Your data is kept. As
  always, exporting a backup before updating is a good idea.

No new permissions. Joining a household uses the camera, which the receipt scanner already
uses.
