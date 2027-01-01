package com.virtualscreen.glasses

import android.content.Context
import android.health.connect.AggregateRecordsRequest
import android.health.connect.AggregateRecordsResponse
import android.health.connect.HealthConnectException
import android.health.connect.HealthConnectManager
import android.health.connect.ReadRecordsRequestUsingFilters
import android.health.connect.ReadRecordsResponse
import android.health.connect.TimeInstantRangeFilter
import android.health.connect.datatypes.HeartRateRecord
import android.health.connect.datatypes.StepsRecord
import android.os.Build
import android.os.OutcomeReceiver
import androidx.annotation.RequiresApi
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

data class HeartRate(val bpm: Int, val at: Instant)

/** Reads today's steps and the latest heart rate from Health Connect, which is part of Android 14 and later. */
object HealthReader {
    private const val HEART = "android.permission.health.READ_HEART_RATE"
    private const val STEPS = "android.permission.health.READ_STEPS"
    val permissions = if (Build.VERSION.SDK_INT >= 34) arrayOf(HEART, STEPS) else emptyArray()

    /**
     * Watches send readings in batches, often hours late, and one record can cover hours. The search goes by when a
     * record starts, so a short period would miss new readings in a long record.
     */
    private val SEARCH = Duration.ofHours(24)

    /** Calls back on the main thread with null for anything missing or not allowed. */
    fun read(context: Context, onHeartRate: (HeartRate?) -> Unit, onSteps: (Long?) -> Unit) {
        if (Build.VERSION.SDK_INT < 34) return
        val manager = context.getSystemService(HealthConnectManager::class.java) ?: return
        fun allowed(p: String) = context.checkSelfPermission(p) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (allowed(HEART)) readHeartRate(context, manager, onHeartRate) else onHeartRate(null)
        if (allowed(STEPS)) readSteps(context, manager, onSteps) else onSteps(null)
    }

    @RequiresApi(34)
    private fun readHeartRate(context: Context, manager: HealthConnectManager, done: (HeartRate?) -> Unit) {
        val now = Instant.now()
        val request = ReadRecordsRequestUsingFilters.Builder(HeartRateRecord::class.java)
            .setTimeRangeFilter(TimeInstantRangeFilter.Builder().setStartTime(now - SEARCH).setEndTime(now).build())
            .setAscending(false)
            .setPageSize(50)
            .build()
        manager.readRecords(request, context.mainExecutor,
            object : OutcomeReceiver<ReadRecordsResponse<HeartRateRecord>, HealthConnectException> {
                override fun onResult(r: ReadRecordsResponse<HeartRateRecord>) =
                    done(r.records.flatMap { it.samples }.maxByOrNull { it.time }
                        ?.let { HeartRate(it.beatsPerMinute.toInt(), it.time) })
                override fun onError(e: HealthConnectException) = done(null)
            })
    }

    @RequiresApi(34)
    private fun readSteps(context: Context, manager: HealthConnectManager, done: (Long?) -> Unit) {
        val midnight = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant()
        val range = TimeInstantRangeFilter.Builder().setStartTime(midnight).setEndTime(Instant.now()).build()
        val request = AggregateRecordsRequest.Builder<Long>(range).addAggregationType(StepsRecord.STEPS_COUNT_TOTAL).build()
        manager.aggregate(request, context.mainExecutor,
            object : OutcomeReceiver<AggregateRecordsResponse<Long>, HealthConnectException> {
                override fun onResult(r: AggregateRecordsResponse<Long>) = done(r.get(StepsRecord.STEPS_COUNT_TOTAL))
                override fun onError(e: HealthConnectException) = done(null)
            })
    }
}
