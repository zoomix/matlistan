package se.kvrgic.matlistan

import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.wear.compose.foundation.lazy.ScalingLazyListScope
import androidx.wear.compose.foundation.lazy.ScalingLazyListState
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.TextButton
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val SYNC_INTERVAL_MS = 30_000L
private const val SETTLE_AFTER_MS = 4_000L

@Composable
fun SignInScreen(model: MainViewModel) {
    ActionScreen(stringResource(R.string.sign_in), onAction = { model.signIn() }) {
        Text("🥕", fontSize = 40.sp)
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge)
        Caption(stringResource(R.string.for_matlistan))
        Caption(model.message ?: stringResource(R.string.sign_in_on_phone))
        TextButton(onClick = { model.useWithoutAccount() }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.use_without_account), style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
fun ListsScreen(model: MainViewModel, onOpen: (String) -> Unit, onSignOut: () -> Unit) {
    LaunchedEffect(Unit) {
        model.loadLists()
    }
    val favourite = model.favourite
    val addToFavourite: (@Composable () -> Unit)? = favourite?.let { { AddButton(isVoiceIcon = true, onText = { text -> model.addItem(it.id, text) }) } }
    val newList = rememberTextInput(stringResource(R.string.list_name)) { model.createList(it) }
    ListScreen(stringResource(R.string.lists), model.message, aboveTitle = addToFavourite) {
        stuckAdds(model, model.stuckAdds)
        items(model.lists, key = { it.id }) { list ->
            val count = model.counts[list.id] ?: 0
            val secondary = if (count == 0) stringResource(R.string.empty) else pluralStringResource(R.plurals.items, count, count)
            ListPill(list.name, secondary, isFavourite = list.id == favourite?.id, onFavourite = { model.setFavourite(list.id) }, onClick = { onOpen(list.id) })
        }
        if (model.isGuest) {
            item { Pill(stringResource(R.string.new_list), icon = "➕", onClick = newList) }
            item { Pill(stringResource(R.string.sign_in), icon = "👤", onClick = { model.leaveGuest() }) }
        } else {
            item { Pill(stringResource(R.string.sign_out), icon = "👤", onClick = onSignOut) }
        }
        item { Caption("${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})") }
    }
}

@Composable
fun ItemsScreen(model: MainViewModel, listId: String, onShop: () -> Unit, onEdit: (String) -> Unit, onDeleted: () -> Unit) {
    LaunchedEffect(Unit) {
        model.openList(listId)
        model.sync()
    }
    val name = model.lists.find { it.id == listId }?.name ?: stringResource(R.string.list)
    val left = model.rows.count { !it.isChecked }
    var isConfirmingDelete by rememberSaveable { mutableStateOf(false) }
    ListScreen(name, model.message, subtitle = pluralStringResource(R.plurals.items, left, left)) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                AddButton(isVoiceIcon = false, onText = { model.addItem(listId, it) })
                RoundButton(rememberVectorPainter(Icons.Default.ShoppingCart), stringResource(R.string.go_shopping), isMain = true, onClick = onShop)
            }
        }
        stuckAdds(model, model.stuckAdds.filter { it.listId == listId })
        items(model.rows, key = { it.item.id }) { row -> ItemPill(row, onClick = { onEdit(row.item.id) }) }
        if (model.isGuest) {
            item {
                // Takes two taps, as a deleted list cannot be brought back.
                Pill(stringResource(if (isConfirmingDelete) R.string.tap_again else R.string.delete_list), icon = "🗑", onClick = {
                    if (isConfirmingDelete) {
                        model.deleteList(listId)
                        onDeleted()
                    } else {
                        isConfirmingDelete = true
                    }
                })
            }
        }
    }
}

