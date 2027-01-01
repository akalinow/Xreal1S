package com.virtualscreen.glasses

import android.media.AudioManager
import android.media.ToneGenerator
import android.net.ConnectivityManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.WindowInsets
import android.view.WindowManager
import androidx.activity.ComponentActivity
import com.virtualscreen.glasses.databinding.ActivityRecorderBinding
import java.io.File
import java.io.IOException
import java.net.Socket
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/** Guides the user through set head movements while saving the raw motion stream and when each step happened. */
class RecorderActivity : ComponentActivity() {
    private class Step(val id: String, val text: Int, val seconds: Int)

    private val steps = listOf(
        Step("still_start", R.string.step_still, 6),
        Step("turn_left", R.string.step_left, 6),
        Step("turn_right", R.string.step_right, 6),
        Step("look_up", R.string.step_up, 6),
        Step("look_down", R.string.step_down, 6),
        Step("tilt_left", R.string.step_tilt_left, 6),
        Step("tilt_right", R.string.step_tilt_right, 6),
        Step("still_end", R.string.step_still, 5),
    )

    /** One recording attempt. The reader thread writes the data; everything else runs on the main thread. */
    private class Session(val data: File, val stepFile: File) {
        @Volatile var socket: Socket? = null
        @Volatile var stopping = false
        @Volatile var bytes = 0L
        @Volatile var records = 0L
        @Volatile var skipped = 0L
        val marks = StringBuilder("step,start_byte,end_byte\n")
    }

    private lateinit var ui: ActivityRecorderBinding
    private val main = Handler(Looper.getMainLooper())
    private val tone by lazy { ToneGenerator(AudioManager.STREAM_MUSIC, 70) }
    private var session: Session? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = ActivityRecorderBinding.inflate(layoutInflater)
        setContentView(ui.root)
        ui.root.setOnApplyWindowInsetsListener { v, insets ->
            val i = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            v.setPadding(i.left, i.top, i.right, i.bottom)
            WindowInsets.CONSUMED
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        ui.start.setOnClickListener { if (session == null) start() else fail(getString(R.string.rec_cancelled)) }
        say(getString(R.string.rec_intro))
    }

    override fun onStart() {
        super.onStart()
        MainActivity.showMessage(ui.message.text.toString())
    }

    private fun say(message: String) {
        ui.message.text = message
        MainActivity.showMessage(message)
    }

    private fun start() {
        val name = "motion-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val dir = getExternalFilesDir(null) ?: filesDir
        val s = Session(File(dir, "$name.bin"), File(dir, "$name.csv"))
        session = s
        ui.start.setText(R.string.rec_cancel)
        say(getString(R.string.rec_connecting))
        thread { read(s) }
    }

    private fun read(s: Session) {
        try {
            openMotionSocket(getSystemService(ConnectivityManager::class.java)).use { socket ->
                s.socket = socket
                val splitter = RecordSplitter { s.records++ }
                val buffer = ByteArray(8192)
                s.data.outputStream().buffered().use { out ->
                    while (!s.stopping) {
                        val n = socket.getInputStream().read(buffer)
                        if (n < 0) throw IOException("the glasses closed the connection")
                        val first = s.bytes == 0L
                        out.write(buffer, 0, n)
                        splitter.feed(buffer, n)
                        s.bytes += n
                        s.skipped = splitter.skippedBytes
                        if (first) main.post { if (session === s) prepare(s, 0) }
                    }
                }
            }
            main.post { if (session === s) finished(s) }
        } catch (e: IOException) {
            main.post { if (session === s) fail(getString(R.string.rec_failed, e.message)) }
        } finally {
            // A cancelled or failed recording is incomplete, so it is not kept.
            if (!s.stopping) s.data.delete()
        }
    }

    private fun prepare(s: Session, index: Int) {
        val step = steps.getOrNull(index)
        if (step == null) { s.stopping = true; return }
        for (left in PREPARE_SECONDS downTo 1) {
            main.postDelayed({
                say(getString(R.string.rec_next, index + 1, steps.size, getString(step.text), left))
            }, (PREPARE_SECONDS - left) * 1000L)
        }
        main.postDelayed({ run(s, index, step) }, PREPARE_SECONDS * 1000L)
    }

    private fun run(s: Session, index: Int, step: Step) {
        tone.startTone(ToneGenerator.TONE_PROP_BEEP, 150)
        say(getString(R.string.rec_now, getString(step.text)))
        val from = s.bytes
        main.postDelayed({
            s.marks.append("${step.id},$from,${s.bytes}\n")
            prepare(s, index + 1)
        }, step.seconds * 1000L)
    }

    private fun finished(s: Session) {
        try {
            s.stepFile.writeText(s.marks.toString())
        } catch (e: IOException) {
            fail(getString(R.string.rec_failed, e.message))
            return
        }
        reset()
        tone.startTone(ToneGenerator.TONE_PROP_ACK, 300)
        say(getString(R.string.rec_done, s.records, s.skipped, s.data.name))
    }

    private fun fail(message: String) {
        val s = session
        reset()
        // Closing the socket ends the reader thread, which then deletes its file.
        thread { try { s?.socket?.close() } catch (_: IOException) { } }
        say(message)
    }

    private fun reset() {
        main.removeCallbacksAndMessages(null)
        session = null
        ui.start.setText(R.string.rec_start)
    }

    override fun onStop() {
        if (session != null) fail(getString(R.string.rec_cancelled))
        MainActivity.showMessage(null)
        super.onStop()
    }

    override fun onDestroy() {
        tone.release()
        super.onDestroy()
    }

    private companion object { const val PREPARE_SECONDS = 3 }
}
