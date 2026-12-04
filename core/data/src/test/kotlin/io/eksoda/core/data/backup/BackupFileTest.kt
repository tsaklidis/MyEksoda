package io.eksoda.core.data.backup

import assertk.assertFailure
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.prop
import io.eksoda.core.data.repository.BackupError
import io.eksoda.core.data.repository.BackupException
import org.junit.Test
import java.nio.ByteBuffer
import java.time.Instant

class BackupFileTest {
    private val plaintext = "zip bytes, any content".toByteArray()
    private val createdAt = Instant.parse("2026-11-17T10:00:00.123Z")

    private fun encrypt(passphrase: String = PASSPHRASE) =
        BackupFile.encrypt(plaintext, passphrase, "1.0.0 (1)", createdAt, iterations = ITERATIONS)

    private fun assertError(error: BackupError, block: () -> Unit) {
        assertFailure(block)
            .isInstanceOf(BackupException::class)
            .prop(BackupException::error)
            .isEqualTo(error)
    }

    @Test
    fun `round trip with the same passphrase`() {
        val decrypted = BackupFile.decrypt(encrypt(), PASSPHRASE)
        assertThat(decrypted.plaintext.toList()).isEqualTo(plaintext.toList())
        assertThat(decrypted.header.createdAt).isEqualTo(Instant.parse("2026-11-17T10:00:00Z"))
        assertThat(decrypted.header.appVersion).isEqualTo("1.0.0 (1)")
    }

    @Test
    fun `composed and decomposed accents give the same key`() {
        val composed = "καλημέρα κόσμε 2026"
        val decomposed = java.text.Normalizer.normalize(composed, java.text.Normalizer.Form.NFD)
        val decrypted = BackupFile.decrypt(encrypt(composed), decomposed)
        assertThat(decrypted.plaintext.toList()).isEqualTo(plaintext.toList())
    }

    @Test
    fun `a wrong passphrase is refused`() {
        assertError(BackupError.WRONG_PASSPHRASE) {
            BackupFile.decrypt(encrypt(), "wrong passphrase!")
        }
    }

    @Test
    fun `a changed ciphertext byte is refused`() {
        val file = encrypt()
        file[file.lastIndex] = (file.last().toInt() xor 1).toByte()
        assertError(BackupError.WRONG_PASSPHRASE) { BackupFile.decrypt(file, PASSPHRASE) }
    }

    @Test
    fun `a changed header byte is refused, the header is authenticated`() {
        val file = encrypt()
        val text = file.toString(Charsets.ISO_8859_1)
        val at = text.indexOf("1.0.0")
        file[at] = '2'.code.toByte()
        assertError(BackupError.WRONG_PASSPHRASE) { BackupFile.decrypt(file, PASSPHRASE) }
    }

    @Test
    fun `other files are not backups`() {
        assertError(BackupError.NOT_A_BACKUP) {
            BackupFile.decrypt("PK\u0003\u0004 a zip file".toByteArray(), PASSPHRASE)
        }
        assertError(BackupError.NOT_A_BACKUP) { BackupFile.decrypt(ByteArray(3), PASSPHRASE) }
    }

    @Test
    fun `a newer format is reported as such`() {
        val file = encrypt()
        val text = file.toString(Charsets.ISO_8859_1)
        val at = text.indexOf("\"format\":1") + "\"format\":".length
        file[at] = '9'.code.toByte()
        assertError(BackupError.NEWER_VERSION) { BackupFile.decrypt(file, PASSPHRASE) }
    }

    @Test
    fun `unsupported encryption parameters are damaged`() {
        val file = encrypt()
        val header = header(file)
        val invalidHeaders = listOf(
            header.replace("PBKDF2-HMAC-SHA256", "unknown-kdf"),
            header.replace("AES-256-GCM", "unknown-cipher"),
            header.replace("\"format\":1", "\"format\":0"),
            header.replace("\"iterations\":$ITERATIONS", "\"iterations\":0"),
            header.replace(Regex("""(?<="salt":")[^"]+"""), "AA=="),
            header.replace(Regex("""(?<="nonce":")[^"]+"""), "AA=="),
        )

        invalidHeaders.forEach { invalid ->
            assertError(BackupError.DAMAGED) {
                BackupFile.decrypt(withHeader(file, invalid), PASSPHRASE)
            }
        }
    }

    @Test
    fun `invalid header lengths are damaged`() {
        val zeroLength = encrypt().also {
            ByteBuffer.wrap(it, MAGIC_BYTES, LENGTH_BYTES).putInt(0)
        }
        val oversizedLength = encrypt().also {
            ByteBuffer.wrap(it, MAGIC_BYTES, LENGTH_BYTES).putInt(Int.MAX_VALUE)
        }

        assertError(BackupError.DAMAGED) { BackupFile.decrypt(zeroLength, PASSPHRASE) }
        assertError(BackupError.DAMAGED) { BackupFile.decrypt(oversizedLength, PASSPHRASE) }
    }

    private fun header(file: ByteArray): String {
        val length = ByteBuffer.wrap(file, MAGIC_BYTES, LENGTH_BYTES).int
        return file.copyOfRange(HEADER_OFFSET, HEADER_OFFSET + length).toString(Charsets.UTF_8)
    }

    private fun withHeader(file: ByteArray, header: String): ByteArray {
        val oldLength = ByteBuffer.wrap(file, MAGIC_BYTES, LENGTH_BYTES).int
        val headerBytes = header.toByteArray(Charsets.UTF_8)
        return file.copyOfRange(0, MAGIC_BYTES) +
            ByteBuffer.allocate(LENGTH_BYTES).putInt(headerBytes.size).array() +
            headerBytes +
            file.copyOfRange(HEADER_OFFSET + oldLength, file.size)
    }

    private companion object {
        const val MAGIC_BYTES = 8
        const val LENGTH_BYTES = 4
        const val HEADER_OFFSET = MAGIC_BYTES + LENGTH_BYTES
        const val PASSPHRASE = "correct horse battery"

        /** Fast for tests; the file records the count, so decrypt follows it. */
        const val ITERATIONS = 1_000
    }
}
