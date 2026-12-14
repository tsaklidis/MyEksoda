package io.eksoda.engine.providers.impact

// Field names of the Impact receipt page.
//
// The commercial view marks fields with `field-<Name>` CSS classes. The tax view (myDATA) uses
// label/value table rows whose labels are Greek in every culture (observed 2026-11-14). Labels
// are compared after whitespace collapsing.

internal object Labels {
    // --- Commercial view ---------------------------------------------------------------------
    val ADDRESS_FIELDS = setOf("Street", "Number", "City", "Postal", "Country")

    /** Fields read per section; any other field there is reported in unknown_fields (format drift). */
    val COMMERCIAL_KNOWN: Map<String, Set<String>> = mapOf(
        "header" to setOf(
            "RegisteredName", "Activities", "Vat", "TaxOffice", "GeneralCommercialRegistryNumber",
            "RegistrationNumber", "Phones", "Emails", "Url", "OtherInfo",
        ) + ADDRESS_FIELDS,
        "identity" to setOf("InvoiceType", "IssuerFormatedInvoiceSeriesNumber", "DateIssued"),
        "line" to setOf(
            "Code", "Description1", "Quantity", "MeasurementUnit", "UnitPrice", LINE_DISCOUNT,
            "NetTotal", LINE_NET_TOTAL_ELISE, "VatCategory", "VATTotal", "Total",
        ),
        // The tip is checked against the tax view's (read from here only without one).
        "payment" to setOf("PaymentMethodType", "Amount", "TipAmount"),
        "summary" to setOf(
            "CurrencyCode",
            "TotalAllowances",
            "TotalNetAmount",
            "TotalVATAmount",
            "TotalGrossValue",
        ),
        "certification" to setOf("Mark", "Uid", "ServiceSupplier"),
    )

    /** The line discount in euros, headed "Έκπτ. 1" (observed 2026-11-21). */
    const val LINE_DISCOUNT = "Amount"

    /** The line net on white-label hosts (s1ecos, observed 2026-11-21); Impact's is `NetTotal`. */
    const val LINE_NET_TOTAL_ELISE = "EliseCore-Details-NetTotal"

    /**
     * The line's final amount, headed "Τελικό", on pages without a `Total` column (a pharmacy
     * e-shop, observed 2026-12-10: net 13,77 + VAT 3,30 = 17,07). Despite its name it is the gross
     * after the line's allowances, so it is read only when it is the line's net plus its taxes.
     * Not in [COMMERCIAL_KNOWN]: beside a `Total` column it is not read, and stays format drift.
     */
    const val LINE_FINAL_ELISE = "EliseCore-Details-NetTotalAfterInlineALCs"

    /** Personal or secret values that are never read (the sanitizer replaces them). */
    val COMMERCIAL_DROP = setOf("TransactionId", "Authentication")

    // --- Tax view (myDATA) -------------------------------------------------------------------
    val TAX_HEADER = mapOf(
        "Σειρά Παραστατικού" to "series",
        "ΑΑ Παραστατικού" to "number",
        "Ημερομηνία Έκδοσης" to "issue_date",
        "Είδος Παραστατικού" to "type_code",
        "Νόμισμα" to "currency",
        "Ένδειξη Αυτοτιμολόγησης" to "self_billing",
    )
    val TAX_ISSUER =
        mapOf("ΑΦΜ" to "vat", "Κωδ. Χώρας" to "country", "Αρ. Εγκατάστασης" to "branch")
    const val ISSUER_PARTY_TITLE = "Στοιχεία Εκδότη"

    /**
     * myDATA's other correlated entities: parties of a delivery other than the issuer and the
     * buyer (a carrier, a sender, a recipient, possibly a person; the page's own spelling). The
     * parser never reads them. The sanitizer keeps one only when it is the carrier the commercial
     * view names ([COMMERCIAL_CARRIER], the same VAT number: a courier company, observed
     * 2026-12-01 on an s1ecos delivery note) and fakes any other like the buyer.
     */
    const val RELATED_ENTITIES_PARTY_TITLE = "Λοιπές συσχετιζόμενες οντοτήτες"

    /** The commercial view's carrier ("Μεταφορέας"): a business, never read. */
    const val COMMERCIAL_CARRIER = "div.Transporter"

    /**
     * The commercial view's order details ("Στοιχεία Διακίνησης", never read) and the fields there
     * that identify the customer's order: its number and reference code (observed 2026-12-01).
     * The sanitizer fakes them. The movement's purpose ("Πώληση", or a merchant's own such as
     * "Standing Order Club"), the shipping method and the dispatch time describe the delivery,
     * not the customer, and are printed elsewhere on the page too.
     */
    const val COMMERCIAL_ORDER = ".section-distributordetails"

    /**
     * The e-shop's order number is headed "Αρ. Παρ. Eshop" on some pages (observed 2026-12-10);
     * "Κωδικός Παραγγελίας" is `OrderCode` (an electronics chain, observed 2026-12-14).
     */
    val COMMERCIAL_ORDER_FIELDS = setOf(
        "OrderNumber",
        "OrderCode",
        "ReferenceCode",
        "EliseCore-DistributionDetails-Project",
    )

