package com.virtualscreen.glasses

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.hardware.display.DisplayManager
import android.hardware.usb.UsbManager
import android.net.ConnectivityManager
import android.net.Network
import android.os.Bundle
import android.view.WindowInsets
import androidx.activity.ComponentActivity
import com.virtualscreen.glasses.databinding.ActivityDiagnosticsBinding
import java.io.IOException
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.net.SocketTimeoutException
import kotlin.concurrent.thread

/** Read-only check of whether this phone can reach the glasses' motion data. It never writes to the glasses. */
class DiagnosticsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val ui = ActivityDiagnosticsBinding.inflate(layoutInflater)
        setContentView(ui.root)
        ui.root.setOnApplyWindowInsetsListener { v, insets ->
            val i = insets.getInsets(
                WindowInsets.Type.systemBars() or WindowInsets.Type.ime() or WindowInsets.Type.displayCutout(),
            )
            v.setPadding(i.left, i.top, i.right, i.bottom)
            WindowInsets.CONSUMED
        }
        ui.host.setText(DEFAULT_HOST)
        ui.probe.setOnClickListener {
            val host = ui.host.text.toString().trim()
            ui.probe.isEnabled = false
            ui.report.text = "Testing…"
            thread {
                val result = try { buildReport(host) } catch (e: Exception) { "Test failed: $e" }
                runOnUiThread { ui.report.text = result; ui.probe.isEnabled = true }
            }
        }
        ui.record.setOnClickListener { startActivity(Intent(this, RecorderActivity::class.java)) }
        ui.copy.setOnClickListener {
            getSystemService(ClipboardManager::class.java)
                .setPrimaryClip(ClipData.newPlainText("Diagnostics", ui.report.text))
        }
    }

    private fun buildReport(host: String) = buildString {
        appendLine("DISPLAYS")
        getSystemService(DisplayManager::class.java).displays.forEach {
            appendLine("  ${it.displayId}: ${it.name} ${it.mode}")
        }
        appendLine("\nUSB DEVICES")
        val usb = getSystemService(UsbManager::class.java).deviceList.values
        if (usb.isEmpty()) appendLine("  none")
        usb.forEach { d ->
            appendLine("  %04x:%04x %s".format(d.vendorId, d.productId, d.productName))
            for (i in 0 until d.interfaceCount) d.getInterface(i).let {
                appendLine("    interface ${it.id}: class ${it.interfaceClass}/${it.interfaceSubclass}/${it.interfaceProtocol}")
            }
        }
        appendLine("\nNETWORK INTERFACES")
        NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().filter { it.isUp && !it.isLoopback }.forEach { n ->
            appendLine("  ${n.name}: ${n.inetAddresses.toList().joinToString { it.hostAddress.orEmpty() }}")
        }
        appendLine("\nMOTION DATA at $host:$PORT")
        appendLine("  default route: ${probe(host, null)}")
        val cm = getSystemService(ConnectivityManager::class.java)
        @Suppress("DEPRECATION") // A one-off list is all that is needed here.
        cm.allNetworks.forEach { net ->
            appendLine("  ${cm.getLinkProperties(net)?.interfaceName}: ${probe(host, net)}")
        }
    }

    private fun probe(host: String, network: Network?): String = try {
        Socket().use { s ->
            network?.bindSocket(s)
            s.connect(InetSocketAddress(host, PORT), 2000)
            s.soTimeout = 1000
            val buffer = ByteArray(8192)
            var total = 0L
            var first = ""
            val start = System.nanoTime()
            try {
                while (System.nanoTime() - start < 2_000_000_000L) {
                    val n = s.getInputStream().read(buffer)
                    if (n < 0) break
                    if (total == 0L) first = buffer.take(minOf(n, 32)).joinToString(" ") { "%02x".format(it) }
                    total += n
                }
            } catch (_: SocketTimeoutException) { }
            val seconds = (System.nanoTime() - start) / 1e9
            if (total == 0L) "connected, but no data"
            else "RECEIVING: $total bytes, about ${(total / RECORD_BYTES / seconds).toInt()} records/s\n    first bytes: $first"
        }
    } catch (e: IOException) { "no connection (${e.message})" }

    private companion object {
        const val DEFAULT_HOST = "169.254.2.1"
        const val PORT = 52998
        const val RECORD_BYTES = 134
    }
}
