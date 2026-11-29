package com.garminanalysis.app.archive

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import com.garminanalysis.app.Clock
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.util.zip.ZipInputStream

data class HistoryImportResult(
    val filesSeen: Int = 0,
    val daily: Int = 0,
    val sleep: Int = 0,
    val hrv: Int = 0,
    val activities: Int = 0,
    val warnings: List<String> = emptyList(),
) {
    val written: Int get() = daily + sleep + hrv + activities

    fun message(): String {
        if (filesSeen == 0) return "没有找到可导入的 JSON/CSV 文件。"
        if (written == 0) {
            val tip = warnings.take(2).joinToString("；")
            return if (tip.isNotBlank()) "未解析到可用数据。$tip" else "未解析到可用数据，请确认是 Garmin「导出你的数据」包。"
        }
        return "历史数据导入完成：日常 $daily · 睡眠 $sleep · HRV $hrv · 活动 $activities（扫描 $filesSeen 个文件）"
    }
}

/**
 * Garmin Connect「导出你的数据」→ Room 归档（ZIP 或解压目录）。
 * 不调用 Garmin API。
 */
object GdprImporter {
    fun importZipBytes(repo: ArchiveRepository, bytes: ByteArray): HistoryImportResult =
        importZipStream(repo, ByteArrayInputStream(bytes))

