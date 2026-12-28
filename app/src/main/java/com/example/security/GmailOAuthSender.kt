package com.example.security

import android.accounts.Account
import android.content.Context
import android.util.Base64
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.auth.api.identity.RevokeAccessRequest
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

sealed class SmtpResult {
    data object Success : SmtpResult()
    data class Failure(val reason: String) : SmtpResult()
}

sealed class GmailTokenResult {
    data class Granted(val accessToken: String) : GmailTokenResult()
    data class NeedsResolution(val result: AuthorizationResult) : GmailTokenResult()
    data class Error(val message: String) : GmailTokenResult()
}

/**
 * Handles one-tap Google Account authorization (no App Password required) via
 * Google Identity Services AuthorizationClient and dispatches alert emails with
 * JPEG attachments directly through the official Gmail REST API.
 */
object GmailOAuthSender {

    const val SCOPE_GMAIL_SEND = "https://www.googleapis.com/auth/gmail.send"
    const val SCOPE_USERINFO_EMAIL = "https://www.googleapis.com/auth/userinfo.email"
    const val SCOPE_DRIVE_FILE = "https://www.googleapis.com/auth/drive.file"

    private const val GMAIL_SEND_ENDPOINT = "https://gmail.googleapis.com/gmail/v1/users/me/messages/send"
    private const val USERINFO_ENDPOINT = "https://www.googleapis.com/oauth2/v3/userinfo"
    private const val CONNECT_TIMEOUT_MS = 12_000
    private const val READ_TIMEOUT_MS = 20_000

    val gmailScopes: List<Scope> = listOf(
        Scope(SCOPE_GMAIL_SEND),
        Scope(SCOPE_USERINFO_EMAIL)
    )

    val driveScopes: List<Scope> = listOf(
        Scope(SCOPE_DRIVE_FILE)
    )

    val requestedScopes: List<Scope> = gmailScopes + driveScopes

    fun buildAuthorizationRequest(
        scopes: List<Scope> = gmailScopes,
        accountEmail: String? = null
    ): AuthorizationRequest {
        val builder = AuthorizationRequest.builder()
            .setRequestedScopes(scopes)
        if (!accountEmail.isNullOrBlank()) {
            builder.setAccount(Account(accountEmail.trim(), "com.google"))
        }
        return builder.build()
    }

    suspend fun authorizeSilentlyOrPrompt(
        context: Context,
        scopes: List<Scope> = gmailScopes,
        accountEmail: String? = null
    ): GmailTokenResult {
        return try {
            val result = awaitTask {
                Identity.getAuthorizationClient(context)
                    .authorize(buildAuthorizationRequest(scopes = scopes, accountEmail = accountEmail))
            }
            if (result.hasResolution()) {
                GmailTokenResult.NeedsResolution(result)
            } else {
                val token = result.accessToken
                if (!token.isNullOrBlank()) {
                    GmailTokenResult.Granted(token)
                } else {
                    GmailTokenResult.Error("No access token returned by Google.")
                }
            }
        } catch (e: ApiException) {
            GmailTokenResult.Error(formatApiError(e))
        } catch (e: Exception) {
            GmailTokenResult.Error(e.localizedMessage ?: "Google authorization failed.")
        }
    }

    suspend fun fetchAuthorizedEmail(accessToken: String): String? = withContext(Dispatchers.IO) {
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(USERINFO_ENDPOINT).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("Authorization", "Bearer $accessToken")
            }
            if (conn.responseCode in 200..299) {
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                JSONObject(body).optString("email").takeIf { it.contains("@") }
            } else {
                null
            }
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    suspend fun revokeAccountAccess(context: Context, accountEmail: String) {
        if (accountEmail.isBlank()) return
        runCatching {
            val req = RevokeAccessRequest.builder()
                .setAccount(Account(accountEmail.trim(), "com.google"))
                .setScopes(requestedScopes)
                .build()
            awaitTask {
                Identity.getAuthorizationClient(context).revokeAccess(req)
            }
        }
    }

