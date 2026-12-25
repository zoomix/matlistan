package se.kvrgic.matlistan

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.ConnectException
import java.net.UnknownHostException

private const val TAG = "Matlistan"

data class Row(val item: Item, val isChecked: Boolean, val isSynced: Boolean)

/**
 * Server responses are cached as received, and ticks wait in [pending] until the server has them,
 * so a shopping trip keeps working without signal.
 */
class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val http = OkHttpClient()
    private val auth = Auth(application, http)
    private val api = Api(auth, http)
    private val local by lazy { LocalBackend(application) }
    private val settings = application.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** Lists live on the watch only, without an account. */
    var isGuest by mutableStateOf(settings.getBoolean("guest", false))
        private set
    private val backend: Backend
        get() = if (isGuest) local else api

    // Separate, so that nothing from the account shows up in guest mode, or the other way round.
    private val cache: SharedPreferences
        get() = getApplication<Application>().getSharedPreferences(if (isGuest) "guest-cache" else "cache", Context.MODE_PRIVATE)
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

    var favouriteId by mutableStateOf(cache.getString("favourite", null))
        private set

    /** Unchecked items per list id. */
    var counts by mutableStateOf(cached("counts", ::parseCounts).orEmpty())
        private set

    private var listId: String? = null
    private var storeId: String? = null
    private var items by mutableStateOf(emptyList<Item>())
    private var groups by mutableStateOf(emptyList<List<String>>())
    private var pending by mutableStateOf(loadPending())
    // Permanent items always report isChecked = false, so their ticks only exist on the watch.
    private var tickedPermanent by mutableStateOf(emptySet<String>())
    private var pendingAdds by mutableStateOf(loadPendingAdds())

    /** The list that quick add goes to. The account's default list until the user picks one. */
    val favourite: ItemList?
        get() = lists.find { it.id == favouriteId } ?: lists.find { it.isDefault }

    /** The shopping trip in progress, so that a restarted app can return to it. */
    val trip: Pair<String, String?>?
        get() = cache.getString("trip/list", null)?.let { it to cache.getString("trip/store", null) }

    /** Freshly toggled items, with whether they were ticked before. They stay where they are until [settle]. */
    private var held by mutableStateOf(emptyMap<String, Boolean>())
    var toggleCount by mutableStateOf(0)
        private set
    val isHolding: Boolean
        get() = held.isNotEmpty()

    /** The open list's items as last fetched, with unsynced ticks applied. */
    val rows: List<Row>
        get() = items.map { Row(it, pending[it.id] ?: (it.isChecked || it.id in tickedPermanent), it.id !in pending) }

    /** Unticked items by department, followed by the ticked ones. Held items keep their old place. */
    val sections: List<List<Row>>
        get() {
            val rows = this.rows.associateBy { it.item.id }
            val grouped = groups.flatten().toSet()
            val ungrouped = items.map { it.id }.filter { it !in grouped }
            val sections = mutableListOf<List<Row>>()
            val isPlacedAsTicked = { row: Row -> held[row.item.id] ?: row.isChecked }
            for (group in groups + listOf(ungrouped)) {
                sections.add(group.mapNotNull { rows[it] }.filter { !isPlacedAsTicked(it) })
            }
            sections.add(rows.values.filter { isPlacedAsTicked(it) })
            return sections.filter { it.isNotEmpty() }
        }

    // MARK: Account

    fun signIn() = launchSafely {
        message = text(R.string.continue_on_phone)
        auth.signIn()
        isSignedIn = true
        message = null
        loadLists()
    }

    fun useWithoutAccount() {
        switchMode(toGuest = true)
        loadLists()
    }

    /** Back to the sign in screen. The lists on the watch are kept. */
    fun leaveGuest() = switchMode(toGuest = false)

    private fun switchMode(toGuest: Boolean) {
        settings.edit().putBoolean("guest", toGuest).apply()
        isGuest = toGuest
        message = null
        lists = cached("lists", ::parseLists).orEmpty()
        stores = cached("stores", ::parseStores).orEmpty()
        counts = cached("counts", ::parseCounts).orEmpty()
        favouriteId = cache.getString("favourite", null)
        pending = loadPending()
        pendingAdds = loadPendingAdds()
        listId = null
        items = emptyList()
        held = emptyMap()
    }

    // MARK: Lists and stores

    fun createList(name: String) {
        if (name.isBlank()) return
        local.createList(name.trim())
        loadLists()
    }

    fun deleteList(list: String) {
        local.deleteList(list)
        loadLists()
    }

    fun loadLists() = launchSafely {
        flush()
        lists = fetch("/item-lists", "lists", ::parseLists)
        counts = fetch("/items", "counts", ::parseCounts)
    }

    fun loadStores() = launchSafely {
        val fetched = fetch("/stores", "stores", ::parseStores)
        stores = fetched.sortedWith(compareByDescending<Store> { it.isFavorite }.thenByDescending { it.lastVisitedAt })
    }

    fun setFavourite(list: String) {
        favouriteId = list
        cache.edit().putString("favourite", list).apply()
    }

    // MARK: Items

    fun openList(list: String) {
        listId = list
        storeId = null
        items = cached("items/$list", ::parseItems).orEmpty()
        groups = emptyList()
        tickedPermanent = cache.getStringSet("ticked/$list", emptySet())!!.toSet()
        cache.edit().remove("etag/$list").apply()
    }

    fun addItem(list: String, text: String) {
        pendingAdds = pendingAdds + (list to text)
        savePendingAdds()
        launchSafely {
            flush()
            refresh()
        }
    }

    fun rename(itemId: String, text: String, onSaved: () -> Unit) = launchSafely {
        val updated = backend.setText(itemId, text)
        items = items.map { if (it.id == itemId) updated else it }
        onSaved()
        // Drops the ETag, as the cached response still has the old text.
        cache.edit().remove("etag/$listId").apply()
        refresh()
    }

    fun delete(itemId: String, onDeleted: () -> Unit) = launchSafely {
        try {
            backend.deleteItem(itemId)
        } catch (e: ApiException) {
            if (e.status != 404) throw e
        }
        items = items.filter { it.id != itemId }
        pending = pending - itemId
        savePending()
        onDeleted()
        cache.edit().remove("etag/$listId").apply()
        refresh()
    }

    // MARK: Shopping

    fun startShopping(list: String, store: String?) {
        openList(list)
        held = emptyMap()
        storeId = store
        // A restarted app resumes the trip, so the clock keeps running.
        if (trip?.first != list) cache.edit().putLong("trip/started", System.currentTimeMillis()).apply()
        groups = if (store == null) emptyList() else cached("sorted/$list/$store", ::parseSorted).orEmpty()
        cache.edit().putString("trip/list", list).putString("trip/store", store).apply()
    }

    fun leaveShopping() {
        cache.edit().remove("trip/list").remove("trip/store").apply()
        hideOngoing(getApplication())
    }

    val tripMinutes: Long
        get() = (System.currentTimeMillis() - cache.getLong("trip/started", System.currentTimeMillis())) / 60_000

    fun finishShopping() {
        tickedPermanent = emptySet()
        cache.edit().remove("ticked/$listId").apply()
        sync()
    }

    fun toggle(row: Row) {
        val isChecked = !row.isChecked
        if (row.item.id !in held) held = held + (row.item.id to row.isChecked)
        toggleCount++
        pending = pending + (row.item.id to isChecked)
        savePending()
        if (row.item.isPermanent) {
            tickedPermanent = if (isChecked) tickedPermanent + row.item.id else tickedPermanent - row.item.id
            cache.edit().putStringSet("ticked/$listId", tickedPermanent).apply()
        }
        launchSafely { flush() }
    }

    fun settle() {
        held = emptyMap()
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

        val response = backend.get("/items?listId=$list", cache.getString("etag/$list", null))
        val body = response.body ?: return
        // Another list may have been opened while the request was in flight.
        if (list != listId) return
        items = parseItems(body)
        cache.edit().putString("items/$list", body).apply()

        if (store != null) {
            val sorted = backend.get("/item-lists/$list/sorted?storeId=$store").body!!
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
        flushAdds()
        for ((itemId, isChecked) in pending) {
            if (System.currentTimeMillis() < blockedUntil) return
            try {
                val updated = backend.setChecked(itemId, isChecked)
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

    /**
     * Adding twice doubles the amount, so an add is only retried when it surely never reached the server.
     */
    private suspend fun flushAdds() {
        while (pendingAdds.isNotEmpty()) {
            if (System.currentTimeMillis() < blockedUntil) return
            val (list, text) = pendingAdds.first()
            pendingAdds = pendingAdds.drop(1)
            savePendingAdds()
            try {
                backend.addItem(list, text)
                // Confirms what speech recognition heard.
                Toast.makeText(getApplication(), this.text(R.string.added, text), Toast.LENGTH_SHORT).show()
            } catch (e: IOException) {
                val neverSent = e is UnknownHostException || e is ConnectException || e is SignedOutException || (e is ApiException && e.status in listOf(401, 429))
                if (!neverSent) throw e
                pendingAdds = listOf(list to text) + pendingAdds
                savePendingAdds()
                throw e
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
                    "premium_required" -> text(R.string.premium_required)
                    "insufficient_scope" -> text(R.string.changes_not_allowed)
                    else -> text(R.string.error, e.code)
                }
                if (e.code == "insufficient_scope") signOut()
            } catch (e: IOException) {
                Log.w(TAG, "Request failed", e)
                message = if (isSignedIn || isGuest) text(R.string.offline) else text(R.string.sign_in_failed, e.message.orEmpty())
            }
        }
    }

    private fun text(id: Int, vararg arguments: Any) = getApplication<Application>().getString(id, *arguments)

    private fun signOut() {
        auth.signOut()
        isSignedIn = false
    }

    private suspend fun <T> fetch(path: String, key: String, parse: (String) -> T): T {
        val body = backend.get(path).body!!
        cache.edit().putString(key, body).apply()
        return parse(body)
    }

    private fun <T> cached(key: String, parse: (String) -> T): T? = cache.getString(key, null)?.let(parse)

    private fun loadPending(): Map<String, Boolean> {
        val json = JSONObject(cache.getString("pending", "{}")!!)
        return json.keys().asSequence().associateWith { json.getBoolean(it) }
    }

    private fun loadPendingAdds(): List<Pair<String, String>> {
        val json = JSONArray(cache.getString("pendingAdds", "[]"))
        return json.objects().map { it.getString("listId") to it.getString("text") }
    }

    private fun savePendingAdds() {
        val json = JSONArray()
        for ((list, text) in pendingAdds) json.put(JSONObject().put("listId", list).put("text", text))
        cache.edit().putString("pendingAdds", json.toString()).apply()
    }

    private fun savePending() {
        cache.edit().putString("pending", JSONObject(pending).toString()).apply()
    }
}
