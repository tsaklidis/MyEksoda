package io.eksoda.engine.vocabulary

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import io.eksoda.engine.mydata.DocumentKind
import io.eksoda.engine.mydata.PaymentMethod
import org.junit.jupiter.api.Test

class VocabularyTest {
    @Test
    fun `a type label with its abbreviation in parentheses is the type it names`() {
        assertThat(documentType("Απόδειξη Λιανικής Πώλησης (ΑΛΠ)"))
            .isEqualTo("11.1" to DocumentKind.SALE)
        assertThat(documentType("Απόδειξη Παροχής Υπηρεσιών (ΑΠΥ)").first).isEqualTo("11.2")
        assertThat(documentType("Δελτίο Αποστολής (ΔΑ)").first).isEqualTo("9.3")
        // The listed form with the abbreviation first still reads.
        assertThat(documentType("ΑΛΠ (Απόδειξη Λιανικής Πώλησης)").first).isEqualTo("11.1")
    }

    @Test
    fun `an unknown label in parentheses still falls back to its keywords`() {
        assertThat(documentType("Απόδειξη Είσπραξης (ΑΕ)")).isEqualTo(null to DocumentKind.SALE)
        assertThat(documentType("(ΧΧ)")).isEqualTo(null to DocumentKind.OTHER)
    }

    @Test
    fun `unknown refunds reduce spending and cancellations are never sales`() {
        // A refund or return printed as a receipt is a credit note, not a sale.
        for (label in listOf("Απόδειξη Επιστροφής", "Πιστωτικό Τιμολόγιο Πώλησης", "επιστροφή")) {
            assertThat(documentType(label), name = label)
                .isEqualTo(null to DocumentKind.CREDIT_NOTE)
        }
        // A cancellation is left for review, even when it names a receipt or an invoice.
        for (label in listOf("Ακυρωτική Απόδειξη", "Ακυρωτικό Τιμολογίου")) {
            assertThat(documentType(label), name = label).isEqualTo(null to DocumentKind.OTHER)
        }
        assertThat(documentType("Τιμολόγιο - Δελτίο Αποστολής"))
            .isEqualTo(null to DocumentKind.SALE)
        assertThat(documentType(null)).isEqualTo(null to DocumentKind.OTHER)
    }

    @Test
    fun `currencies are read from the euro sign, known labels and ISO codes`() {
        assertThat(currency("12,50 €")).isEqualTo("EUR")
        assertThat(currency("Ευρώ")).isEqualTo("EUR")
        assertThat(currency("eur")).isEqualTo("EUR")
        assertThat(currency("USD")).isEqualTo("USD")
        // Neither a known label nor a three-letter ASCII code.
        for (label in listOf(null, "", "   ", "EURO", "U5D", "ΔΡΧ")) {
            assertThat(currency(label), name = label.toString()).isNull()
        }
    }

    @Test
    fun `payment labels are matched whatever their case and accents`() {
        assertThat(paymentMethod("pos / e-pos")).isEqualTo(PaymentMethod.CARD)
        assertThat(paymentMethod("Μετρητά")).isEqualTo(PaymentMethod.CASH)
        assertThat(paymentMethod("Κουπόνι")).isNull()
        assertThat(paymentMethod(null)).isNull()
    }
}