    private suspend fun clearToken(context: Context, token: String) {
        runCatching {
            val req = ClearTokenRequest.builder().setToken(token).build()
            awaitTask {
                Identity.getAuthorizationClient(context).clearToken(req)
            }
        }
    }

    suspend fun sendAlertEmail(
        context: Context,
        senderEmail: String,
        recipientEmail: String,
        subject: String,
        bodyText: String,
        attachmentFile: File?
    ): SmtpResult = withContext(Dispatchers.IO) {
        val targetRecipient = recipientEmail.trim().ifBlank { senderEmail.trim() }
        if (!targetRecipient.contains("@")) {
            return@withContext SmtpResult.Failure("No alert recipient email configured.")
        }

        val tokenResult = authorizeSilentlyOrPrompt(
            context = context,
            scopes = gmailScopes,
            accountEmail = senderEmail.takeIf { it.contains("@") }
        )
        val initialToken = when (tokenResult) {
            is GmailTokenResult.Granted -> tokenResult.accessToken
            is GmailTokenResult.NeedsResolution -> {
                return@withContext SmtpResult.Failure(
                    "Gmail permission needed. Tap Switch/Reconnect Gmail in Settings and tap Allow."
                )
            }
            is GmailTokenResult.Error -> {
                return@withContext SmtpResult.Failure(tokenResult.message)
            }
        }

        val firstAttempt = postRawGmailMessage(
            accessToken = initialToken,
            sender = senderEmail.trim(),
            recipient = targetRecipient,
            subject = subject,
            bodyText = bodyText,
            attachmentFile = attachmentFile
        )

        if (firstAttempt.httpCode == 401) {
            // Clear stale cached token and retry once silently.
            clearToken(context, initialToken)
            val retryTokenResult = authorizeSilentlyOrPrompt(
                context = context,
                scopes = gmailScopes,
                accountEmail = senderEmail.takeIf { it.contains("@") }
            )
            if (retryTokenResult is GmailTokenResult.Granted) {
                return@withContext postRawGmailMessage(
                    accessToken = retryTokenResult.accessToken,
                    sender = senderEmail.trim(),
                    recipient = targetRecipient,
                    subject = subject,
                    bodyText = bodyText,
                    attachmentFile = attachmentFile
                ).result
            }
        }

        firstAttempt.result
    }

    private data class HttpSendOutcome(val httpCode: Int, val result: SmtpResult)

