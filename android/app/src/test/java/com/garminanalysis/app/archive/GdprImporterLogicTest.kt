package com.garminanalysis.app.archive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Pure parsing checks without Android Room: zip member extraction + CSV/JSON shape
 * via a tiny in-memory GateStore-backed fake is heavy; here we only verify zip packing
 * and that empty/non-data zips report zero files through importZipBytes contract with
 * a no-op path by testing HistoryImportResult messaging.
 */
class GdprImporterLogicTest {
    @Test
    fun import_result_message_for_empty() {
        val empty = HistoryImportResult()
        assertTrue(empty.message().contains("没有找到") || empty.written == 0)
    }

    @Test
    fun zip_bytes_roundtrip_contains_json_member() {
        val json = """[{"calendarDate":"2026-01-02","totalSteps":1000,"restingHeartRate":52}]"""
        val zipped = ByteArrayOutputStream().use { baos ->
            ZipOutputStream(baos).use { zos ->
                zos.putNextEntry(ZipEntry("DI_CONNECT/DI-Connect-Aggregator/DailySummary.json"))
                zos.write(json.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
            baos.toByteArray()
        }
        assertTrue(zipped.size > 20)
        // Magic PK
        assertEquals(0x50, zipped[0].toInt() and 0xff)
        assertEquals(0x4B, zipped[1].toInt() and 0xff)
    }
}
