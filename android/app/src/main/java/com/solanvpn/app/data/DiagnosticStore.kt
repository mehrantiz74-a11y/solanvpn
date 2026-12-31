package com.solanvpn.app.data

import android.content.Context
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class PendingReport(
    val id: String,
    val at: Long,
    val type: String,
    val summary: String,
    val logs: String,
    val deviceModel: String,
    val androidVersion: String,
    val appVersion: String,
    val sent: Boolean,
)

class DiagnosticStore(private val file: File) {
    constructor(context: Context) : this(File(context.filesDir, "diagnostics.json"))

    @Synchronized
    fun append(line: String) {
        val root = readRoot()
        val log = root.optString("log")
        val next = (log + "\n" + stamp() + " " + LogSanitizer.sanitize(line, 2000)).trim().takeLast(12000)
        root.put("log", next)
        write(root)
    }

    @Synchronized
    fun logText(): String = readRoot().optString("log")

    @Synchronized
    fun clearLog() {
        val root = readRoot()
        root.put("log", "")
        write(root)
    }

    @Synchronized
    fun record(
        type: String,
        summary: String,
        logs: String,
        deviceModel: String,
        androidVersion: String,
        appVersion: String,
    ): PendingReport {
        val root = readRoot()
        val events = root.optJSONArray("events") ?: JSONArray()
        val report = PendingReport(
            id = System.currentTimeMillis().toString() + "-" + events.length(),
            at = System.currentTimeMillis(),
            type = type,
            summary = LogSanitizer.sanitize(summary, 500),
            logs = LogSanitizer.sanitize(logs, 12000),
            deviceModel = deviceModel.take(128),
            androidVersion = androidVersion.take(32),
            appVersion = appVersion.take(32),
            sent = false,
        )
        events.put(toJson(report))
        while (events.length() > 20) events.remove(0)
        root.put("events", events)
        write(root)
        append("${report.type}: ${report.summary}")
        return report
    }

    @Synchronized
    fun latestCrash(): PendingReport? = reports().lastOrNull { it.type == "crash" }

    @Synchronized
    fun pending(): List<PendingReport> = reports().filter { !it.sent }

    @Synchronized
    fun markSent(ids: Set<String>) {
        val root = readRoot()
        val events = root.optJSONArray("events") ?: JSONArray()
        for (index in 0 until events.length()) {
            val row = events.getJSONObject(index)
            if (row.optString("id") in ids) row.put("sent", true)
        }
        root.put("events", events)
        write(root)
    }

    private fun reports(): List<PendingReport> {
        val events = readRoot().optJSONArray("events") ?: JSONArray()
        return (0 until events.length()).map { index ->
            val row = events.getJSONObject(index)
            PendingReport(
                id = row.optString("id"),
                at = row.optLong("at"),
                type = row.optString("type"),
                summary = row.optString("summary"),
                logs = row.optString("logs"),
                deviceModel = row.optString("device_model"),
                androidVersion = row.optString("android_version"),
                appVersion = row.optString("app_version"),
                sent = row.optBoolean("sent"),
            )
        }
    }

    private fun toJson(report: PendingReport) = JSONObject()
        .put("id", report.id)
        .put("at", report.at)
        .put("type", report.type)
        .put("summary", report.summary)
        .put("logs", report.logs)
        .put("device_model", report.deviceModel)
        .put("android_version", report.androidVersion)
        .put("app_version", report.appVersion)
        .put("sent", report.sent)

    private fun readRoot(): JSONObject {
        if (!file.exists()) return JSONObject().put("events", JSONArray()).put("log", "")
        return runCatching { JSONObject(file.readText()) }.getOrElse { JSONObject().put("events", JSONArray()).put("log", "") }
    }

    private fun write(root: JSONObject) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(root.toString())
        if (file.exists()) file.delete()
        tmp.renameTo(file)
    }

    private fun stamp(): String = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(java.util.Date())

    companion object {
        fun append(context: Context, line: String) {
            runCatching { DiagnosticStore(context).append(line) }
        }

        fun deviceModel(): String = listOf(Build.MANUFACTURER, Build.MODEL).joinToString(" ").take(120)
        fun androidVersion(): String = Build.VERSION.RELEASE ?: ""
    }
}

class ErrorReportPolicy(private val cooldownMs: Long = COOLDOWN_MS) {
    private val recent = mutableMapOf<String, Long>()

    @Synchronized
    fun shouldReport(summary: String, nowMs: Long): Boolean {
        val key = summary.trim()
        if (key.isEmpty()) return false
        val cutoff = nowMs - cooldownMs
        recent.entries.removeIf { it.value < cutoff }
        val last = recent[key]
        if (last != null && nowMs - last < cooldownMs) return false
        recent[key] = nowMs
        return true
    }

    companion object {
        const val COOLDOWN_MS = 60_000L

        fun formatConnectEvent(
            stage: String,
            phase: String,
            attemptId: Long = 0L,
            elapsedMs: Long = -1L,
            error: Throwable? = null,
            detail: String = "",
        ): String {
            val parts = ArrayList<String>(6)
            parts.add("stage=${stage.trim().ifBlank { "unknown" }}")
            parts.add("phase=${phase.trim().ifBlank { "unknown" }}")
            if (attemptId > 0L) parts.add("attempt=$attemptId")
            if (elapsedMs >= 0L) parts.add("elapsed_ms=$elapsedMs")
            if (error != null) {
                val cls = error.javaClass.simpleName.ifBlank { error.javaClass.name }
                parts.add("exc=$cls")
                val msg = error.message?.trim().orEmpty()
                if (msg.isNotEmpty()) parts.add("err=${LogSanitizer.sanitize(msg, 180)}")
            }
            if (detail.isNotBlank()) parts.add("detail=${LogSanitizer.sanitize(detail.trim(), 240)}")
            return LogSanitizer.sanitize(parts.joinToString(" "), 500)
        }

        fun buildReportLogs(
            summary: String,
            rawLogText: String,
            maxLines: Int = 50,
            maxChars: Int = 4000,
            currentEvent: String = "",
        ): String {
            val lines = rawLogText
                .lineSequence()
                .map { it.trimEnd() }
                .filter { it.isNotBlank() }
                .toMutableList()
            val cleanCurrent = LogSanitizer.sanitize(currentEvent.trim(), 500)
            if (cleanCurrent.isNotEmpty() && lines.lastOrNull()?.contains(cleanCurrent) != true) {
                lines.add("event: $cleanCurrent")
            }
            val tail = lines.takeLast(maxLines).joinToString("\n")
            val sanitized = LogSanitizer.sanitize(tail, maxChars).trim()
            return sanitized.ifBlank { LogSanitizer.sanitize(summary, maxChars) }
        }
    }
}
