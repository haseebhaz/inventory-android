package com.haseeb.inventory.data

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class AppError(message: String) : Exception(message)

/**
 * Minimal Odoo 18 JSON-RPC client (/jsonrpc, service "object" / execute_kw).
 * Uses the user's API key (recommended) or password. All calls are blocking -> call from Dispatchers.IO.
 */
class OdooClient(baseUrl: String, val db: String, val login: String, private val secret: String) {
    val url = baseUrl.trim().trimEnd('/')
    var uid: Int = 0
        private set

    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .build()
    private val ids = AtomicInteger(1)

    private fun call(service: String, method: String, args: JSONArray): Any? {
        if (!url.startsWith("https://")) throw AppError("Odoo URL must start with https://")
        val body = JSONObject()
            .put("jsonrpc", "2.0").put("method", "call").put("id", ids.getAndIncrement())
            .put("params", JSONObject().put("service", service).put("method", method).put("args", args))
        val req = Request.Builder().url("$url/jsonrpc")
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        val text = try {
            http.newCall(req).execute().use { r ->
                if (!r.isSuccessful) throw AppError("Odoo server error HTTP ${r.code}")
                r.body?.string() ?: ""
            }
        } catch (e: AppError) {
            throw e
        } catch (e: Exception) {
            throw AppError("Cannot reach Odoo: ${e.message ?: e.javaClass.simpleName}. Check internet / URL.")
        }
        val res = try { JSONObject(text) } catch (e: Exception) { throw AppError("Unexpected answer from server (is the URL right?)") }
        if (res.has("error")) {
            val err = res.getJSONObject("error")
            val data = err.optJSONObject("data")
            val msg = data?.optString("message")?.takeIf { it.isNotBlank() } ?: err.optString("message", "Odoo error")
            throw AppError(msg)
        }
        return if (res.isNull("result")) null else res.get("result")
    }

    fun authenticate(): Int {
        val r = call("common", "authenticate", JSONArray().put(db).put(login).put(secret).put(JSONObject()))
        uid = (r as? Int) ?: throw AppError("Login failed: wrong database, user or API key.")
        return uid
    }

    fun execute(model: String, method: String, args: JSONArray = JSONArray(), kwargs: JSONObject = JSONObject()): Any? {
        if (uid == 0) authenticate()
        return call("object", "execute_kw",
            JSONArray().put(db).put(uid).put(secret).put(model).put(method).put(args).put(kwargs))
    }

    fun searchRead(model: String, domain: JSONArray, fields: List<String>, order: String? = null, limit: Int? = null): List<JSONObject> {
        val kw = JSONObject().put("fields", JSONArray(fields))
        order?.let { kw.put("order", it) }
        limit?.let { kw.put("limit", it) }
        val r = execute(model, "search_read", JSONArray().put(domain), kw) as? JSONArray ?: return emptyList()
        return (0 until r.length()).map { r.getJSONObject(it) }
    }

    fun read(model: String, ids: List<Int>, fields: List<String>): List<JSONObject> {
        if (ids.isEmpty()) return emptyList()
        val r = execute(model, "read", JSONArray().put(JSONArray(ids)), JSONObject().put("fields", JSONArray(fields))) as? JSONArray
            ?: return emptyList()
        return (0 until r.length()).map { r.getJSONObject(it) }
    }

    fun create(model: String, vals: JSONObject, context: JSONObject? = null): Int {
        val kw = JSONObject(); context?.let { kw.put("context", it) }
        return when (val r = execute(model, "create", JSONArray().put(vals), kw)) {
            is Int -> r
            is JSONArray -> r.getInt(0)
            else -> throw AppError("Odoo did not create the record.")
        }
    }

    fun write(model: String, ids: List<Int>, vals: JSONObject) {
        execute(model, "write", JSONArray().put(JSONArray(ids)).put(vals))
    }

    fun method(model: String, method: String, ids: List<Int>, context: JSONObject? = null): Any? {
        val kw = JSONObject(); context?.let { kw.put("context", it) }
        return execute(model, method, JSONArray().put(JSONArray(ids)), kw)
    }
}

// ----------------------------------------------------------------- JSON helpers
/** Odoo domain builder: dom(arrayOf("state","=","draft"), "|", ...) */
fun dom(vararg terms: Any): JSONArray {
    val a = JSONArray()
    for (t in terms) when (t) {
        is String -> a.put(t)
        is Array<*> -> a.put(JSONArray(t.map { if (it is List<*>) JSONArray(it) else it }))
        is JSONArray -> a.put(t)
        else -> a.put(t)
    }
    return a
}

fun JSONArray.plus(other: JSONArray): JSONArray {
    val r = JSONArray(); for (i in 0 until length()) r.put(get(i)); for (i in 0 until other.length()) r.put(other.get(i)); return r
}

/** many2one value [id, "name"] or false */
fun JSONObject.m2oId(key: String): Int? = optJSONArray(key)?.optInt(0)?.takeIf { it > 0 }
fun JSONObject.m2oName(key: String): String = optJSONArray(key)?.optString(1) ?: ""
/** char field that Odoo returns as false when empty */
fun JSONObject.str(key: String): String = if (isNull(key) || opt(key) == false) "" else optString(key, "")
fun JSONObject.intList(key: String): List<Int> = optJSONArray(key)?.let { a -> (0 until a.length()).map { a.getInt(it) } } ?: emptyList()

/** One2many command (0, 0, vals) */
fun cmdCreate(vals: JSONObject) = JSONArray().put(0).put(0).put(vals)
fun cmdDelete(id: Int) = JSONArray().put(2).put(id)
fun cmdLink(id: Int) = JSONArray().put(4).put(id)
