package com.example.security

import android.content.Context
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

sealed class DriveUploadResult {
    data class Success(
        val fileId: String,
        val folderId: String,
        val webViewLink: String?
    ) : DriveUploadResult()

    data class Failure(val reason: String) : DriveUploadResult()
}

/**
 * Uploads intruder photos directly into the user's own Google Drive inside a
 * dedicated "LockGuard Captures" folder using the least-privilege `drive.file`
 * OAuth scope (zero access to unrelated Drive files).
 */
object GoogleDriveUploader {

    const val FOLDER_NAME = "LockGuard Captures"

    private const val DRIVE_FILES_URL = "https://www.googleapis.com/drive/v3/files"
    private const val DRIVE_UPLOAD_URL =
        "https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart&fields=id,name,webViewLink"
    private const val CONNECT_TIMEOUT_MS = 12_000
    private const val READ_TIMEOUT_MS = 25_000

    suspend fun uploadPhoto(
        context: Context,
        accountEmail: String,
        cachedFolderId: String?,
        photoFile: File,
        fileName: String = photoFile.name
    ): DriveUploadResult = withContext(Dispatchers.IO) {
        if (!photoFile.exists() || photoFile.length() == 0L) {
            return@withContext DriveUploadResult.Failure("Photo file does not exist.")
        }

        val tokenResult = GmailOAuthSender.authorizeSilentlyOrPrompt(
            context = context,
            scopes = GmailOAuthSender.driveScopes,
            accountEmail = accountEmail.takeIf { it.contains("@") }
        )
        val initialToken = when (tokenResult) {
            is GmailTokenResult.Granted -> tokenResult.accessToken
            is GmailTokenResult.NeedsResolution -> {
                return@withContext DriveUploadResult.Failure(
                    "Google Drive permission needed. Allow Drive access when prompted."
                )
            }
            is GmailTokenResult.Error -> {
                return@withContext DriveUploadResult.Failure(tokenResult.message)
            }
        }

        val firstAttempt = uploadWithToken(initialToken, cachedFolderId, photoFile, fileName)
        if (firstAttempt.httpCode == 401) {
            clearToken(context, initialToken)
            val retryToken = GmailOAuthSender.authorizeSilentlyOrPrompt(
                context = context,
                scopes = GmailOAuthSender.driveScopes,
                accountEmail = accountEmail.takeIf { it.contains("@") }
            )
            if (retryToken is GmailTokenResult.Granted) {
                return@withContext uploadWithToken(
                    retryToken.accessToken,
                    cachedFolderId,
                    photoFile,
                    fileName
                ).result
            }
        }
        firstAttempt.result
    }

    suspend fun verifyDriveAccess(
        context: Context,
        accountEmail: String,
        cachedFolderId: String?
    ): DriveUploadResult = withContext(Dispatchers.IO) {
        val tokenResult = GmailOAuthSender.authorizeSilentlyOrPrompt(
            context = context,
            scopes = GmailOAuthSender.driveScopes,
            accountEmail = accountEmail.takeIf { it.contains("@") }
        )
        val token = when (tokenResult) {
            is GmailTokenResult.Granted -> tokenResult.accessToken
            is GmailTokenResult.NeedsResolution -> {
                return@withContext DriveUploadResult.Failure(
                    "Drive permission needed. Reconnect your Google account in Settings to grant Drive access."
                )
            }
            is GmailTokenResult.Error -> {
                return@withContext DriveUploadResult.Failure(tokenResult.message)
            }
        }

        when (val folder = resolveOrCreateFolder(token, cachedFolderId)) {
            is FolderResult.Ready -> DriveUploadResult.Success(
                fileId = folder.folderId,
                folderId = folder.folderId,
                webViewLink = "https://drive.google.com/drive/folders/${folder.folderId}"
            )
            is FolderResult.Failed -> DriveUploadResult.Failure(folder.reason)
        }
    }

    private data class UploadOutcome(val httpCode: Int, val result: DriveUploadResult)

    private fun uploadWithToken(
        accessToken: String,
        cachedFolderId: String?,
        photoFile: File,
        fileName: String
    ): UploadOutcome {
        val folderResult = resolveOrCreateFolder(accessToken, cachedFolderId)
        val folderId = when (folderResult) {
            is FolderResult.Ready -> folderResult.folderId
            is FolderResult.Failed -> {
                return UploadOutcome(folderResult.httpCode, DriveUploadResult.Failure(folderResult.reason))
            }
        }

        return postMultipartPhoto(
            accessToken = accessToken,
            folderId = folderId,
            photoFile = photoFile,
            fileName = fileName
        )
    }

    private sealed class FolderResult {
        data class Ready(val folderId: String) : FolderResult()
        data class Failed(val httpCode: Int, val reason: String) : FolderResult()
    }

