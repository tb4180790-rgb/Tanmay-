package com.example.data

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.core.content.FileProvider
import com.example.data.local.CreationDao
import com.example.data.local.CreationEntity
import com.example.model.AspectRatioOption
import com.example.model.CreationItem
import com.example.model.CreationType
import com.example.model.MotionType
import com.example.model.ScenePlan
import com.example.model.VisualStylePreset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream

private const val TAG = "CreationsRepository"

/**
 * Manages Room local history metadata, app-private media files, zero-permission
 * MediaStore Gallery exports, and FileProvider sharing intents.
 */
class CreationsRepository(
    private val context: Context,
    private val dao: CreationDao
) {
    val creationsDir: File = File(context.filesDir, "creations").apply { mkdirs() }

    fun observeCreations(): Flow<List<CreationItem>> =
        dao.observeAll().map { entities ->
            entities.map { it.toDomain() }
        }

    suspend fun insertCreation(item: CreationItem): CreationItem {
        val id = dao.insert(item.toEntity())
        return item.copy(id = id)
    }

    suspend fun updateCreation(item: CreationItem) {
        dao.update(item.toEntity())
    }

    suspend fun deleteCreation(item: CreationItem) = withContext(Dispatchers.IO) {
        dao.deleteById(item.id)
        runCatching { File(item.mediaPath).takeIf { it.exists() }?.delete() }
        if (item.thumbnailPath != item.mediaPath) {
            runCatching { File(item.thumbnailPath).takeIf { it.exists() }?.delete() }
        }
        item.scenes.forEach { scene ->
            scene.bitmapPath?.let { path ->
                runCatching { File(path).takeIf { it.exists() }?.delete() }
            }
        }
    }

    fun newMediaFile(prefix: String, extension: String): File {
        creationsDir.mkdirs()
        return File(creationsDir, "${prefix}_${System.currentTimeMillis()}.$extension")
    }

    data class SaveResult(val success: Boolean, val message: String)

    suspend fun saveToGallery(item: CreationItem): SaveResult = withContext(Dispatchers.IO) {
        val sourceFile = File(item.mediaPath)
        if (!sourceFile.exists() || sourceFile.length() == 0L) {
            return@withContext SaveResult(false, "Media file is missing or empty.")
        }

        val isVideo = item.type == CreationType.VIDEO
        val mimeType = if (isVideo) "video/mp4" else "image/png"
        val ext = if (isVideo) "mp4" else "png"
        val nowMs = System.currentTimeMillis()
        val displayName = "FreeVidAI_${nowMs}_${item.id}.$ext"
        val resolver = context.contentResolver

        val collectionUri = if (isVideo) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            } else {
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            }
        } else {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            } else {
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            }
        }

        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.DATE_ADDED, nowMs / 1000L)
            put(MediaStore.MediaColumns.DATE_MODIFIED, nowMs / 1000L)
            if (isVideo) {
                item.durationSeconds?.let { durSec ->
                    put(MediaStore.Video.Media.DURATION, durSec * 1000L)
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val baseDir = if (isVideo) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES
                put(MediaStore.MediaColumns.RELATIVE_PATH, "$baseDir/FreeVidAI")
                put(MediaStore.MediaColumns.DATE_TAKEN, nowMs)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            } else {
                put(MediaStore.MediaColumns.SIZE, sourceFile.length())
            }
        }

        var insertedUri: Uri? = null
        return@withContext try {
            insertedUri = resolver.insert(collectionUri, values)
                ?: return@withContext SaveResult(false, "Gallery storage refused the file.")
            val outputStream = resolver.openOutputStream(insertedUri, "w")
                ?: resolver.openOutputStream(insertedUri)
                ?: return@withContext SaveResult(false, "Could not open Gallery output stream.")

            outputStream.use { out ->
                FileInputStream(sourceFile).use { input ->
                    input.copyTo(out)
                }
                out.flush()
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                runCatching {
                    val readyValues = ContentValues().apply {
                        put(MediaStore.MediaColumns.IS_PENDING, 0)
                    }
                    resolver.update(insertedUri, readyValues, null, null)
                }
            }
            val folderName = if (isVideo) "Movies/FreeVidAI" else "Pictures/FreeVidAI"
            SaveResult(true, "Saved to Gallery ($folderName)!")
        } catch (e: SecurityException) {
            Log.e(TAG, "Storage permission denied when saving to Gallery", e)
            insertedUri?.let { runCatching { resolver.delete(it, null, null) } }
            SaveResult(false, "Storage permission required to save to Gallery.")
        } catch (e: Exception) {
            Log.e(TAG, "Failed saving media to Gallery", e)
            insertedUri?.let { runCatching { resolver.delete(it, null, null) } }
            SaveResult(false, "Could not save to Gallery: ${e.localizedMessage ?: "storage error"}")
        }
    }

    fun buildShareIntent(item: CreationItem): Intent? {
        val file = File(item.mediaPath)
        if (!file.exists()) return null
        return try {
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file
            )
            val mimeType = if (item.type == CreationType.VIDEO) "video/mp4" else "image/png"
            Intent(Intent.ACTION_SEND).apply {
                type = mimeType
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_TEXT, "Created with FreeVid AI: ${item.prompt.take(120)}")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to create share intent", e)
            null
        }
    }

    private fun CreationEntity.toDomain(): CreationItem = CreationItem(
        id = id,
        type = CreationType.fromRaw(type),
        prompt = prompt,
        enhancedPrompt = enhancedPrompt,
        stylePreset = VisualStylePreset.fromId(stylePreset),
        aspectRatio = AspectRatioOption.fromId(aspectRatio),
        durationSeconds = durationSeconds,
        seed = seed,
        mediaPath = mediaPath,
        thumbnailPath = thumbnailPath,
        hasAudio = hasAudio,
        hasCaptions = hasCaptions,
        scenes = decodeScenes(scenesJson),
        usedFallbackStoryboard = usedFallbackStoryboard,
        createdAt = createdAt
    )

    private fun CreationItem.toEntity(): CreationEntity = CreationEntity(
        id = id,
        type = type.raw,
        prompt = prompt,
        enhancedPrompt = enhancedPrompt,
        stylePreset = stylePreset.id,
        aspectRatio = aspectRatio.id,
        durationSeconds = durationSeconds,
        seed = seed,
        mediaPath = mediaPath,
        thumbnailPath = thumbnailPath,
        hasAudio = hasAudio,
        hasCaptions = hasCaptions,
        scenesJson = encodeScenes(scenes),
        usedFallbackStoryboard = usedFallbackStoryboard,
        createdAt = createdAt
    )

    private fun encodeScenes(scenes: List<ScenePlan>): String {
        val arr = JSONArray()
        scenes.forEach { scene ->
            arr.put(
                JSONObject().apply {
                    put("index", scene.index)
                    put("title", scene.title)
                    put("visualPrompt", scene.visualPrompt)
                    put("caption", scene.caption)
                    put("motionType", scene.motionType.name)
                    put("seed", scene.seed)
                    put("bitmapPath", scene.bitmapPath ?: "")
                    put("isFallbackFrame", scene.isFallbackFrame)
                }
            )
        }
        return arr.toString()
    }

    private fun decodeScenes(json: String): List<ScenePlan> {
        if (json.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(json)
            (0 until arr.length()).mapNotNull { idx ->
                val obj = arr.optJSONObject(idx) ?: return@mapNotNull null
                val path = obj.optString("bitmapPath", "").takeIf { it.isNotBlank() }
                ScenePlan(
                    index = obj.optInt("index", idx),
                    title = obj.optString("title", "Scene ${idx + 1}"),
                    visualPrompt = obj.optString("visualPrompt", ""),
                    caption = obj.optString("caption", ""),
                    motionType = MotionType.fromName(obj.optString("motionType", "")),
                    seed = obj.optInt("seed", 1001 + idx),
                    bitmapPath = path,
                    isFallbackFrame = obj.optBoolean("isFallbackFrame", false)
                )
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed decoding scenes JSON", e)
            emptyList()
        }
    }
}
