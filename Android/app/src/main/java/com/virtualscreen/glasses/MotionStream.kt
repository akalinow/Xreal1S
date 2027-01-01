package com.virtualscreen.glasses

import android.net.ConnectivityManager
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket

/** Splits the glasses' motion stream into fixed-size records, finding its place again if bytes are lost. */
class RecordSplitter(private val onRecord: (ByteArray) -> Unit) {
    private val record = ByteArray(SIZE)
    private var filled = 0
    var skippedBytes = 0L
        private set

    fun feed(data: ByteArray, length: Int) {
        for (i in 0 until length) {
            record[filled++] = data[i]
            // Drop bytes from the front until what is left could be the start of a record.
            while (filled in 1..HEADER.size && !headerMatches()) {
                record.copyInto(record, 0, 1, filled)
                filled--
                skippedBytes++
            }
            if (filled == SIZE) {
                onRecord(record.copyOf())
                filled = 0
            }
        }
    }

    private fun headerMatches() = (0 until filled).all { record[it] == HEADER[it] }

    companion object {
        const val SIZE = 134
        /** Two marker bytes, then the payload length (128) as a big-endian integer. */
        val HEADER = byteArrayOf(0x28, 0x36, 0, 0, 0, 0x80.toByte())
    }
}

private const val GLASSES_HOST = "169.254.2.1"
private const val MOTION_PORT = 52998

/** Connects over the glasses' own USB network link; the phone's default route is Wi-Fi or mobile data. */
fun openMotionSocket(cm: ConnectivityManager): Socket {
    @Suppress("DEPRECATION") // A one-off list is all that is needed here.
    val link = cm.allNetworks.firstOrNull { net ->
        cm.getLinkProperties(net)?.linkAddresses.orEmpty()
            .any { it.address.hostAddress.orEmpty().startsWith("169.254.2.") }
    }
    val socket = Socket()
    try {
        link?.bindSocket(socket)
        socket.connect(InetSocketAddress(GLASSES_HOST, MOTION_PORT), 3000)
        socket.soTimeout = 2000
        return socket
    } catch (e: IOException) {
        socket.close()
        throw e
    }
}
