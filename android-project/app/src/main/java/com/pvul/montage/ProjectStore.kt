package com.pvul.montage

import android.content.Context
import android.net.Uri
import com.pvul.montage.editor.Cut
import com.pvul.montage.editor.EditMode
import com.pvul.montage.editor.Pause
import com.pvul.montage.editor.SubtitleCue
import com.pvul.montage.editor.SubtitleLanguage
import com.pvul.montage.editor.SceneMarker
import com.pvul.montage.editor.SpeechRegion
import org.json.JSONArray
import org.json.JSONObject

/** Local metadata storage. Source video/audio files remain in their original locations. */
internal object ProjectStore {
    private const val PREFS = "pvul_project_store"
    private const val LAST_PROJECT = "last_project"
    private const val NAMED_PROJECTS = "named_projects"
    private const val SCHEMA_VERSION = 8
    private const val MAX_NAMED_PROJECTS = 20

    fun save(context: Context, state: EditorState) {
        val video = state.videoUri ?: return clear(context)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(LAST_PROJECT, encode(state).toString()).apply()
    }

    fun load(context: Context): EditorState? {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(LAST_PROJECT, null) ?: return null
        return decode(raw)
    }

    fun saveNamed(context: Context, name: String, state: EditorState): Boolean {
        if (state.videoUri == null) return false
        val cleanName = name.trim().take(40)
        if (cleanName.isBlank()) return false
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val projects = runCatching { JSONObject(prefs.getString(NAMED_PROJECTS, "{}") ?: "{}") }
            .getOrDefault(JSONObject())
        val entry = JSONObject()
            .put("updatedAt", System.currentTimeMillis())
            .put("state", encode(state))
        projects.put(cleanName, entry)

        // Keep the most recently updated projects when the local limit is reached.
        if (projects.length() > MAX_NAMED_PROJECTS) {
            val names = (0 until projects.length()).map { projects.names().getString(it) }
            val oldest = names.minByOrNull { projects.optJSONObject(it)?.optLong("updatedAt") ?: 0L }
            if (oldest != null && oldest != cleanName) projects.remove(oldest)
        }
        prefs.edit().putString(NAMED_PROJECTS, projects.toString()).apply()
        return true
    }

    fun listNamed(context: Context): List<String> {
        val projects = readNamed(context)
        return (0 until projects.length()).map { projects.names().getString(it) }
            .sortedByDescending { projects.optJSONObject(it)?.optLong("updatedAt") ?: 0L }
    }

    fun loadNamed(context: Context, name: String): EditorState? {
        val entry = readNamed(context).optJSONObject(name) ?: return null
        val state = entry.optJSONObject("state") ?: return null
        return decode(state.toString())
    }

    fun deleteNamed(context: Context, name: String) {
        val projects = readNamed(context)
        projects.remove(name)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(NAMED_PROJECTS, projects.toString()).apply()
    }

    private fun readNamed(context: Context): JSONObject {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(NAMED_PROJECTS, "{}") ?: "{}"
        return runCatching { JSONObject(raw) }.getOrDefault(JSONObject())
    }

    private fun encode(state: EditorState): JSONObject {
        val root = JSONObject()
            .put("schemaVersion", SCHEMA_VERSION)
            .put("videoUri", state.videoUri.toString())
            .put("durationMs", state.durationMs)
            .put("mode", state.mode.name)
            .put("manualStartMs", state.manualStartMs)
            .put("manualEndMs", state.manualEndMs)
            .put("subtitleStartMs", state.subtitleStartMs)
            .put("subtitleEndMs", state.subtitleEndMs)
            .put("subtitleText", state.subtitleText)
            .put("subtitleLanguage", state.subtitleLanguage.name)
            .put("burnSubtitlesInVideo", state.burnSubtitlesInVideo)
            .put("subtitleStyle", state.subtitleStyle)
            .put("musicUri", state.musicUri?.toString())
            .put("musicVolume", state.musicVolume.toDouble())
            .put("originalVolume", state.originalVolume.toDouble())
            .put("audioFadeInMs", state.audioFadeInMs)
            .put("audioFadeOutMs", state.audioFadeOutMs)
            .put("autoDuckingEnabled", state.autoDuckingEnabled)
            .put("duckingLevel", state.duckingLevel.toDouble())
            .put("outputAspectRatio", state.outputAspectRatio)
            .put("cropToFill", state.cropToFill)
            .put("cropPositionX", state.cropPositionX.toDouble())
            .put("cropPositionY", state.cropPositionY.toDouble())
            .put("brightness", state.brightness.toDouble())
            .put("contrast", state.contrast.toDouble())
            .put("saturation", state.saturation.toDouble())
            .put("vadMinGapMs", state.vadMinGapMs)

        val cuts = JSONArray()
        state.cuts.forEach { cut ->
            cuts.put(JSONObject().put("id", cut.id).put("startMs", cut.startMs)
                .put("endMs", cut.endMs).put("enabled", cut.enabled))
        }
        root.put("cuts", cuts)

        val pauses = JSONArray()
        state.pauses.forEach { pause ->
            pauses.put(JSONObject().put("startMs", pause.startMs).put("endMs", pause.endMs))
        }
        root.put("pauses", pauses)

        val scenes = JSONArray()
        state.scenes.forEach { scene ->
            scenes.put(JSONObject().put("timeMs", scene.timeMs).put("score", scene.score.toDouble()))
        }
        root.put("scenes", scenes)

        val speech = JSONArray()
        state.speechRegions.forEach { region ->
            speech.put(JSONObject().put("startMs", region.startMs).put("endMs", region.endMs)
                .put("confidence", region.confidence.toDouble()))
        }
        root.put("speechRegions", speech)

        val cues = JSONArray()
        state.subtitleCues.forEach { cue ->
            cues.put(JSONObject().put("id", cue.id).put("startMs", cue.startMs)
                .put("endMs", cue.endMs).put("text", cue.text)
                .put("auto", cue.isAutoGenerated))
        }
        root.put("subtitleCues", cues)
        return root
    }

