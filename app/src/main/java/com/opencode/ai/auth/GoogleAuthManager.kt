package com.opencode.ai.auth

import android.content.Context
import android.util.Base64
import com.opencode.ai.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import kotlin.coroutines.coroutineContext

/** Нужно войти в Google заново (нет токена, он отозван или истёк). */
class GoogleLoginRequiredException(message: String) : IllegalStateException(message)

/** Одна реплика диалога для Gemini. */
data class GeminiTurn(val fromUser: Boolean, val text: String)

/**
 * Официальный вход через Google (OAuth 2.0, PKCE, loopback-redirect) и вызовы Gemini API
 * от имени аккаунта пользователя.
 *
 * Нужен OAuth-клиент типа «Desktop app» из твоего проекта Google Cloud с включённым
 * Generative Language API. Его Client ID / Secret задаются в gradle.properties
 * (googleOauthClientId / googleOauthClientSecret) или в переменных окружения
 * GOOGLE_OAUTH_CLIENT_ID / GOOGLE_OAUTH_CLIENT_SECRET.
 */
class GoogleAuthManager(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("google_oauth", Context.MODE_PRIVATE)

    val clientId: String get() = BuildConfig.GOOGLE_OAUTH_CLIENT_ID.trim()
    private val clientSecret: String get() = BuildConfig.GOOGLE_OAUTH_CLIENT_SECRET.trim()

    /** В этой сборке указан OAuth Client ID. */
    val isConfigured: Boolean get() = clientId.isNotBlank()

    private val hasOAuth: Boolean get() = prefs.getString("refresh_token", "").orEmpty().isNotBlank()
    private val apiKey: String get() = prefs.getString("api_key", "").orEmpty()

    /** Есть вход через Google (OAuth) или сохранён ключ Gemini API. */
    val isSignedIn: Boolean get() = hasOAuth || apiKey.isNotBlank()
    val email: String get() = if (hasOAuth) prefs.getString("email", "").orEmpty() else if (apiKey.isNotBlank()) "ключ Gemini" else ""

    /** Ключ Gemini API из Google AI Studio: вход через Google без своего OAuth-клиента. */
    fun saveApiKey(key: String) {
        prefs.edit().putString("api_key", key.trim()).apply()
    }

    fun clearApiKey() {
        prefs.edit().remove("api_key").apply()
    }

    fun signOut() {
        prefs.edit().clear().apply()
    }

    // ───────────────────────── Вход ─────────────────────────

    /**
     * Открывает страницу входа Google через [openBrowser] и ждёт возврата в локальный
     * loopback-сервер (127.0.0.1). Возвращает email аккаунта.
     */
    suspend fun signIn(openBrowser: (String) -> Unit): String = withContext(Dispatchers.IO) {
        check(isConfigured) {
            "Вход через Google не настроен в этой сборке: не указан OAuth Client ID (googleOauthClientId)."
        }
        val verifier = randomUrlSafe(64)
        val challenge = base64Url(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))
        val state = randomUrlSafe(24)

        val code: String
        val redirectUri: String
        ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 1000
            redirectUri = "http://127.0.0.1:${server.localPort}"
            val authUrl = AUTH_URL + "?" + listOf(
                "client_id" to clientId,
                "redirect_uri" to redirectUri,
                "response_type" to "code",
                "scope" to SCOPES,
                "code_challenge" to challenge,
                "code_challenge_method" to "S256",
                "state" to state,
                "access_type" to "offline",
                "prompt" to "consent"
            ).joinToString("&") { (k, v) -> "$k=${URLEncoder.encode(v, "UTF-8")}" }
            openBrowser(authUrl)

            val deadline = System.currentTimeMillis() + LOGIN_TIMEOUT_MS
            var received: String? = null
            while (received == null) {
                coroutineContext.ensureActive()
                if (System.currentTimeMillis() > deadline) {
                    throw IllegalStateException("Время ожидания входа вышло. Попробуй ещё раз.")
                }
                val socket = try {
                    server.accept()
                } catch (_: SocketTimeoutException) {
                    null
                } ?: continue
                received = handleCallback(socket, state)
            }
            code = checkNotNull(received)
        }

        val json = postForm(
            TOKEN_URL,
            buildMap {
                put("code", code)
                put("client_id", clientId)
                if (clientSecret.isNotBlank()) put("client_secret", clientSecret)
                put("redirect_uri", redirectUri)
                put("grant_type", "authorization_code")
                put("code_verifier", verifier)
            }
        )
        val refresh = json.optString("refresh_token").ifBlank { prefs.getString("refresh_token", "").orEmpty() }
        check(refresh.isNotBlank()) { "Google не вернул токен обновления. Попробуй войти ещё раз." }
        val mail = emailFromIdToken(json.optString("id_token"))
        saveTokens(json, refresh, mail)
        mail.ifBlank { "аккаунт Google" }
    }

    /** Читает запрос браузера на loopback; возвращает code, если это корректный ответ Google. */
    private fun handleCallback(socket: java.net.Socket, expectedState: String): String? {
        var result: String? = null
        var error: String? = null
        try {
            socket.soTimeout = 5000
            val requestLine = socket.getInputStream().bufferedReader().readLine().orEmpty()
            val target = requestLine.substringAfter(' ', "").substringBefore(' ')
            val query = target.substringAfter('?', "")
            val params = query.split('&').filter { it.contains('=') }.associate {
                URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('='), "UTF-8")
            }
            val isAuthResponse = params.containsKey("code") || params.containsKey("error")
            when {
                !isAuthResponse -> writeHttp(socket, 404, "Not found")
                params["state"] != expectedState -> writeHttp(socket, 400, "Неверный параметр state.")
                params.containsKey("error") -> {
                    error = params["error"]
                    writeHttp(socket, 200, "Вход отменён. Можно закрыть вкладку и вернуться в YouCode.")
                }
                else -> {
                    result = params["code"]
                    writeHttp(socket, 200, null)
                }
            }
        } catch (_: Exception) {
            // мусорное соединение — ждём следующее
        } finally {
            runCatching { socket.close() }
        }
        if (error != null) throw IllegalStateException("Вход через Google отменён ($error).")
        return result
    }

    private fun writeHttp(socket: java.net.Socket, status: Int, message: String?) {
        val pkg = appContext.packageName
        val back = "intent:#Intent;action=android.intent.action.MAIN;category=android.intent.category.LAUNCHER;package=$pkg;end"
        val body = if (message == null) {
            """<!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>YouCode</title></head>
<body style="font-family:sans-serif;background:#0A0A0B;color:#F5F5F7;text-align:center;padding:48px 24px">
<h2>Вход выполнен</h2><p>Вернись в YouCode и отправь сообщение ещё раз.</p>
<p><a href="$back" style="display:inline-block;margin-top:16px;padding:14px 28px;border-radius:28px;background:#F5F5F7;color:#0A0A0B;text-decoration:none">Открыть YouCode</a></p>
</body></html>"""
        } else {
            """<!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"></head>
<body style="font-family:sans-serif;background:#0A0A0B;color:#F5F5F7;text-align:center;padding:48px 24px"><p>$message</p></body></html>"""
        }
        val bytes = body.toByteArray(Charsets.UTF_8)
        val reason = when (status) { 200 -> "OK"; 400 -> "Bad Request"; else -> "Not Found" }
        val head = "HTTP/1.1 $status $reason\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
        socket.getOutputStream().apply {
            write(head.toByteArray(Charsets.US_ASCII))
            write(bytes)
            flush()
        }
    }

    // ───────────────────────── Токены ─────────────────────────

    private fun saveTokens(json: JSONObject, refresh: String, mail: String) {
        val expiresIn = json.optLong("expires_in", 3600L)
        val editor = prefs.edit()
            .putString("refresh_token", refresh)
            .putString("access_token", json.optString("access_token"))
            .putLong("expires_at", System.currentTimeMillis() + expiresIn * 1000L)
        if (mail.isNotBlank()) editor.putString("email", mail)
        editor.apply()
    }

    /** Действующий access-токен; при необходимости обновляет его. Блокирующий вызов. */
    @Synchronized
    fun accessToken(forceRefresh: Boolean = false): String {
        val refresh = prefs.getString("refresh_token", "").orEmpty()
        if (refresh.isBlank()) throw GoogleLoginRequiredException("Нужен вход через Google.")
        val cached = prefs.getString("access_token", "").orEmpty()
        val expiresAt = prefs.getLong("expires_at", 0L)
        if (!forceRefresh && cached.isNotBlank() && expiresAt - 60_000L > System.currentTimeMillis()) return cached

        val json = try {
            postForm(
                TOKEN_URL,
                buildMap {
                    put("client_id", clientId)
                    if (clientSecret.isNotBlank()) put("client_secret", clientSecret)
                    put("refresh_token", refresh)
                    put("grant_type", "refresh_token")
                }
            )
        } catch (e: OAuthHttpException) {
            if (e.error == "invalid_grant") {
                signOut()
                throw GoogleLoginRequiredException("Вход в Google истёк. Нужно войти заново.")
            }
            throw e
        }
        saveTokens(json, refresh, "")
        return json.optString("access_token")
    }

    private class OAuthHttpException(val error: String, message: String) : IllegalStateException(message)

    private fun postForm(url: String, params: Map<String, String>): JSONObject {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20000
            readTimeout = 30000
            doOutput = true
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            setRequestProperty("Accept", "application/json")
        }
        try {
            val body = params.entries.joinToString("&") { (k, v) -> "$k=${URLEncoder.encode(v, "UTF-8")}" }
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val raw = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (status !in 200..299) {
                val obj = runCatching { JSONObject(raw) }.getOrNull()
                val err = obj?.optString("error").orEmpty()
                val desc = obj?.optString("error_description").orEmpty()
                throw OAuthHttpException(err, "Google OAuth HTTP $status: ${desc.ifBlank { err.ifBlank { raw.take(300) } }}")
            }
            return JSONObject(raw)
        } finally {
            connection.disconnect()
        }
    }

    private fun emailFromIdToken(idToken: String): String = runCatching {
        val payload = idToken.split('.')[1]
        val json = String(Base64.decode(payload, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP), Charsets.UTF_8)
        JSONObject(json).optString("email")
    }.getOrDefault("")

    // ───────────────────────── Gemini API ─────────────────────────

    /** Список моделей Gemini, доступных аккаунту: пары (id, название). Блокирующий вызов. */
    fun listModels(): List<Pair<String, String>> {
        val json = geminiRequest("GET", "$API_BASE/models?pageSize=200", null, track = {})
        val rows = json.optJSONArray("models") ?: JSONArray()
        return buildList {
            for (i in 0 until rows.length()) {
                val m = rows.optJSONObject(i) ?: continue
                val name = m.optString("name").removePrefix("models/")
                if (!name.startsWith("gemini")) continue
                val methods = m.optJSONArray("supportedGenerationMethods") ?: continue
                val canChat = (0 until methods.length()).any { methods.optString(it) == "generateContent" }
                if (!canChat) continue
                add(name to m.optString("displayName").ifBlank { name })
            }
        }
    }

    /** Ответ модели Gemini на диалог [turns]. Блокирующий вызов; [track] получает соединение для отмены. */
    fun generate(
        model: String,
        systemInstruction: String,
        turns: List<GeminiTurn>,
        track: (HttpURLConnection) -> Unit
    ): String {
        val contents = JSONArray()
        turns.forEach { t ->
            contents.put(
                JSONObject()
                    .put("role", if (t.fromUser) "user" else "model")
                    .put("parts", JSONArray().put(JSONObject().put("text", t.text)))
            )
        }
        val body = JSONObject().put("contents", contents)
        if (systemInstruction.isNotBlank()) {
            body.put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemInstruction))))
        }
        val json = geminiRequest("POST", "$API_BASE/models/$model:generateContent", body, track)
        val parts = json.optJSONArray("candidates")?.optJSONObject(0)
            ?.optJSONObject("content")?.optJSONArray("parts") ?: JSONArray()
        val answer = (0 until parts.length()).mapNotNull { i ->
            parts.optJSONObject(i)?.takeIf { !it.optBoolean("thought", false) }?.optString("text")
        }.filter { it.isNotBlank() }.joinToString("")
        if (answer.isNotBlank()) return answer
        val block = json.optJSONObject("promptFeedback")?.optString("blockReason").orEmpty()
        throw IllegalStateException(
            if (block.isNotBlank()) "Gemini отклонил запрос ($block)." else "Gemini вернул пустой ответ."
        )
    }

    private fun geminiRequest(method: String, url: String, body: JSONObject?, track: (HttpURLConnection) -> Unit): JSONObject {
        val useKey = !hasOAuth
        var token = if (useKey) "" else accessToken()
        repeat(2) { attempt ->
            val connection = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = 20000
                readTimeout = 120000
                if (useKey) setRequestProperty("x-goog-api-key", apiKey)
                else setRequestProperty("Authorization", "Bearer $token")
                setRequestProperty("Accept", "application/json")
                if (body != null) {
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                }
            }
            try {
                track(connection)
                if (body != null) connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                val status = connection.responseCode
                val stream = if (status in 200..299) connection.inputStream else connection.errorStream
                val raw = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                if (status == 401 && attempt == 0 && !useKey) {
                    token = accessToken(forceRefresh = true)
                } else if (status !in 200..299) {
                    val detail = runCatching { JSONObject(raw).optJSONObject("error")?.optString("message") }.getOrNull()
                    throw IllegalStateException("HTTP $status: ${detail?.takeIf { it.isNotBlank() } ?: raw.take(400)}")
                } else {
                    return JSONObject(raw)
                }
            } finally {
                connection.disconnect()
            }
        }
        throw GoogleLoginRequiredException("Google не принял токен. Нужно войти заново.")
    }

    private fun randomUrlSafe(bytes: Int): String =
        base64Url(ByteArray(bytes).also { SecureRandom().nextBytes(it) })

    private fun base64Url(data: ByteArray): String =
        Base64.encodeToString(data, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)

    companion object {
        const val PROVIDER_ID = "google-oauth"
        private const val AUTH_URL = "https://accounts.google.com/o/oauth2/v2/auth"
        private const val TOKEN_URL = "https://oauth2.googleapis.com/token"
        private const val API_BASE = "https://generativelanguage.googleapis.com/v1beta"
        private const val LOGIN_TIMEOUT_MS = 5 * 60 * 1000L
        private const val SCOPES = "openid email " +
            "https://www.googleapis.com/auth/cloud-platform " +
            "https://www.googleapis.com/auth/generative-language.retriever"
    }
}
