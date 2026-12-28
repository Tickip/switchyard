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
