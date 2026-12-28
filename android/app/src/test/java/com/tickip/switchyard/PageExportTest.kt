package com.tickip.switchyard

import org.junit.Assert.*
import org.junit.Test

class PageExportTest {
    @Test fun generatedFilenameUsesDispositionAndNeverOpaqueId() {
        assertEquals("report.csv", DownloadRules.fileName("", "attachment; filename=report.csv", "csv"))
        assertEquals("safe.txt", DownloadRules.fileName("", "attachment; filename=../../safe.txt", "txt"))
        assertEquals("report+é.csv", DownloadRules.fileName("", "attachment; filename*=UTF-8''report+%C3%A9.csv", "csv"))
        assertEquals("download.csv", DownloadRules.fileName("", null, "csv"))
    }

    @Test fun generationAddressAndDeadlineMustMatch() {
        val read = BlobRead(7, "http://localhost/fixture", 100)
        assertTrue(read.live(7, "http://localhost/fixture", 100))
        assertFalse(read.live(8, "http://localhost/fixture", 100))
        assertFalse(read.live(7, "http://localhost/other", 100))
        assertFalse(read.live(7, "http://localhost/fixture", 100 + PageExport.TIME_MS))
        assertTrue(read.finish())
        assertFalse(read.finish())
        assertFalse(read.approve())
    }

    @Test fun onlyApprovedExactChunksCanCompleteOnce() {
        val data = "data:text/plain;base64,YWJj"
        val read = BlobRead(1, "http://localhost/", 0)
        assertFalse(read.begin(data.length))
        assertTrue(read.approve())
        assertFalse(read.approve())
        assertFalse(read.begin(0))
        assertFalse(read.begin(PageExport.MAX_ENCODED + 1))
        assertTrue(read.begin(data.length))
        assertFalse(read.begin(data.length))
        assertFalse(read.append(data.dropLast(1)))
        assertFalse(read.append(data + "x"))
        assertNull(read.data())
        assertTrue(read.append(data))
        assertEquals(data, read.data())
        assertFalse(read.append("x"))
        assertTrue(read.finish())
        assertNull(read.data())
    }

    @Test fun rejectsForgedOrTruncatedBlobDataAndAcceptsEmptyFile() {
        assertEquals("text/plain", PageExport.blobType("data:text/plain;base64,YWJj"))
        assertEquals("", PageExport.blobType("data:;base64,"))
        assertEquals("application/vnd.android.package-archive", PageExport.blobType("data:application/vnd.android.package-archive;base64,AA=="))
        for (invalid in listOf("", "data:text/plain,abc", "data:text/plain;base64,YWJ", "data:text/plain;base64,AA=A",
            "data:text/plain;base64,====", "data:text/plain;base64,AA%0", "data:text/plain;base64,AA\n=",
            "data:" + "x".repeat(PageExport.HEADER_MAX) + ";base64,AA==")) assertNull(invalid, PageExport.blobType(invalid))
        assertTrue(PageExport.lengthAllowed(PageExport.MAX_ENCODED))
        assertFalse(PageExport.lengthAllowed(PageExport.MAX_ENCODED + 1))
    }

    @Test fun sameAddressAfterHistoryRoundTripCannotReviveConsent() {
        val address = "http://localhost/fixture"
        val read = BlobRead(7, address, 100)
        assertTrue(read.approve())
        assertFalse(read.live(8, "http://localhost/other", 101))
        assertFalse(read.live(9, address, 102))
        assertTrue(read.finish())
        assertFalse(read.live(7, address, 103))
    }

    @Test fun percentDecodedBytesAreNotReinterpretedAsText() {
        val binary = byteArrayOf(0xff.toByte(), 0)
        assertArrayEquals(binary, PageExport.decodeData("data:application/octet-stream,%FF%00"))
        assertArrayEquals(binary, PageExport.decodeData("data:application/octet-stream;base64,%2FwA%3D"))
        assertArrayEquals(byteArrayOf(43, 43), PageExport.decodeData("data:,+%2B"))
        assertArrayEquals(byteArrayOf(35), PageExport.decodeData("data:,%23"))
        assertNull(PageExport.decodeData("data:,abc#fragment"))
        assertNull(PageExport.decodeData("data:;base64,QUJD#fragment"))
        assertArrayEquals(byteArrayOf(), PageExport.decodeData("data:;base64,"))
        assertArrayEquals(byteArrayOf(65, 66, 67), PageExport.decodeData("data:;base64,QUJD"))
    }

    @Test fun rejectsMalformedOrOversizedDataBeforeAllocation() {
        for (invalid in listOf("data:,%", "data:,%GG", "data:,%1", "data:,é",
            "data:;base64,AA=A", "data:;base64,A===",
            "data:;base64,AB==", "data:;base64,AAA", "data:;base64,AA%ZZ",
            "data:;base64,AA==%20", "data:text/plain")) {
            assertNull(invalid, PageExport.decodeData(invalid))
        }
        assertTrue(PageExport.validData("data:,%FF", 1))
        assertFalse(PageExport.validData("data:,%FF%00", 1))
        assertFalse(PageExport.validData("data:;base64,/wA=", 1))
    }

    @Test fun expiredOfferCannotPromptOrCancelANewerOffer() {
        val gate = DownloadGate<String>()
        assertEquals(DownloadGate.Decision.ASK, gate.decide("expired", false, false, 0))
        assertTrue(gate.discard("expired"))
        assertNull(gate.next())
        assertEquals(DownloadGate.Decision.ASK, gate.decide("new", false, false, 1))
        assertEquals(emptyList<String>(), gate.answer("expired", true))
        assertEquals(emptyList<String>(), gate.answer("expired", false))
        assertEquals("new", gate.next())
    }

    @Test fun encodedLengthAtBoundaryStillChecksDecodedSize() {
        assertEquals(PageExport.MAX_BYTES.toLong(), PageExport.decodedSize(PageExport.MAX_BASE64, 1))
        assertNull(PageExport.decodedSize(PageExport.MAX_BASE64, 0))
        assertNull(PageExport.decodedSize(PageExport.MAX_BASE64 + 4, 2))
        assertNull(PageExport.decodedSize(3, 0))
        assertNull(PageExport.decodedSize(0, 1))
        assertEquals(0L, PageExport.decodedSize(0, 0))
    }

    @Test fun onePendingPayloadAcrossTabsAndOnlyOwnerCanRelease() {
        val first = Any()
        val second = Any()
        try {
            assertTrue(PageExport.reserve(first))
            assertFalse(PageExport.reserve(second))
            PageExport.release(second)
            assertFalse(PageExport.reserve(second))
            PageExport.release(first)
            assertTrue(PageExport.reserve(second))
        } finally {
            PageExport.release(first)
            PageExport.release(second)
        }
    }
}
