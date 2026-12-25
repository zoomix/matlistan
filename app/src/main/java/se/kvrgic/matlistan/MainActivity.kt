package se.kvrgic.matlistan

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.Star
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.wear.compose.material.Button
import androidx.wear.compose.material.Icon
import androidx.wear.compose.material.SplitToggleChip
import android.os.Bundle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.wear.ambient.AmbientLifecycleObserver
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.ScalingLazyListScope
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.ListHeader
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.PositionIndicator
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.Text
import androidx.wear.compose.material.TimeText
import androidx.wear.compose.navigation.SwipeDismissableNavHost
import androidx.wear.compose.navigation.composable
import androidx.wear.compose.navigation.rememberSwipeDismissableNavController
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val SYNC_INTERVAL_MS = 30_000L
private const val NO_STORE = "none"
private const val SPEECH_LANGUAGE = "sv-SE"

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Registering for ambient mode keeps the app on screen, dimmed, instead of returning to the watch face.
        lifecycle.addObserver(AmbientLifecycleObserver(this, object : AmbientLifecycleObserver.AmbientLifecycleCallback {}))
        setContent { MaterialTheme { App() } }
    }
}

@Composable
private fun App(model: MainViewModel = viewModel()) {
    if (!model.isSignedIn) {
        Screen("Matlistan", model.message) {
            item { ItemChip("Sign in", onClick = { model.signIn() }) }
        }
        return
    }

    val navigation = rememberSwipeDismissableNavController()
    val interrupted = remember { model.trip }
    SwipeDismissableNavHost(navController = navigation, startDestination = "lists") {
        composable("lists") {
            LaunchedEffect(Unit) {
                model.leaveShopping()
                model.loadLists()
            }
            val favourite = model.favourite
            val addToFavourite: (@Composable () -> Unit)? = favourite?.let { { AddButton(onText = { text -> model.addItem(it.id, text) }) } }
            Screen("Lists", model.message, aboveTitle = addToFavourite) {
                items(model.lists) { list ->
                    ListChip(list.name, isFavourite = list.id == favourite?.id, onFavourite = { model.setFavourite(list.id) }, onClick = { navigation.navigate("list/${list.id}") })
                }
            }
        }
        composable("list/{listId}") { entry ->
            val listId = entry.arguments!!.getString("listId")!!
            LaunchedEffect(Unit) {
                model.leaveShopping()
                model.openList(listId)
                model.sync()
            }
            val name = model.lists.find { it.id == listId }?.name ?: "List"
            Screen(name, model.message) {
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        AddButton(onText = { model.addItem(listId, it) })
                        IconAction(Icons.Default.ShoppingCart, "Go shopping", onClick = { navigation.navigate("stores/$listId") })
                    }
                }
                items(model.rows, key = { it.item.id }) { row ->
                    ItemChip(row.item.text, isDimmed = row.isChecked, onClick = { navigation.navigate("edit/${row.item.id}") })
                }
            }
        }
        composable("edit/{itemId}") { entry ->
            val itemId = entry.arguments!!.getString("itemId")!!
            EditItem(model, itemId, onDone = { navigation.popBackStack() })
        }
        composable("stores/{listId}") { entry ->
            val listId = entry.arguments!!.getString("listId")!!
            LaunchedEffect(Unit) {
                model.leaveShopping()
                model.loadStores()
            }
            Screen("Store", model.message) {
                items(model.stores) { store -> ItemChip(store.name, store.city, onClick = { navigation.navigate("shop/$listId/${store.id}") }) }
                item { ItemChip("No store", onClick = { navigation.navigate("shop/$listId/$NO_STORE") }) }
            }
        }
        composable("shop/{listId}/{storeId}") { entry ->
            val listId = entry.arguments!!.getString("listId")!!
            val storeId = entry.arguments!!.getString("storeId")!!.takeIf { it != NO_STORE }
            Shopping(model, listId, storeId, onDone = { navigation.popBackStack("lists", inclusive = false) })
        }
    }

    LaunchedEffect(Unit) {
        val (listId, storeId) = interrupted ?: return@LaunchedEffect
        if (navigation.currentDestination?.route == "lists") navigation.navigate("shop/$listId/${storeId ?: NO_STORE}")
    }
}

