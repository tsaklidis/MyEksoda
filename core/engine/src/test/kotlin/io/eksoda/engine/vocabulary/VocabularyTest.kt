package io.eksoda.engine.vocabulary

import assertk.assertThat
import assertk.assertions.isEqualTo
import io.eksoda.engine.mydata.DocumentKind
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
}
