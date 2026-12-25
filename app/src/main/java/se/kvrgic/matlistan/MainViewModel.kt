package se.kvrgic.matlistan

import android.app.Application
import android.content.Context
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import okhttp3.OkHttpClient
import org.json.JSONObject
import java.io.IOException

private const val TAG = "Matlistan"

data class Row(val item: Item, val isChecked: Boolean)

/**
 * Server responses are cached as received, and ticks wait in [pending] until the server has them,
 * so a shopping trip keeps working without signal.
 */
class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val http = OkHttpClient()
    private val auth = Auth(application, http)
    private val api = Api(auth, http)
    private val cache = application.getSharedPreferences("cache", Context.MODE_PRIVATE)
    private val syncLock = Mutex()
    private var blockedUntil = 0L

    var isSignedIn by mutableStateOf(auth.isSignedIn)
        private set
    var message by mutableStateOf<String?>(null)
        private set
    var lists by mutableStateOf(cached("lists", ::parseLists).orEmpty())
        private set
    var stores by mutableStateOf(cached("stores", ::parseStores).orEmpty())
        private set

    private var listId: String? = null
    private var storeId: String? = null
    private var items by mutableStateOf(emptyList<Item>())
    private var groups by mutableStateOf(emptyList<List<String>>())
    private var pending by mutableStateOf(loadPending())
    // Permanent items always report isChecked = false, so their ticks only exist on the watch.
    private var tickedPermanent by mutableStateOf(emptySet<String>())

    /** The shopping trip in progress, so that a restarted app can return to it. */
    val trip: Pair<String, String?>?
        get() = cache.getString("trip/list", null)?.let { it to cache.getString("trip/store", null) }

    val unsyncedCount: Int
        get() = pending.size

    /** Unticked items by department, followed by the ticked ones. */
    val sections: List<List<Row>>
        get() {
            val rows = items.associate { it.id to Row(it, pending[it.id] ?: (it.isChecked || it.id in tickedPermanent)) }
            val grouped = groups.flatten().toSet()
            val ungrouped = items.map { it.id }.filter { it !in grouped }
            val sections = mutableListOf<List<Row>>()
            for (group in groups + listOf(ungrouped)) {
                sections.add(group.mapNotNull { rows[it] }.filter { !it.isChecked })
            }
            sections.add(rows.values.filter { it.isChecked })
            return sections.filter { it.isNotEmpty() }
        }

    // MARK: Account

    fun signIn() = launchSafely {
        message = "Continue on your phone"
        auth.signIn()
        isSignedIn = true
        message = null
        loadLists()
    }

    // MARK: Lists and stores

    fun loadLists() = launchSafely {
        flush()
        lists = fetch("/item-lists", "lists", ::parseLists)
    }

    fun loadStores() = launchSafely {
        val fetched = fetch("/stores", "stores", ::parseStores)
        stores = fetched.sortedWith(compareByDescending<Store> { it.isFavorite }.thenByDescending { it.lastVisitedAt })
    }

    // MARK: Shopping

    fun startShopping(list: String, store: String?) {
        listId = list
        storeId = store
        items = cached("items/$list", ::parseItems).orEmpty()
        groups = if (store == null) emptyList() else cached("sorted/$list/$store", ::parseSorted).orEmpty()
        tickedPermanent = cache.getStringSet("ticked/$list", emptySet())!!.toSet()
        cache.edit().remove("etag/$list").putString("trip/list", list).putString("trip/store", store).apply()
    }

    fun leaveShopping() {
        cache.edit().remove("trip/list").remove("trip/store").apply()
        hideOngoing(getApplication())
    }

    fun finishShopping() {
        tickedPermanent = emptySet()
        cache.edit().remove("ticked/$listId").apply()
        sync()
    }

    fun toggle(row: Row) {
        val isChecked = !row.isChecked
        pending = pending + (row.item.id to isChecked)
        savePending()
        if (row.item.isPermanent) {
            tickedPermanent = if (isChecked) tickedPermanent + row.item.id else tickedPermanent - row.item.id
            cache.edit().putStringSet("ticked/$listId", tickedPermanent).apply()
        }
        launchSafely { flush() }
    }

    fun sync() = launchSafely {
        flush()
        refresh()
    }

    private suspend fun refresh() {
        syncLock.lock()
        try {
            refreshLocked()
        } finally {
            syncLock.unlock()
        }
    }

    private suspend fun refreshLocked() {
        val list = listId ?: return
        val store = storeId
        if (System.currentTimeMillis() < blockedUntil) return

        val response = api.get("/items?listId=$list", cache.getString("etag/$list", null))
        val body = response.body ?: return
        items = parseItems(body)
        cache.edit().putString("items/$list", body).apply()

        if (store != null) {
            val sorted = api.get("/item-lists/$list/sorted?storeId=$store").body!!
            groups = parseSorted(sorted)
            cache.edit().putString("sorted/$list/$store", sorted).apply()
        }
        // Saved last, so that a failed sort is fetched again on the next sync.
        cache.edit().putString("etag/$list", response.etag).apply()
    }

    private suspend fun flush() {
        syncLock.lock()
        try {
            flushLocked()
        } finally {
            syncLock.unlock()
        }
    }

    private suspend fun flushLocked() {
        for ((itemId, isChecked) in pending) {
            if (System.currentTimeMillis() < blockedUntil) return
            try {
                val updated = api.setChecked(itemId, isChecked)
                items = items.map { if (it.id == itemId) updated else it }
                cacheChecked(itemId, updated.isChecked)
            } catch (e: ApiException) {
                if (e.status != 404) throw e
                Log.i(TAG, "Item $itemId is gone, dropping its tick")
            }
            // The user may have toggled the item again while the request was in flight.
            if (pending[itemId] == isChecked) {
                pending = pending - itemId
                savePending()
            }
        }
    }

    // MARK: Helpers

    /** Keeps the cached items up to date, so that a restart without signal shows synced ticks. */
    private fun cacheChecked(itemId: String, isChecked: Boolean) {
        val body = cache.getString("items/$listId", null) ?: return
        val json = JSONObject(body)
        for (item in json.getJSONArray("items").objects()) {
            if (item.getString("id") == itemId) item.put("isChecked", isChecked)
        }
        cache.edit().putString("items/$listId", json.toString()).apply()
    }

    private fun launchSafely(block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
                message = null
            } catch (e: SignedOutException) {
                isSignedIn = false
                message = null
            } catch (e: ApiException) {
                Log.w(TAG, "Request failed", e)
                blockedUntil = System.currentTimeMillis() + e.retryAfterSeconds * 1000
                message = when (e.code) {
                    "premium_required" -> "Alacart premium required"
                    "insufficient_scope" -> "Changes not allowed. Sign in again and allow them."
                    else -> "Error: ${e.code}"
                }
                if (e.code == "insufficient_scope") signOut()
            } catch (e: IOException) {
                Log.w(TAG, "Request failed", e)
                message = if (isSignedIn) "Offline" else e.message
            }
        }
    }

    private fun signOut() {
        auth.signOut()
        isSignedIn = false
    }

    private suspend fun <T> fetch(path: String, key: String, parse: (String) -> T): T {
        val body = api.get(path).body!!
        cache.edit().putString(key, body).apply()
        return parse(body)
    }

    private fun <T> cached(key: String, parse: (String) -> T): T? = cache.getString(key, null)?.let(parse)

    private fun loadPending(): Map<String, Boolean> {
        val json = JSONObject(cache.getString("pending", "{}")!!)
        return json.keys().asSequence().associateWith { json.getBoolean(it) }
    }

    private fun savePending() {
        cache.edit().putString("pending", JSONObject(pending).toString()).apply()
    }
}
