package se.kvrgic.matlistan

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

private const val API = "https://api.alacart.io/v1"

data class ItemList(val id: String, val name: String, val isDefault: Boolean)

data class Store(val id: String, val name: String, val city: String, val isFavorite: Boolean, val lastVisitedAt: String)

data class Item(val id: String, val text: String, val isChecked: Boolean, val isPermanent: Boolean)

class ApiException(val status: Int, val code: String, val retryAfterSeconds: Long) : IOException("API error $status $code")

/** A response body, or null when the server answered 304 Not Modified. */
data class Response(val body: String?, val etag: String?)

fun JSONArray.objects(): List<JSONObject> = List(length()) { getJSONObject(it) }

fun parseLists(body: String) = JSONObject(body).getJSONArray("itemLists").objects().map { ItemList(it.getString("id"), it.getString("name"), it.getBoolean("isDefault")) }

fun parseItem(json: JSONObject) = Item(json.getString("id"), json.getString("text"), json.getBoolean("isChecked"), json.getBoolean("isPermanent"))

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
        send(Request.Builder().url("$API/items").post(body.toRequestBody()))
    }

    private suspend fun patchItem(itemId: String, changes: JSONObject): Item {
        val response = send(Request.Builder().url("$API/items/$itemId").patch(changes.toRequestBody()))
        return parseItem(JSONObject(response.body!!))
    }

    private fun JSONObject.toRequestBody() = toString().toRequestBody("application/json".toMediaType())

    private suspend fun send(builder: Request.Builder): Response = withContext(Dispatchers.IO) {
        var token = auth.accessToken()
        var response = http.newCall(builder.header("Authorization", "Bearer $token").build()).execute()
        if (response.code == 401) {
            response.close()
            token = auth.accessToken(rejected = token)
            response = http.newCall(builder.header("Authorization", "Bearer $token").build()).execute()
        }

        response.use {
            if (it.code == 304) return@use Response(null, it.header("ETag"))
            val body = it.body?.string().orEmpty()
            if (!it.isSuccessful) {
                val code = runCatching { JSONObject(body).getString("code") }.getOrDefault("")
                throw ApiException(it.code, code, it.header("Retry-After")?.toLongOrNull() ?: 0)
            }
            Response(body, it.header("ETag"))
        }
    }
}