    private fun resolveOrCreateFolder(accessToken: String, cachedFolderId: String?): FolderResult {
        if (!cachedFolderId.isNullOrBlank()) {
            val stillExists = checkFolderExists(accessToken, cachedFolderId)
            if (stillExists == true) return FolderResult.Ready(cachedFolderId)
        }

        // Search for existing LockGuard Captures folder created by this app.
        val query = "name = '$FOLDER_NAME' and mimeType = 'application/vnd.google-apps.folder' and trashed = false"
        val encoded = URLEncoder.encode(query, "UTF-8")
        var conn: HttpURLConnection? = null
        try {
            conn = (URL("$DRIVE_FILES_URL?q=$encoded&fields=files(id,name)&pageSize=1").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("Authorization", "Bearer $accessToken")
            }
            val code = conn.responseCode
            if (code in 200..299) {
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val files = JSONObject(body).optJSONArray("files")
                if (files != null && files.length() > 0) {
                    val existingId = files.getJSONObject(0).optString("id")
                    if (existingId.isNotBlank()) return FolderResult.Ready(existingId)
                }
            } else {
                val msg = formatDriveHttpError(code, readErrorBody(conn))
                return FolderResult.Failed(code, msg)
            }
        } catch (e: Exception) {
            return FolderResult.Failed(-1, e.localizedMessage ?: "Network error contacting Google Drive.")
        } finally {
            conn?.disconnect()
        }

        // Create the folder.
        var createConn: HttpURLConnection? = null
        return try {
            val payload = JSONObject()
                .put("name", FOLDER_NAME)
                .put("mimeType", "application/vnd.google-apps.folder")
                .toString()
            createConn = (URL("$DRIVE_FILES_URL?fields=id").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("Authorization", "Bearer $accessToken")
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            }
            OutputStreamWriter(createConn.outputStream, Charsets.UTF_8).use { writer ->
                writer.write(payload)
                writer.flush()
            }
            val code = createConn.responseCode
            if (code in 200..299) {
                val body = createConn.inputStream.bufferedReader().use { it.readText() }
                val newId = JSONObject(body).optString("id")
                if (newId.isNotBlank()) FolderResult.Ready(newId)
                else FolderResult.Failed(code, "Google Drive returned empty folder ID.")
            } else {
                FolderResult.Failed(code, formatDriveHttpError(code, readErrorBody(createConn)))
            }
        } catch (e: Exception) {
            FolderResult.Failed(-1, e.localizedMessage ?: "Could not create Drive folder.")
        } finally {
            createConn?.disconnect()
        }
    }

    private fun checkFolderExists(accessToken: String, folderId: String): Boolean? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL("$DRIVE_FILES_URL/$folderId?fields=id,trashed").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("Authorization", "Bearer $accessToken")
            }
            if (conn.responseCode in 200..299) {
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                !JSONObject(body).optBoolean("trashed", false)
            } else {
                false
            }
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun postMultipartPhoto(
        accessToken: String,
        folderId: String,
        photoFile: File,
        fileName: String
    ): UploadOutcome {
        val boundary = "LockGuardDrive_${UUID.randomUUID().toString().replace("-", "")}"
        val metadata = JSONObject()
            .put("name", fileName)
            .put("parents", org.json.JSONArray().put(folderId))
            .toString()

        val bodyBytes = ByteArrayOutputStream().apply {
            write("--$boundary\r\n".toByteArray(Charsets.UTF_8))
            write("Content-Type: application/json; charset=UTF-8\r\n\r\n".toByteArray(Charsets.UTF_8))
            write(metadata.toByteArray(Charsets.UTF_8))
            write("\r\n--$boundary\r\n".toByteArray(Charsets.UTF_8))
            write("Content-Type: image/jpeg\r\n\r\n".toByteArray(Charsets.UTF_8))
            write(photoFile.readBytes())
            write("\r\n--$boundary--\r\n".toByteArray(Charsets.UTF_8))
        }.toByteArray()

        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(DRIVE_UPLOAD_URL).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                setFixedLengthStreamingMode(bodyBytes.size)
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("Authorization", "Bearer $accessToken")
                setRequestProperty("Content-Type", "multipart/related; boundary=$boundary")
            }
            conn.outputStream.use { out ->
                out.write(bodyBytes)
                out.flush()
            }
            val code = conn.responseCode
            if (code in 200..299) {
                val resp = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                val fileId = resp.optString("id")
                val link = resp.optString("webViewLink").takeIf { it.isNotBlank() }
                UploadOutcome(code, DriveUploadResult.Success(fileId, folderId, link))
            } else {
                UploadOutcome(
                    code,
                    DriveUploadResult.Failure(formatDriveHttpError(code, readErrorBody(conn)))
                )
            }
        } catch (e: Exception) {
            UploadOutcome(
                -1,
                DriveUploadResult.Failure(e.localizedMessage ?: "Network error uploading to Google Drive.")
            )
        } finally {
            conn?.disconnect()
        }
    }

    private fun readErrorBody(conn: HttpURLConnection): String {
        return runCatching {
            val stream = conn.errorStream ?: return@runCatching ""
            BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
        }.getOrDefault("")
    }

    private fun formatDriveHttpError(code: Int, rawJson: String): String {
        val message = runCatching {
            JSONObject(rawJson).optJSONObject("error")?.optString("message").orEmpty()
        }.getOrDefault("")
        return when {
            code == 401 -> "Google Drive sign-in expired. Reconnect your Google account in Settings."
            code == 403 && message.contains("Drive API", ignoreCase = true) ->
                "Enable Google Drive API in project 'saifulwp' to save captures."
            code == 403 && message.contains("insufficient", ignoreCase = true) ->
                "Drive access not granted yet. Tap Switch in Settings and allow Google Drive."
            code == 403 -> message.ifBlank { "Google Drive permission denied (HTTP 403)." }
            else -> message.ifBlank { "Google Drive error (HTTP $code)." }
        }
    }

    private suspend fun clearToken(context: Context, token: String) {
        runCatching {
            val req = ClearTokenRequest.builder().setToken(token).build()
            suspendCancellableCoroutine<Void?> { cont ->
                Identity.getAuthorizationClient(context)
                    .clearToken(req)
                    .addOnSuccessListener { if (cont.isActive) cont.resume(null) }
                    .addOnFailureListener { e -> if (cont.isActive) cont.resumeWithException(e) }
            }
        }
    }
}