    private fun decode(raw: String): EditorState? = runCatching {
        val root = JSONObject(raw)
        require(root.optInt("schemaVersion") in 1..SCHEMA_VERSION)
        val cutsJson = root.optJSONArray("cuts") ?: JSONArray()
        val cuts = (0 until cutsJson.length()).map { index ->
            val item = cutsJson.getJSONObject(index)
            Cut(item.getInt("id"), item.getLong("startMs"), item.getLong("endMs"),
                item.optBoolean("enabled", true))
        }
        val pausesJson = root.optJSONArray("pauses") ?: JSONArray()
        val pauses = (0 until pausesJson.length()).map { index ->
            val item = pausesJson.getJSONObject(index)
            Pause(item.getLong("startMs"), item.getLong("endMs"))
        }
        val scenesJson = root.optJSONArray("scenes") ?: JSONArray()
        val scenes = (0 until scenesJson.length()).map { index ->
            val item = scenesJson.getJSONObject(index)
            SceneMarker(item.getLong("timeMs"), item.optDouble("score", 0.0).toFloat().coerceIn(0f, 1f))
        }
        val speechJson = root.optJSONArray("speechRegions") ?: JSONArray()
        val speechRegions = (0 until speechJson.length()).map { index ->
            val item = speechJson.getJSONObject(index)
            SpeechRegion(item.getLong("startMs"), item.getLong("endMs"),
                item.optDouble("confidence", 0.0).toFloat().coerceIn(0f, 1f))
        }
        val cuesJson = root.optJSONArray("subtitleCues") ?: JSONArray()
        val cues = (0 until cuesJson.length()).map { index ->
            val item = cuesJson.getJSONObject(index)
            SubtitleCue(item.getInt("id"), item.getLong("startMs"), item.getLong("endMs"),
                item.optString("text"), item.optBoolean("auto", false))
        }
        EditorState(
            videoUri = Uri.parse(root.getString("videoUri")),
            durationMs = root.optLong("durationMs"),
            mode = runCatching { EditMode.valueOf(root.optString("mode")) }
                .getOrDefault(EditMode.REMOVE_SILENCE),
            pauses = pauses,
            scenes = scenes,
            speechRegions = speechRegions,
            cuts = cuts,
            manualStartMs = root.optLong("manualStartMs"),
            manualEndMs = root.optLong("manualEndMs"),
            subtitleStartMs = root.optLong("subtitleStartMs"),
            subtitleEndMs = root.optLong("subtitleEndMs", 3000L),
            subtitleText = root.optString("subtitleText"),
            subtitleLanguage = runCatching {
                SubtitleLanguage.valueOf(root.optString("subtitleLanguage"))
            }.getOrDefault(SubtitleLanguage.RU),
            subtitleCues = cues,
            burnSubtitlesInVideo = root.optBoolean("burnSubtitlesInVideo", true),
            subtitleStyle = root.optString("subtitleStyle", "CLASSIC").takeIf { it in listOf("CLASSIC", "MINIMAL", "CINEMA") } ?: "CLASSIC",
            musicUri = root.optString("musicUri").takeIf { it.isNotBlank() && it != "null" }?.let(Uri::parse),
            musicVolume = root.optDouble("musicVolume", 0.20).toFloat().coerceIn(0f, 1f),
            originalVolume = root.optDouble("originalVolume", 1.0).toFloat().coerceIn(0f, 1f),
            audioFadeInMs = root.optLong("audioFadeInMs", 250L).coerceIn(0L, 2000L),
            audioFadeOutMs = root.optLong("audioFadeOutMs", 350L).coerceIn(0L, 3000L),
            autoDuckingEnabled = root.optBoolean("autoDuckingEnabled", true),
            duckingLevel = root.optDouble("duckingLevel", 0.25).toFloat().coerceIn(0.05f, 0.8f),
            outputAspectRatio = root.optString("outputAspectRatio", "ORIGINAL").takeIf { it in setOf("ORIGINAL", "9:16", "16:9", "1:1") } ?: "ORIGINAL",
            cropToFill = root.optBoolean("cropToFill", false),
            cropPositionX = root.optDouble("cropPositionX", 0.0).toFloat().coerceIn(-1f, 1f),
            cropPositionY = root.optDouble("cropPositionY", 0.0).toFloat().coerceIn(-1f, 1f),
            brightness = root.optDouble("brightness", 0.0).toFloat().coerceIn(-1f, 1f),
            contrast = root.optDouble("contrast", 0.0).toFloat().coerceIn(-1f, 1f),
            saturation = root.optDouble("saturation", 0.0).toFloat().coerceIn(-100f, 100f),
            vadMinGapMs = root.optLong("vadMinGapMs", 400L).coerceIn(200L, 2000L),
            status = "Проект загружен. Продолжайте монтаж."
        )
    }.getOrNull()

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove(LAST_PROJECT).apply()
    }
}