    /** The cell holding the delivery (buyer's) address in the tax view's header. */
    const val TAX_DELIVERY_ADDRESS = "OtherDeliveryNoteHeaderDeliveryAddress"

    /** The cell holding where the goods left from in the tax view's header (the shop's). */
    const val TAX_LOADING_ADDRESS = "OtherDeliveryNoteHeaderLoadingAddress"

    /** The commercial view's delivery details: the buyer's address (never read). */
    const val COMMERCIAL_DELIVERY = ".section-distributiondetails-destination"

    /**
     * The commercial view's recipient ("Παραλήπτης", never read): the buyer's name and address
     * again, beside the customer's own block (an electronics chain, observed 2026-12-14).
     */
    const val COMMERCIAL_RECIPIENT = ".Recipient"

    /** The commercial view's issuer header (the shop's own name and addresses). */
    const val COMMERCIAL_HEADER = ".section-header"

    /** The commercial view's dispatch details: where the goods left from (never read). */
    const val COMMERCIAL_ORIGIN = ".section-distributiondetails-origin"
    val TAX_SUMMARY = mapOf(
        "Σύνολο Καθαρής Αξίας" to "net",
        "Σύνολο ΦΠΑ" to "vat",
        "Σύνολο Παρ. Φόρων" to "withheld",
        "Σύνολο Τελών" to "fees",
        "Σύνολο Ψηφιακού Τέλους συναλλαγής" to "digital_fee",
        "Σύνολο Λοιπών Φόρων" to "other_taxes",
        "Σύνολο Χαρτοσήμου" to "stamp_duty",
        "Σύνολο Κρατήσεων" to "deductions",
        "Συνολική Αξία" to "gross",
    )
    val TAX_PAYMENT = mapOf(
        "Τύπος Πληρωμής" to "method_code",
        "Αναλογούν Ποσό" to "amount",
        "Φιλοδώρημα" to "tip",
    )
    val TAX_IDENTIFIERS = mapOf(
        "Μοναδικός Αριθμός Καταχώρησης Παραστατικού" to "mark",
        "Αναγνωριστικό Παραστατικού" to "uid",
        "Url με το οποίο ο λήπτης του παραστατικού θα μπορεί να το λαμβάνει" to "url",
        "Μοναδικός Αριθμός Καταχώρησης Ακυρωτικού" to "cancellation_mark",
    )

    /** Long labels matched by prefix. */
    val TAX_IDENTIFIER_PREFIXES = mapOf("Αδυναμία Επικοινωνίας Παρόχου" to "transmission_failure")
    val TAX_LINE = mapOf(
        "ΑΑ Γραμμής" to "line_number",
        "Είδος Γραμμής" to "line_type_code",
        "Κωδικός Είδους" to "code",
        "Περιγραφή Είδους" to "description",
        "Ποσότητα" to "quantity",
        "Είδος Ποσότητας" to "unit_code",
        "Επισήμανση" to "detail_type",
        "Καθαρή Αξία" to "net",
        "Κατηγορία ΦΠΑ" to "vat_category",
        "Ποσό ΦΠΑ" to "vat",
        "Κατηγορία Αιτίας Εξαίρεσης ΦΠΑ" to "vat_exemption",
        "Δικαίωμα Έκπτωσης" to "deduction_right",
        "Ποσό Παρ. Φόρου" to "withheld",
        "Κατηγορία Συντελεστή Παρ. Φόρου" to "withheld_category",
        "Ποσό Ψηφιακού Τέλους συναλλαγής" to "digital_fee",
        "Κατηγορία Συντελεστή Ψηφιακού Τέλους συναλλαγής" to "digital_fee_category",
        "Ποσό Τελών" to "fees",
        "Κατηγορία Συντελεστή Τελών" to "fees_category",
        "Ποσό Λοιπών Φόρων" to "other_taxes",
        "Κατηγορία Συντελεστή Λοιπών Φόρων" to "other_taxes_category",
        "Ποσό Χαρτοσήμου" to "stamp_duty",
        "Ποσό Φόρου Διαμονής" to "accommodation_tax",
        "Ποσό Κρατήσεων" to "deductions",
        "Σχόλια Γραμμής" to "comments",
        "Ένδειξη μη συμμετοχής στο ΦΠΑ (έσοδα – εκροές)" to "not_vat_relevant",
    )

    /** Personal or secret values: skipped, never stored (the sanitizer replaces them). */
    val TAX_DROP = setOf(
        "Μοναδική Ταυτότητα Πληρωμής",
        "ID Τερματικού POS",
        "Provider’s Id",
        "Provider's Id",
        "Υπογραφή",
        "Συμβολοσειρά Αυθεντικοποίησης Παρόχου",
    )

    /** By document id (`/p/` links), or by authentication code (s1ecos `/v/` links). */
    val NOT_FOUND_MARKERS = listOf("Document with UniqueId", "Document with AuthenticationCode")
}
