package se.kvrgic.matlistan

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.time.Instant

private const val API = "https://api.alacart.io/v1"

data class ItemList(val id: String, val name: String, val isDefault: Boolean)

data class Store(val id: String, val name: String, val city: String, val isFavorite: Boolean, val lastVisitedAt: String)

/** The server unticks or removes a ticked item this long after [checkedAt]. */
const val TICK_LIFETIME_MS = 180 * 60_000L

data class Item(val id: String, val text: String, val isChecked: Boolean, val checkedAt: Long?, val isPermanent: Boolean)

/** A request that failed before it could reach the server, so it surely changed nothing. */
class NotSentException(cause: IOException) : IOException("Not sent", cause)

class ApiException(val status: Int, val code: String, val retryAfterSeconds: Long) : IOException("API error $status $code")

/** A response body, or null when the server answered 304 Not Modified. */
data class Response(val body: String?, val etag: String?)

fun JSONArray.objects(): List<JSONObject> = List(length()) { getJSONObject(it) }

fun parseLists(body: String) = JSONObject(body).getJSONArray("itemLists").objects().map { ItemList(it.getString("id"), it.getString("name"), it.getBoolean("isDefault")) }

fun parseCheckedAt(json: JSONObject): Long? {
    if (json.isNull("checkedAt")) return null
    // Version 3 stored a number for the lists kept on the watch.
    val value = json.getString("checkedAt")
    return value.toLongOrNull() ?: Instant.parse(value).toEpochMilli()
}

fun parseItem(json: JSONObject): Item {
    val checkedAt = parseCheckedAt(json)
    return Item(json.getString("id"), json.getString("text"), json.getBoolean("isChecked"), checkedAt, json.getBoolean("isPermanent"))
}

fun parseItems(body: String) = JSONObject(body).getJSONArray("items").objects().map(::parseItem)

fun parseCounts(body: String): Map<String, Int> {
    val unchecked = JSONObject(body).getJSONArray("items").objects().filter { !it.getBoolean("isChecked") }
    return unchecked.groupingBy { it.getString("listId") }.eachCount()
}

fun parseStore(json: JSONObject): Store {
    val city = if (json.isNull("city")) "" else json.getString("city")
    val lastVisitedAt = if (json.isNull("lastVisitedAt")) "" else json.getString("lastVisitedAt")
    return Store(json.getString("id"), json.getString("name"), city, json.getBoolean("isFavorite"), lastVisitedAt)
}

fun parseStores(body: String) = JSONObject(body).getJSONArray("stores").objects().map(::parseStore)

/** Item ids per department, in walking order. Unplaced items come last. */
fun parseSorted(body: String): List<List<String>> {
    val json = JSONObject(body)
    val groups = mutableListOf<List<String>>()
    for (department in json.getJSONArray("departments").objects()) {
        groups.add(department.getJSONArray("items").objects().map { it.getString("id") })
    }
    groups.add(json.getJSONArray("unplacedItems").objects().map { it.getString("id") })
    return groups
}

/** Where the lists live: the Alacart account, or the watch itself. */
interface Backend {
    suspend fun get(path: String, etag: String? = null): Response
    suspend fun setChecked(itemId: String, isChecked: Boolean): Item
    suspend fun setText(itemId: String, text: String): Item
    suspend fun deleteItem(itemId: String)
    suspend fun addItem(listId: String, text: String)
}

class Api(private val auth: Auth, private val http: OkHttpClient) : Backend {
    // The server says how long to wait, and every call respects that.
    private var blockedUntil = 0L

    suspend fun accountId() = JSONObject(get("/me").body!!).getString("id")

    override suspend fun get(path: String, etag: String?): Response {
        val builder = Request.Builder().url("$API$path")
        if (etag != null) builder.header("If-None-Match", etag)
        return send(builder)
    }

    override suspend fun setChecked(itemId: String, isChecked: Boolean) = patchItem(itemId, JSONObject().put("isChecked", isChecked))

    override suspend fun setText(itemId: String, text: String) = patchItem(itemId, JSONObject().put("text", text))

    override suspend fun deleteItem(itemId: String) {
        send(Request.Builder().url("$API/items/$itemId").delete())
    }

    override suspend fun addItem(listId: String, text: String) {
        val body = JSONObject().put("listId", listId).put("texts", JSONArray().put(text))
        var hasStartedSending = false
        val listener = object : EventListener() {
            override fun requestHeadersStart(call: Call) {
                hasStartedSending = true
            }
        }
        val client = http.newBuilder().eventListener(listener).build()
        try {
            // A 401 means nothing was added, so what follows it starts over.
            send(Request.Builder().url("$API/items").post(body.toRequestBody()), client, onRejected = { hasStartedSending = false })
        } catch (e: ApiException) {
            throw e
        } catch (e: IOException) {
            throw if (hasStartedSending) e else NotSentException(e)
        }
    }

    private suspend fun patchItem(itemId: String, changes: JSONObject): Item {
        val response = send(Request.Builder().url("$API/items/$itemId").patch(changes.toRequestBody()))
        return parseItem(JSONObject(response.body!!))
    }

    private fun JSONObject.toRequestBody() = toString().toRequestBody("application/json".toMediaType())

    private suspend fun send(builder: Request.Builder, client: OkHttpClient = http, onRejected: () -> Unit = {}): Response = withContext(Dispatchers.IO) {
        val wait = blockedUntil - System.currentTimeMillis()
        if (wait > 0) throw ApiException(429, "rate_limited", wait / 1000 + 1)

        var token = auth.accessToken()
        var response = client.newCall(builder.header("Authorization", "Bearer $token").build()).execute()
        if (response.code == 401) {
            response.close()
            onRejected()
            token = auth.accessToken(rejected = token)
            response = client.newCall(builder.header("Authorization", "Bearer $token").build()).execute()
        }

        response.use {
            if (it.code == 304) return@use Response(null, it.header("ETag"))
            val body = it.body?.string().orEmpty()
            if (!it.isSuccessful) {
                val code = runCatching { JSONObject(body).getString("code") }.getOrDefault("")
                val retryAfter = it.header("Retry-After")?.toLongOrNull() ?: 0
                blockedUntil = maxOf(blockedUntil, System.currentTimeMillis() + retryAfter * 1000)
                throw ApiException(it.code, code, retryAfter)
            }
            Response(body, it.header("ETag"))
        }
    }
}
