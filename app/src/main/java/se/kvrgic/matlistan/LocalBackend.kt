package se.kvrgic.matlistan

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

/** Lists kept on the watch, for use without an account. Answers in the same JSON as the API, so the rest of the app cannot tell the difference. */
class LocalBackend(context: Context) : Backend {
    private val prefs = context.getSharedPreferences("guest", Context.MODE_PRIVATE)
    private val data = prefs.getString("data", null)?.let(::JSONObject) ?: startData(context.getString(R.string.default_list_name))

    private fun startData(listName: String): JSONObject {
        val list = JSONObject().put("id", "1").put("name", listName).put("isDefault", true)
        return JSONObject().put("nextId", 2).put("lists", JSONArray().put(list)).put("items", JSONArray())
    }

    private val lists: List<JSONObject>
        get() = data.getJSONArray("lists").objects()

    private val items: List<JSONObject>
        get() = data.getJSONArray("items").objects()

    override suspend fun get(path: String, etag: String?): Response {
        dropOldTicks()
        val body = when {
            path == "/item-lists" -> JSONObject().put("itemLists", data.getJSONArray("lists"))
            path == "/items" -> JSONObject().put("items", data.getJSONArray("items"))
            path.startsWith("/items?listId=") -> {
                val listId = path.substringAfter("=")
                JSONObject().put("items", JSONArray(items.filter { it.getString("listId") == listId }))
            }
            // There are no stores to sort by without an account.
            else -> JSONObject().put("stores", JSONArray())
        }
        return Response(body.toString(), null)
    }

    override suspend fun setChecked(itemId: String, isChecked: Boolean) = change(itemId) {
        it.put("isChecked", isChecked).put("checkedAt", if (isChecked) Instant.now().toString() else JSONObject.NULL)
    }

    override suspend fun setText(itemId: String, text: String) = change(itemId) { it.put("text", text) }

    override suspend fun deleteItem(itemId: String) {
        keepItems(items.filter { it.getString("id") != itemId })
    }

    /** Adding what is already there unticks it, instead of listing it twice. */
    override suspend fun addItem(listId: String, text: String) {
        val existing = items.find { it.getString("listId") == listId && it.getString("text").equals(text, ignoreCase = true) }
        if (existing != null) {
            existing.put("isChecked", false).put("checkedAt", JSONObject.NULL)
            save()
            return
        }
        val item = JSONObject().put("id", newId()).put("listId", listId).put("text", text).put("isChecked", false).put("checkedAt", JSONObject.NULL).put("isPermanent", false)
        // Newest first, as the API has it.
        keepItems(listOf(item) + items)
    }

    fun createList(name: String) {
        data.getJSONArray("lists").put(JSONObject().put("id", newId()).put("name", name).put("isDefault", lists.isEmpty()))
        save()
    }

    fun deleteList(listId: String) {
        val remaining = lists.filter { it.getString("id") != listId }
        if (remaining.none { it.getBoolean("isDefault") }) remaining.firstOrNull()?.put("isDefault", true)
        data.put("lists", JSONArray(remaining))
        keepItems(items.filter { it.getString("listId") != listId })
    }

    private fun change(itemId: String, edit: (JSONObject) -> Unit): Item {
        val item = items.find { it.getString("id") == itemId } ?: throw ApiException(404, "not_found", 0)
        edit(item)
        save()
        return parseItem(item)
    }

    private fun dropOldTicks() {
        val oldest = System.currentTimeMillis() - TICK_LIFETIME_MS
        val kept = items.filter { !it.getBoolean("isChecked") || (parseCheckedAt(it) ?: 0L) > oldest }
        if (kept.size != items.size) keepItems(kept)
    }

    private fun newId(): String {
        val id = data.getInt("nextId")
        data.put("nextId", id + 1)
        return id.toString()
    }

    private fun keepItems(kept: List<JSONObject>) {
        data.put("items", JSONArray(kept))
        save()
    }

    private fun save() {
        prefs.edit().putString("data", data.toString()).apply()
    }
}
