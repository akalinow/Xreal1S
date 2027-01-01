package com.virtualscreen.glasses

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class RecordSplitterTest {
    private fun record(n: Int) = RecordSplitter.HEADER + ByteArray(RecordSplitter.SIZE - RecordSplitter.HEADER.size) { n.toByte() }

    private fun split(data: ByteArray, chunk: Int): Pair<List<ByteArray>, Long> {
        val out = mutableListOf<ByteArray>()
        val s = RecordSplitter { out += it }
        data.toList().chunked(chunk).forEach { s.feed(it.toByteArray(), it.size) }
        return out to s.skippedBytes
    }

    @Test fun anyChunkSizeGivesSameRecords() {
        val data = record(1) + record(2) + record(3)
        for (chunk in listOf(1, 7, 133, 134, 135, 1000)) {
            val (out, skipped) = split(data, chunk)
            assertEquals(3, out.size)
            assertArrayEquals(record(2), out[1])
            assertEquals(0L, skipped)
        }
    }

    @Test fun skipsPartialRecordAtStart() {
        val (out, skipped) = split(record(1).copyOfRange(50, 134) + record(2), 64)
        assertEquals(1, out.size)
        assertArrayEquals(record(2), out[0])
        assertEquals(84L, skipped)
    }

    @Test fun repeatedMarkerByteStillFindsHeader() {
        val (out, skipped) = split(byteArrayOf(0x28, 0x28, 0x36, 0x28) + record(5), 3)
        assertEquals(1, out.size)
        assertEquals(4L, skipped)
    }
}