    private fun postRawGmailMessage(
        accessToken: String,
        sender: String,
        recipient: String,
        subject: String,
        bodyText: String,
        attachmentFile: File?
    ): HttpSendOutcome {
        val mime = buildMimeMessage(sender, recipient, subject, bodyText, attachmentFile)
        val rawBase64Url = Base64.encodeToString(
            mime.toByteArray(Charsets.UTF_8),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )
        val payload = JSONObject().put("raw", rawBase64Url).toString()

        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(GMAIL_SEND_ENDPOINT).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("Authorization", "Bearer $accessToken")
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            }
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                writer.write(payload)
                writer.flush()
            }

            val code = conn.responseCode
            if (code in 200..299) {
                HttpSendOutcome(code, SmtpResult.Success)
            } else {
                val errBody = runCatching {
                    val stream = conn.errorStream ?: return@runCatching ""
                    BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
                }.getOrDefault("")
                val detail = extractGoogleErrorMessage(errBody)
                val friendly = when {
                    code == 401 -> "Gmail sign-in expired. Please reconnect Gmail in Settings."
                    code == 403 && detail.contains("Gmail API", ignoreCase = true) ->
                        "Enable Gmail API in Google Cloud project 'saifulwp' to send alerts."
                    code == 403 -> detail.ifBlank { "Gmail permission denied (HTTP 403)." }
                    else -> detail.ifBlank { "Gmail API error (HTTP $code)." }
                }
                HttpSendOutcome(code, SmtpResult.Failure(friendly))
            }
        } catch (e: Exception) {
            HttpSendOutcome(
                -1,
                SmtpResult.Failure(e.localizedMessage ?: "Network error contacting Gmail API.")
            )
        } finally {
            conn?.disconnect()
        }
    }

    private fun extractGoogleErrorMessage(jsonBody: String): String {
        if (jsonBody.isBlank()) return ""
        return runCatching {
            val root = JSONObject(jsonBody)
            root.optJSONObject("error")?.optString("message").orEmpty()
        }.getOrDefault("")
    }

    private fun buildMimeMessage(
        sender: String,
        recipient: String,
        subject: String,
        bodyText: String,
        attachmentFile: File?
    ): String {
        val boundary = "LockGuardGmail_${UUID.randomUUID().toString().replace("-", "")}"
        val dateFormat = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss Z", Locale.US).apply {
            timeZone = TimeZone.getDefault()
        }
        val safeSubject = subject.replace("\r", " ").replace("\n", " ")
        val sb = StringBuilder()
        if (sender.contains("@")) {
            sb.append("From: LockGuard <").append(sender).append(">\r\n")
        }
        sb.append("To: <").append(recipient).append(">\r\n")
        sb.append("Subject: ").append(safeSubject).append("\r\n")
        sb.append("Date: ").append(dateFormat.format(Date())).append("\r\n")
        sb.append("Message-ID: <").append(UUID.randomUUID()).append("@lockguard.app>\r\n")
        sb.append("MIME-Version: 1.0\r\n")
        sb.append("Content-Type: multipart/mixed; boundary=\"").append(boundary).append("\"\r\n")
        sb.append("\r\n")

        sb.append("--").append(boundary).append("\r\n")
        sb.append("Content-Type: text/plain; charset=\"UTF-8\"\r\n")
        sb.append("Content-Transfer-Encoding: 8bit\r\n")
        sb.append("\r\n")
        sb.append(bodyText.replace("\r\n", "\n").replace("\n", "\r\n")).append("\r\n")

        if (attachmentFile != null && attachmentFile.exists() && attachmentFile.length() > 0) {
            val fileName = attachmentFile.name.replace("\"", "")
            val bytes = attachmentFile.readBytes()
            val base64Mime = Base64.encodeToString(bytes, Base64.DEFAULT)
                .replace("\n", "\r\n")
                .trimEnd()
            sb.append("\r\n--").append(boundary).append("\r\n")
            sb.append("Content-Type: image/jpeg; name=\"").append(fileName).append("\"\r\n")
            sb.append("Content-Transfer-Encoding: base64\r\n")
            sb.append("Content-Disposition: attachment; filename=\"").append(fileName).append("\"\r\n")
            sb.append("\r\n")
            sb.append(base64Mime).append("\r\n")
        }

        sb.append("\r\n--").append(boundary).append("--\r\n")
        return sb.toString()
    }

    fun formatApiError(e: ApiException): String {
        return when (e.statusCode) {
            10 -> "Google OAuth setup incomplete for this APK (code 10). Add package 'com.aistudio.lockguard.kqtxmv' and its SHA-1 to project 'saifulwp'."
            12500 -> "Google sign-in failed (code 12500). Check OAuth consent screen & test user list."
            12501 -> "Google sign-in cancelled."
            7 -> "Network error. Check internet connection and try again."
            else -> e.localizedMessage ?: "Google authorization error (${e.statusCode})."
        }
    }

    private suspend fun <T> awaitTask(
        provider: () -> com.google.android.gms.tasks.Task<T>
    ): T = suspendCancellableCoroutine { cont ->
        provider()
            .addOnSuccessListener { result ->
                if (cont.isActive) cont.resume(result)
            }
            .addOnFailureListener { error ->
                if (cont.isActive) cont.resumeWithException(error)
            }
    }
}
