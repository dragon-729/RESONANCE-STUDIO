package com.dragon729.resonance.data

import android.os.Handler
import android.os.Looper
import com.dragon729.resonance.BuildConfig
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

class ApiResult(val code: Int, val json: JSONObject?, val errorCode: String?, val message: String?) {
    val ok: Boolean get() = code in 200..299
    val networkError: Boolean get() = code <= 0
    fun errorText(fallback: String = "Something went wrong"): String = when {
        networkError -> "Can't reach the server. Check your connection and try again."
        !message.isNullOrBlank() -> message
        else -> fallback
    }
}

/** Minimal JSON-over-HTTPS client for the Resonance backend. Calls run off the main thread; callbacks on the main thread. */
object Api {
    private val pool = Executors.newFixedThreadPool(3)
    private val main = Handler(Looper.getMainLooper())
    private val refreshLock = Any()

    fun baseUrl(): String {
        val o = Prefs.str("api_override").trim().trimEnd('/')
        return if (o.startsWith("https://") || o.startsWith("http://")) o else BuildConfig.API_BASE_URL.trimEnd('/')
    }

    fun call(method: String, path: String, body: JSONObject? = null, auth: Boolean = true, cb: (ApiResult) -> Unit) {
        pool.execute {
            val r = callSync(method, path, body, auth)
            main.post { cb(r) }
        }
    }

    fun callSync(method: String, path: String, body: JSONObject? = null, auth: Boolean = true): ApiResult {
        var token = if (auth) Prefs.str("access_token") else ""
        var res = request(method, path, body, token)
        if (res.code == 401 && auth && Prefs.str("refresh_token").isNotEmpty()) {
            val fresh = refreshSync(token)
            if (fresh != null) res = request(method, path, body, fresh)
            else if (res.errorCode == "unauthorized") { /* keep cached account; user can sign in again */ }
        }
        return res
    }

    /** Returns the new access token, or null when refresh failed. */
    private fun refreshSync(oldToken: String): String? = synchronized(refreshLock) {
        val current = Prefs.str("access_token")
        if (current.isNotEmpty() && current != oldToken) return current   // another call already refreshed
        val rt = Prefs.str("refresh_token")
        if (rt.isEmpty()) return null
        val r = request("POST", "/v1/auth/refresh", JSONObject().put("refreshToken", rt), "")
        val s = r.json?.optJSONObject("session")
        if (r.ok && s != null) {
            Account.setSession(s.optString("accessToken"), s.optString("refreshToken", rt))
            return s.optString("accessToken")
        }
        if (r.code == 401 || r.code == 400) Account.setSession(null, null)
        return null
    }

    private fun request(method: String, path: String, body: JSONObject?, token: String): ApiResult {
        var c: HttpURLConnection? = null
        try {
            c = URL(baseUrl() + path).openConnection() as HttpURLConnection
            c.requestMethod = method
            c.connectTimeout = 20000
            c.readTimeout = 70000   // free hosting tiers can take a while to wake up
            c.setRequestProperty("Accept", "application/json")
            c.setRequestProperty("User-Agent", "ResonanceStudio/${BuildConfig.APP_VERSION}")
            if (token.isNotEmpty()) c.setRequestProperty("Authorization", "Bearer $token")
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                c.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            }
            val code = c.responseCode
            val stream = if (code >= 400) c.errorStream else c.inputStream
            val text = if (stream == null) "" else {
                val bos = ByteArrayOutputStream(); stream.use { it.copyTo(bos) }; bos.toString("UTF-8")
            }
            var json: JSONObject? = null
            if (text.isNotBlank()) try { json = JSONObject(text) } catch (_: Exception) { }
            val err = json?.optJSONObject("error")
            return ApiResult(code, json, err?.optString("code"), err?.optString("message"))
        } catch (e: Exception) {
            return ApiResult(-1, null, "network", e.message)
        } finally {
            try { c?.disconnect() } catch (_: Exception) { }
        }
    }
}

/** Account / catalog / session sync flows built on [Api]. */
object Backend {
    private fun adoptSession(r: ApiResult) {
        val s = r.json?.optJSONObject("session") ?: return
        Account.setSession(s.optString("accessToken"), s.optString("refreshToken"))
    }

    fun login(email: String, password: String, cb: (ApiResult) -> Unit) {
        Api.call("POST", "/v1/auth/login", JSONObject().put("email", email).put("password", password), false) { r ->
            if (r.ok) { adoptSession(r); refreshMe { cb(r) } } else cb(r)
        }
    }

    fun signup(email: String, password: String, name: String, cb: (ApiResult) -> Unit) {
        val b = JSONObject().put("email", email).put("password", password)
        if (name.isNotBlank()) b.put("displayName", name)
        Api.call("POST", "/v1/auth/signup", b, false) { r ->
            if (r.ok) { adoptSession(r); refreshMe { cb(r) } } else cb(r)
        }
    }

    fun logout() { Account.clear() }

    fun refreshMe(cb: ((ApiResult) -> Unit)? = null) {
        if (!Account.isLoggedIn) { cb?.invoke(ApiResult(401, null, "unauthorized", "Not signed in")); return }
        Api.call("GET", "/v1/me") { r ->
            if (r.ok && r.json != null) Account.setMe(r.json)
            else if (r.code == 401) Account.clear()
            cb?.invoke(r)
        }
    }

    fun refreshConfig(cb: ((ApiResult) -> Unit)? = null) {
        Api.call("GET", "/v1/config", null, Account.isLoggedIn) { r ->
            if (r.ok && r.json != null) AppConfig.update(r.json)
            cb?.invoke(r)
        }
    }

    fun refreshCatalog(cb: ((ApiResult) -> Unit)? = null) {
        Api.call("GET", "/v1/catalog", null, Account.isLoggedIn) { r ->
            if (r.ok && r.json != null) Catalog.update(r.json)
            cb?.invoke(r)
        }
    }

    /** Uploads sessions that were not synced yet (best effort, only when signed in). */
    fun syncSessions() {
        if (!Account.isLoggedIn) return
        val pending = UserData.sessions.items.filter { !it.synced }.take(200)
        if (pending.isEmpty()) return
        val arr = JSONArray()
        pending.forEach { s ->
            val o = JSONObject().put("id", s.id).put("startedAt", java.time.Instant.ofEpochMilli(s.startedAt).toString())
                .put("durationSec", s.durationSec).put("kind", s.kind).put("completed", s.completed)
            if (s.refId != null) o.put("refId", s.refId)
            if (s.category != null) o.put("category", s.category)
            if (s.frequencyHz > 0) o.put("frequencyHz", s.frequencyHz)
            arr.put(o)
        }
        Api.call("POST", "/v1/sessions", JSONObject().put("sessions", arr)) { r ->
            if (r.ok) { pending.forEach { it.synced = true }; UserData.sessions.save() }
        }
    }

    fun backup(cb: (ApiResult) -> Unit) = Api.call("PUT", "/v1/me/data", UserData.backupJson(), true, cb)

    fun restore(cb: (ApiResult) -> Unit) = Api.call("GET", "/v1/me/data") { r ->
        if (r.ok && r.json != null) UserData.restoreJson(r.json)
        cb(r)
    }
}