@Composable
private fun Shopping(model: MainViewModel, listId: String, storeId: String?, onDone: () -> Unit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val context = LocalContext.current
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { showOngoing(context) }
    LaunchedEffect(Unit) { notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS) }
    LaunchedEffect(listId, storeId) {
        model.startShopping(listId, storeId)
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                model.sync()
                delay(SYNC_INTERVAL_MS)
            }
        }
    }

    val unsynced = if (model.unsyncedCount > 0) "${model.unsyncedCount} to sync" else null
    Screen("Shopping", listOfNotNull(model.message, unsynced).joinToString(", ").ifEmpty { null }) {
        for (section in model.sections) {
            items(section, key = { it.item.id }) { row ->
                ItemChip(row.item.text, isDimmed = row.isChecked, onClick = { model.toggle(row) })
            }
            item { Spacer(Modifier.height(8.dp)) }
        }
        item {
            ItemChip("Done", onClick = {
                model.finishShopping()
                onDone()
            })
        }
    }
}

@Composable
private fun EditItem(model: MainViewModel, itemId: String, onDone: () -> Unit) {
    val item = model.rows.find { it.item.id == itemId }?.item
    val original = splitItemText(item?.text.orEmpty())
    var amount by rememberSaveable { mutableStateOf(original.first) }
    var name by rememberSaveable { mutableStateOf(original.second) }
    val editAmount = rememberTextInput("Amount") { amount = it }
    val editName = rememberTextInput("Name") { if (it.isNotEmpty()) name = it }
    var isConfirmingDelete by remember { mutableStateOf(false) }

    Screen("Edit item", model.message) {
        item { ItemChip(name, "Name", onClick = editName) }
        item { ItemChip(amount.ifEmpty { "-" }, "Amount", onClick = editAmount) }
        item {
            val number = amount.takeWhile { it.isDigit() }
            val unit = amount.drop(number.length)
            val count = number.toIntOrNull() ?: 1
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Button(onClick = { amount = if (count > 1) "${count - 1}$unit" else "" }) { Text("−") }
                Button(onClick = { amount = if (number.isEmpty()) "2$unit" else "${count + 1}$unit" }) { Text("+") }
            }
        }
        item { ItemChip("Save", onClick = { model.rename(itemId, "$amount $name".trim(), onDone) }) }
        item {
            // Takes two taps, as a deleted item cannot be brought back.
            ItemChip(if (isConfirmingDelete) "Tap again to delete" else "Delete", onClick = {
                if (isConfirmingDelete) model.delete(itemId, onDone) else isConfirmingDelete = true
            })
        }
    }
}

// MARK: Components

@Composable
private fun Screen(title: String, message: String?, aboveTitle: (@Composable () -> Unit)? = null, content: ScalingLazyListScope.() -> Unit) {
    val state = rememberScalingLazyListState()
    val focus = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { focus.requestFocus() }

    Scaffold(timeText = { TimeText() }, positionIndicator = { PositionIndicator(state) }) {
        val rotary = Modifier
            .onRotaryScrollEvent {
                scope.launch { state.scrollBy(it.verticalScrollPixels) }
                true
            }
            .focusRequester(focus)
            .focusable()
        ScalingLazyColumn(state = state, modifier = Modifier.fillMaxSize().then(rotary)) {
            if (aboveTitle != null) item { aboveTitle() }
            item { ListHeader { Text(title) } }
            if (message != null) item { Text(message, textAlign = TextAlign.Center, style = MaterialTheme.typography.caption2) }
            content()
        }
    }
}

@Composable
private fun ItemChip(label: String, secondary: String? = null, isDimmed: Boolean = false, onClick: () -> Unit) {
    Chip(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        colors = if (isDimmed) ChipDefaults.childChipColors() else ChipDefaults.secondaryChipColors(),
        label = { Text(label, textDecoration = if (isDimmed) TextDecoration.LineThrough else null) },
        secondaryLabel = secondary?.takeIf { it.isNotEmpty() }?.let { { Text(it) } },
    )
}

@Composable
private fun IconAction(icon: ImageVector, description: String, onClick: () -> Unit) {
    Button(onClick = onClick) { Icon(icon, contentDescription = description) }
}

/** Asks for an item by voice, or by keyboard on a watch without speech recognition. */
@Composable
private fun AddButton(onText: (String) -> Unit) {
    val typeText = rememberTextInput("Add item", onText)
    val speech = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val spoken = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (!spoken.isNullOrBlank()) onText(spoken.trim())
    }
    IconAction(Icons.Default.Add, "Add item", onClick = {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, SPEECH_LANGUAGE)
        try {
            speech.launch(intent)
        } catch (e: ActivityNotFoundException) {
            typeText()
        }
    })
}

@Composable
private fun ListChip(name: String, isFavourite: Boolean, onFavourite: () -> Unit, onClick: () -> Unit) {
    SplitToggleChip(
        checked = isFavourite,
        onCheckedChange = { onFavourite() },
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(name) },
        toggleControl = { Icon(Icons.Default.Star, contentDescription = "Favourite", tint = if (isFavourite) Color(0xFFFFC107) else Color.Gray) },
    )
}
