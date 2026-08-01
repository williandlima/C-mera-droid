package com.willian.securitycam

import android.content.ContentResolver
import android.content.ContentUris
import android.provider.MediaStore
import android.util.Log
import java.util.concurrent.TimeUnit

/**
 * Evita que os clipes gravados por detecção de movimento cresçam para sempre em
 * Filmes/SecurityCam num celular que fica ligado sem supervisão por meses.
 * Aplica dois limites independentes (idade e quantidade) porque um sozinho não
 * cobre os dois extremos: muito movimento enche o armazenamento antes do prazo
 * de idade vencer; pouco movimento deixaria clipes antigos parados para sempre.
 */
class ClipRetentionManager(private val contentResolver: ContentResolver) {

    companion object {
        private const val TAG = "ClipRetentionManager"
        private const val RELATIVE_PATH_PREFIX = "Movies/SecurityCam%"
    }

    private data class ClipInfo(val id: Long, val dateAddedSeconds: Long)

    fun enforceRetention(maxAgeDays: Int = 14, maxClipCount: Int = 200) {
        try {
            val clips = queryClips()
            val cutoffSeconds = TimeUnit.DAYS.toSeconds(maxAgeDays.toLong())
            val nowSeconds = TimeUnit.MILLISECONDS.toSeconds(System.currentTimeMillis())

            val (tooOld, recentEnough) = clips.partition {
                nowSeconds - it.dateAddedSeconds > cutoffSeconds
            }
            tooOld.forEach { deleteClip(it.id) }

            val survivors = recentEnough.sortedByDescending { it.dateAddedSeconds }
            if (survivors.size > maxClipCount) {
                survivors.drop(maxClipCount).forEach { deleteClip(it.id) }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Falha ao aplicar retenção de clipes", e)
        }
    }

    private fun queryClips(): List<ClipInfo> {
        val projection = arrayOf(MediaStore.Video.Media._ID, MediaStore.Video.Media.DATE_ADDED)
        val selection = "${MediaStore.Video.Media.RELATIVE_PATH} LIKE ?"
        val selectionArgs = arrayOf(RELATIVE_PATH_PREFIX)

        val clips = mutableListOf<ClipInfo>()
        contentResolver.query(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            projection,
            selection,
            selectionArgs,
            null
        )?.use { cursor ->
            val idColumn = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
            val dateColumn = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_ADDED)
            while (cursor.moveToNext()) {
                clips.add(ClipInfo(cursor.getLong(idColumn), cursor.getLong(dateColumn)))
            }
        }
        return clips
    }

    private fun deleteClip(id: Long) {
        try {
            val uri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id)
            contentResolver.delete(uri, null, null)
        } catch (e: Exception) {
            Log.e(TAG, "Falha ao apagar clipe $id", e)
        }
    }
}
