package io.github.shaonialife.cardeck.audio.voicemic

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class VoiceMicWavTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun finalizesRealPcm16MonoHeaderAndCloseIsIdempotent() {
        val wav = VoiceMicWav.create(temporary.root, "one")
        wav.write(byteArrayOf(1, 0, -1, 127))
        wav.close()
        wav.close()
        val bytes = wav.file.readBytes()
        val header = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals("RIFF", String(bytes.copyOfRange(0, 4)))
        assertEquals(40, header.getInt(4))
        assertEquals(24000, header.getInt(24))
        assertEquals(1, header.getShort(22).toInt())
        assertEquals(16, header.getShort(34).toInt())
        assertEquals(4, header.getInt(40))
        assertArrayEquals(byteArrayOf(1, 0, -1, 127), bytes.copyOfRange(44, 48))
    }

    @Test fun refusesCollisionOddPcmAndBudgetWithoutDeletingEvidence() {
        val first = VoiceMicWav.create(temporary.root, "same")
        assertThrows(java.nio.file.FileAlreadyExistsException::class.java) {
            VoiceMicWav.create(temporary.root, "same")
        }
        assertThrows(IllegalArgumentException::class.java) { first.write(byteArrayOf(1)) }
        first.close()
        File(temporary.root, "budget.wav").outputStream().use { it.write(ByteArray(1024)) }
        assertThrows(java.io.IOException::class.java) {
            VoiceMicWav.create(temporary.root, "other", budgetBytes = 1024)
        }
        assertTrue(first.file.exists())
    }

    @Test fun fileLimitPreservesValidPartialWav() {
        val wav = VoiceMicWav.create(temporary.root, "limit", maxPcmBytes = 4)
        wav.write(ByteArray(4))
        assertThrows(java.io.IOException::class.java) { wav.write(ByteArray(2)) }
        wav.close()
        assertEquals(48, wav.file.length())
        assertEquals(4, ByteBuffer.wrap(wav.file.readBytes()).order(ByteOrder.LITTLE_ENDIAN).getInt(40))
    }

    @Test fun concurrentOpenReservationsCannotOverbookDirectoryBudget() {
        val first = VoiceMicWav.create(temporary.root, "reserved", maxPcmBytes = 100, budgetBytes = 200)
        assertThrows(java.io.IOException::class.java) {
            VoiceMicWav.create(temporary.root, "overbooked", maxPcmBytes = 100, budgetBytes = 200)
        }
        first.close()
        val second = VoiceMicWav.create(temporary.root, "afterClose", maxPcmBytes = 100, budgetBytes = 200)
        second.close()
    }
}