/** Lets the user decide about adds that cannot be sent again without asking. */
private fun ScalingLazyListScope.stuckAdds(model: MainViewModel, adds: List<PendingAdd>) {
    for (add in adds) {
        item(key = add.id) {
            val reason = if (add.state == AddState.FULL) R.string.list_full else R.string.maybe_added
            Pill(add.text, stringResource(reason), icon = "❓", onClick = { model.retryAdd(add) })
        }
        item(key = "discard ${add.id}") {
            TextButton(onClick = { model.discardAdd(add) }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.discard), style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable
fun SignOutScreen(model: MainViewModel, onDone: () -> Unit) {
    var unsent by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(Unit) { unsent = model.unsentChanges() }
    ActionScreen(stringResource(R.string.sign_out), onAction = { model.logOut(onDone) }, isDanger = true) {
        Text(stringResource(R.string.sign_out_question), textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium)
        val count = unsent
        if (count != null && count > 0) Caption(pluralStringResource(R.plurals.unsent_lost, count, count))
        else Caption(stringResource(R.string.swipe_to_keep_signed_in))
    }
}

@Composable
fun ConfirmDeleteScreen(model: MainViewModel, itemId: String, onDeleted: () -> Unit) {
    val text = model.rows.find { it.item.id == itemId }?.item?.text.orEmpty()
    ActionScreen(stringResource(R.string.delete), onAction = { model.delete(itemId, onDeleted) }, isDanger = true) {
        Icon(Icons.Default.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(36.dp))
        Text(stringResource(R.string.delete_question, text), textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium, maxLines = 3)
        Caption(model.message ?: stringResource(R.string.swipe_to_keep))
    }
}

@Composable
fun StoreScreen(model: MainViewModel, onStore: (String?) -> Unit) {
    LaunchedEffect(Unit) {
        model.loadStores()
    }
    ListScreen(stringResource(R.string.where_to), model.message) {
        items(model.stores, key = { it.id }) { store ->
            Pill(store.name, store.city, icon = if (store.isFavorite) "⭐" else "🏪", isHighlighted = store.isFavorite, onClick = { onStore(store.id) })
        }
        item { Pill(stringResource(R.string.no_store), stringResource(R.string.unsorted), icon = "🛒", onClick = { onStore(null) }) }
    }
}

@Composable
fun ShoppingScreen(model: MainViewModel, listId: String, storeId: String?, onDone: () -> Unit) {
    val context = LocalContext.current
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { showOngoing(context) }
    LaunchedEffect(Unit) { notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(listId, storeId) {
        model.startShopping(listId, storeId)
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                model.sync()
                delay(SYNC_INTERVAL_MS)
            }
        }
    }

    // Moves ticked items out of the way once the user has stopped tapping and scrolling.
    val listState = rememberScalingLazyListState()
    val scope = rememberCoroutineScope()
    LaunchedEffect(model.toggleCount, listState.isScrollInProgress) {
        if (!model.isHolding || listState.isScrollInProgress) return@LaunchedEffect
        delay(SETTLE_AFTER_MS)
        // Outside this effect, as scrolling restarts it.
        scope.launch { settleInPlace(model, listState) }
    }

    val finish = {
        model.finishShopping()
        onDone()
    }
    val rows = model.rows
    val ticked = rows.count { it.isChecked }
    val left = rows.size - ticked
    // Being offline shows in the ring instead, as a line of text coming and going makes the list jump.
    val status = model.message?.takeIf { it != stringResource(R.string.offline) }
    // Lets a mistaken last tick be undone.
    var isShowingItems by rememberSaveable { mutableStateOf(false) }
    if (left > 0) isShowingItems = false

    Box(Modifier.fillMaxSize()) {
        if (rows.isNotEmpty() && left == 0 && !model.isHolding && !isShowingItems) {
            ActionScreen(stringResource(R.string.finish), onAction = finish) {
                Text("🎉", fontSize = 40.sp)
                Text(stringResource(R.string.all_done), style = MaterialTheme.typography.titleLarge)
                Caption(status ?: pluralStringResource(R.plurals.done_summary, ticked, ticked, model.tripMinutes.toInt()))
                TextButton(onClick = { isShowingItems = true }) { Text(stringResource(R.string.undo), style = MaterialTheme.typography.labelSmall) }
            }
        } else {
            val title = model.stores.find { it.id == storeId }?.name ?: stringResource(R.string.shopping)
            ListScreen(title, status, subtitle = stringResource(R.string.left, left), state = listState) {
                for ((index, section) in model.sections.withIndex()) {
                    if (index > 0) item { Dots() }
                    items(section, key = { it.item.id }) { row -> ItemPill(row, onClick = { model.toggle(row) }) }
                }
                item { Pill(stringResource(R.string.done), icon = "🏁", onClick = finish) }
            }
        }
        if (rows.isNotEmpty()) {
            val synced = rows.count { it.isChecked && it.isSynced }
            ProgressRing(ticked.toFloat() / rows.size, synced.toFloat() / rows.size)
        }
    }
}

/** Settles the ticked items, keeping the topmost unticked item on screen where it is. */
private suspend fun settleInPlace(model: MainViewModel, state: ScalingLazyListState) {
    val unticked = model.sections.flatten().filter { !it.isChecked }.map { it.item.id }
    val anchor = state.layoutInfo.visibleItemsInfo.firstOrNull { it.key in unticked }
    val key = anchor?.key
    val offset = anchor?.unadjustedOffset ?: 0
    model.settle()

    if (key == null) return
    // Two frames, for the list to be recomposed and laid out again.
    repeat(2) { withFrameNanos {} }
    if (key == unticked.first()) {
        // Nothing left above it, so back to where the list starts.
        state.scrollToItem(1)
        return
    }
    val moved = state.layoutInfo.visibleItemsInfo.find { it.key == key } ?: return
    state.scrollBy((moved.unadjustedOffset - offset).toFloat())
}