    fun importZipStream(repo: ArchiveRepository, input: InputStream): HistoryImportResult {
        val members = mutableListOf<Pair<String, ByteArray>>()
        val warnings = mutableListOf<String>()
        try {
            ZipInputStream(input).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    if (entry.isDirectory) continue
                    val path = entry.name
                    if (!isDataFile(path)) continue
                    // Cap single member at 64MB to avoid OOM on huge payloads.
                    val raw = zis.readBytes()
                    if (raw.size > 64 * 1024 * 1024) {
                        warnings.add("$path：单文件过大已跳过")
                        continue
                    }
                    members.add(path to raw)
                }
            }
        } catch (e: Exception) {
            return HistoryImportResult(warnings = listOf("无法读取 ZIP：${e.message ?: e.javaClass.simpleName}"))
        }
        return importMembers(repo, members, warnings)
    }

    fun importFromUri(context: Context, uri: Uri, tree: Boolean): HistoryImportResult {
        return if (tree) {
            importTree(context, uri)
        } else {
            val name = displayName(context, uri)
            context.contentResolver.openInputStream(uri)?.use { stream ->
                when {
                    name.endsWith(".zip", true) || looksLikeZip(context, uri) ->
                        importZipStream(repo = ArchiveRepository.get(context), input = stream)
                    isDataFile(name) -> {
                        val bytes = stream.readBytes()
                        importMembers(
                            ArchiveRepository.get(context),
                            listOf(name to bytes),
                        )
                    }
                    else -> HistoryImportResult(
                        warnings = listOf("请选择 .zip，或导出包里的 .json / .csv 文件"),
                    )
                }
            } ?: HistoryImportResult(warnings = listOf("无法打开所选文件"))
        }
    }

    fun importTree(context: Context, treeUri: Uri): HistoryImportResult {
        val members = mutableListOf<Pair<String, ByteArray>>()
        val warnings = mutableListOf<String>()
        val treeId = try {
            DocumentsContract.getTreeDocumentId(treeUri)
        } catch (e: Exception) {
            return HistoryImportResult(warnings = listOf("无法打开所选文件夹：${e.message}"))
        }

        fun walk(docId: String, prefix: String) {
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
            val resolver = context.contentResolver
            val cursor = try {
                resolver.query(
                    children,
                    arrayOf(
                        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                        DocumentsContract.Document.COLUMN_MIME_TYPE,
                    ),
                    null,
                    null,
                    null,
                )
            } catch (e: Exception) {
                warnings.add("$prefix：列出失败 ${e.message}")
                return
            } ?: return

            cursor.use { c ->
                val idIdx = c.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIdx = c.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeIdx = c.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
                while (c.moveToNext()) {
                    val childId = c.getString(idIdx) ?: continue
                    val name = c.getString(nameIdx).orEmpty()
                    val mime = c.getString(mimeIdx).orEmpty()
                    val path = if (prefix.isEmpty()) name else "$prefix/$name"
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        walk(childId, path)
                        continue
                    }
                    if (!isDataFile(name)) continue
                    val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId)
                    try {
                        val bytes = resolver.openInputStream(docUri)?.use { it.readBytes() } ?: continue
                        if (bytes.size > 64 * 1024 * 1024) {
                            warnings.add("$path：单文件过大已跳过")
                            continue
                        }
                        members.add(path to bytes)
                    } catch (e: Exception) {
                        warnings.add("$path：${e.message ?: "读取失败"}")
                    }
                }
            }
        }

        walk(treeId, "")
        return importMembers(ArchiveRepository.get(context), members, warnings)
    }

    private fun displayName(context: Context, uri: Uri): String {
        val fromPath = uri.lastPathSegment?.substringAfterLast(':')?.substringAfterLast('/').orEmpty()
        return try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                }
                ?.takeIf { it.isNotBlank() }
                ?: fromPath
        } catch (_: Exception) {
            fromPath
        }
    }

    fun importMembers(
        repo: ArchiveRepository,
        members: List<Pair<String, ByteArray>>,
        seedWarnings: List<String> = emptyList(),
    ): HistoryImportResult {
        val at = Clock.isoSh()
        var daily = 0
        var sleep = 0
        var hrv = 0
        var activities = 0
        val warnings = seedWarnings.toMutableList()
        for ((name, raw) in members) {
            try {
                when {
                    name.endsWith(".json", true) -> {
                        val text = decode(raw)
                        val node = parseJson(text) ?: continue
                        val c = ingestPayload(repo, name, node, at)
                        daily += c.daily
                        sleep += c.sleep
                        hrv += c.hrv
                        activities += c.activities
                    }
                    name.endsWith(".csv", true) -> {
                        val rows = parseCsv(decode(raw))
                        for (row in rows) {
                            val c = ingestPayload(repo, name, row, at)
                            daily += c.daily
                            sleep += c.sleep
                            hrv += c.hrv
                            activities += c.activities
                        }
                    }
                }
            } catch (e: Exception) {
                warnings.add("$name：${e.message ?: e.javaClass.simpleName}")
            }
        }
        repo.appendSyncLog(
            endpoint = "gdpr_import",
            status = "ok",
            detail = "files=${members.size} daily=$daily sleep=$sleep hrv=$hrv activities=$activities",
            at = at,
        )
        return HistoryImportResult(
            filesSeen = members.size,
            daily = daily,
            sleep = sleep,
            hrv = hrv,
            activities = activities,
            warnings = warnings.take(20),
        )
    }

    private data class Counts(val daily: Int = 0, val sleep: Int = 0, val hrv: Int = 0, val activities: Int = 0)

    private fun isDataFile(name: String): Boolean {
        val lower = name.lowercase()
        return lower.endsWith(".json") || lower.endsWith(".csv")
    }

    private fun looksLikeZip(context: Context, uri: Uri): Boolean {
        return try {
            context.contentResolver.openInputStream(uri)?.use { ins ->
                val b = ByteArray(4)
                val n = ins.read(b)
                n >= 2 && b[0] == 0x50.toByte() && b[1] == 0x4B.toByte()
            } == true
        } catch (_: Exception) {
            false
        }
    }

    private fun decode(raw: ByteArray): String {
        val bomUtf8 = raw.size >= 3 && raw[0] == 0xEF.toByte() && raw[1] == 0xBB.toByte() && raw[2] == 0xBF.toByte()
        if (bomUtf8) return raw.toString(Charsets.UTF_8).removePrefix("\uFEFF")
        return try {
            String(raw, Charsets.UTF_8)
        } catch (_: Exception) {
            String(raw, Charsets.ISO_8859_1)
        }
    }

    private fun parseJson(text: String): Any? {
        val t = text.trimStart()
        if (t.isEmpty()) return null
        return try {
            if (t.startsWith("[")) JSONArray(t) else JSONObject(t)
        } catch (_: Exception) {
            null
        }
    }

    private fun parseCsv(text: String): List<JSONObject> {
        val reader = BufferedReader(InputStreamReader(ByteArrayInputStream(text.toByteArray(Charsets.UTF_8))))
        val headerLine = reader.readLine() ?: return emptyList()
        val headers = splitCsvLine(headerLine)
        if (headers.isEmpty()) return emptyList()
        val rows = mutableListOf<JSONObject>()
        while (true) {
            val line = reader.readLine() ?: break
            if (line.isBlank()) continue
            val cols = splitCsvLine(line)
            val obj = JSONObject()
            for (i in headers.indices) {
                val key = headers[i].trim()
                if (key.isEmpty()) continue
                obj.put(key, cols.getOrNull(i)?.trim().orEmpty())
            }
            rows.add(obj)
        }
        return rows
    }

    private fun splitCsvLine(line: String): List<String> {
        val out = mutableListOf<String>()
        val cur = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                c == '"' -> {
                    if (inQuotes && i + 1 < line.length && line[i + 1] == '"') {
                        cur.append('"')
                        i++
                    } else {
                        inQuotes = !inQuotes
                    }
                }
                c == ',' && !inQuotes -> {
                    out.add(cur.toString())
                    cur.clear()
                }
                else -> cur.append(c)
            }
            i++
        }
        out.add(cur.toString())
        return out
    }

    private fun walkDicts(node: Any?): Sequence<JSONObject> = sequence {
        when (node) {
            is JSONArray -> for (i in 0 until node.length()) yieldAll(walkDicts(node.opt(i)))
            is JSONObject -> {
                yield(node)
                val keys = node.keys()
                while (keys.hasNext()) {
                    val v = node.opt(keys.next())
                    if (v is JSONObject || v is JSONArray) yieldAll(walkDicts(v))
                }
            }
        }
    }

    private fun pick(obj: JSONObject, vararg keys: String): Any? {
        val lowerMap = mutableMapOf<String, Any?>()
        val it = obj.keys()
        while (it.hasNext()) {
            val k = it.next()
            lowerMap[k.lowercase()] = obj.opt(k)
        }
        for (key in keys) {
            if (obj.has(key) && !obj.isNull(key)) {
                val v = obj.opt(key)
                if (v != null && v != "" && v != JSONObject.NULL) return v
            }
            val v = lowerMap[key.lowercase()]
            if (v != null && v != "" && v != JSONObject.NULL) return v
        }
        return null
    }

    private fun dayOf(value: Any?): String? {
        if (value == null || value == JSONObject.NULL) return null
        val text = value.toString().trim()
        if (text.length >= 10 && text[4] == '-' && text[7] == '-') return text.take(10)
        val m = Regex("""(\d{4})[/-](\d{1,2})[/-](\d{1,2})""").find(text) ?: return null
        val y = m.groupValues[1].toInt()
        val mo = m.groupValues[2].toInt()
        val d = m.groupValues[3].toInt()
        return "%04d-%02d-%02d".format(y, mo, d)
    }

    private fun num(value: Any?): Double? {
        if (value == null || value == JSONObject.NULL || value == "") return null
        return when (value) {
            is Number -> value.toDouble()
            is String -> value.trim().toDoubleOrNull()
            else -> value.toString().toDoubleOrNull()
        }
    }

    private fun ingestPayload(repo: ArchiveRepository, name: String, payload: Any, at: String): Counts {
        val lower = name.lowercase()
        var daily = 0
        var sleep = 0
        var hrv = 0
        var activities = 0

        // App / desktop bundle.json bridge.
        if (payload is JSONObject && (payload.has("days") || payload.has("activities"))) {
            repo.upsertFromBundle(payload, at = at)
            val days = payload.optJSONArray("days")?.length() ?: 0
            val acts = payload.optJSONArray("activities")?.length() ?: 0
            return Counts(daily = days, sleep = days, hrv = days, activities = acts)
        }

        for (obj in walkDicts(payload)) {
            var day = dayOf(pick(obj, "calendarDate", "date", "summaryDate", "Calendar Date", "Day"))
            if (day == null) {
                day = dayOf(pick(obj, "startTimeLocal", "startTimeGMT", "beginTimestamp", "Start Time"))
            }

            val activityId = pick(obj, "activityId", "activityUUID", "Activity ID", "activity_id", "id")
            val looksActivity = "activit" in lower || activityId != null
            if (looksActivity) {
                var duration = num(pick(obj, "duration", "durationInSeconds", "Elapsed Duration", "duration_s", "movingDuration"))
                if (duration != null && duration > 0) {
                    if (duration > 1_000_000) duration /= 1000.0
                    val sportRaw = pick(obj, "activityType", "sport", "Activity Type")
                    val sport = when (sportRaw) {
                        is JSONObject ->
                            sportRaw.optString("typeKey").ifBlank {
                                sportRaw.opt("typeId")?.toString().orEmpty()
                            }.ifBlank { null }
                        null -> null
                        else -> sportRaw.toString().ifBlank { null }
                    }
                    val id = activityId?.toString()?.ifBlank { null }
                    if (id != null) {
                        repo.upsertActivity(
                            ActivityEntity(
                                activityId = id,
                                startTime = pick(obj, "startTimeLocal", "startTimeGMT", "Start Time")?.toString(),
                                date = day,
                                sport = sport,
                                name = pick(obj, "activityName", "name", "Activity Name")?.toString(),
                                duration = duration,
                                distance = num(pick(obj, "distance", "distanceInMeters", "Distance")),
                                avgHr = num(pick(obj, "averageHR", "avgHR", "avg_hr", "Average Heart Rate")),
                                trainingLoad = num(
                                    pick(obj, "activityTrainingLoad", "training_load", "Training Load"),
                                ),
                                rawJson = obj.toString(),
                                updatedAt = at,
                            ),
                        )
                        activities++
                        continue
                    }
                }
            }

            if (day == null) continue

            val sleepHint = "sleep" in lower ||
                pick(obj, "sleepTimeSeconds", "deepSleepSeconds", "sleepScores", "sleep_score") != null
            if (sleepHint) {
                var score = num(pick(obj, "sleep_score", "Sleep Score", "overallScore"))
                val scores = obj.opt("sleepScores")
                if (score == null && scores is JSONObject) {
                    val overall = scores.opt("overall")
                    if (overall is JSONObject) score = num(overall.opt("value"))
                }
                repo.upsertSleep(
                    SleepEntity(
                        date = day,
                        sleepScore = score,
                        deepS = num(pick(obj, "deepSleepSeconds", "deep_s")),
                        lightS = num(pick(obj, "lightSleepSeconds", "light_s")),
                        remS = num(pick(obj, "remSleepSeconds", "rem_s")),
                        awakeS = num(pick(obj, "awakeSleepSeconds", "awake_s")),
                        sleepSeconds = num(
                            pick(obj, "sleepTimeSeconds", "sleep_seconds", "Total Sleep Duration", "durationInSeconds"),
                        ),
                        overnightHrv = num(pick(obj, "avgOvernightHrv", "overnight_hrv")),
                        rawJson = obj.toString(),
                        updatedAt = at,
                    ),
                )
                sleep++
            }

            val hrvHint = "hrv" in lower || "heart_rate_variability" in lower ||
                pick(obj, "lastNightAvg", "hrvValue", "weeklyAvg") != null
            if (hrvHint) {
                repo.upsertHrv(
                    HrvEntity(
                        date = day,
                        lastNightAvg = num(pick(obj, "lastNightAvg", "hrvValue", "hrv", "last_night_avg")),
                        weeklyAvg = num(pick(obj, "weeklyAvg", "weekly_avg")),
                        status = pick(obj, "status", "Status")?.toString(),
                        rawJson = obj.toString(),
                        updatedAt = at,
                    ),
                )
                hrv++
            }

            val dailyHint = "dail" in lower || "wellness" in lower || "steps" in lower ||
                "uwa" in lower || "aggregated" in lower ||
                pick(obj, "totalSteps", "restingHeartRate", "steps") != null
            if (dailyHint) {
                repo.upsertDaily(
                    DailySummaryEntity(
                        date = day,
                        steps = num(pick(obj, "totalSteps", "steps", "Steps")),
                        restingHr = num(pick(obj, "restingHeartRate", "resting_hr", "Resting Heart Rate", "rhr")),
                        stressAvg = num(pick(obj, "averageStressLevel", "overallStressLevel", "stress", "stress_avg")),
                        bodyBatteryHigh = num(pick(obj, "bodyBatteryHighestValue", "body_battery_high")),
                        bodyBatteryLow = num(pick(obj, "bodyBatteryLowestValue", "body_battery_low")),
                        bodyBattery = num(
                            pick(obj, "bodyBatteryMostRecentValue", "bodyBattery", "body_battery"),
                        ),
                        calories = num(pick(obj, "totalKilocalories", "calories", "Calories")),
                        rawJson = obj.toString(),
                        updatedAt = at,
                    ),
                )
                daily++
            }
        }
        return Counts(daily, sleep, hrv, activities)
    }
}
