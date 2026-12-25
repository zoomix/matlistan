package se.kvrgic.matlistan

import android.Manifest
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
            item { Button("Sign in", onClick = { model.signIn() }) }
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
            Screen("Lists", model.message) {
                items(model.lists) { list -> Button(list.name, onClick = { navigation.navigate("stores/${list.id}") }) }
            }
        }
        composable("stores/{listId}") { entry ->
            val listId = entry.arguments!!.getString("listId")!!
            LaunchedEffect(Unit) {
                model.leaveShopping()
                model.loadStores()
            }
            Screen("Store", model.message) {
                items(model.stores) { store -> Button(store.name, store.city, onClick = { navigation.navigate("shop/$listId/${store.id}") }) }
                item { Button("No store", onClick = { navigation.navigate("shop/$listId/$NO_STORE") }) }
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
                Button(row.item.text, isDimmed = row.isChecked, onClick = { model.toggle(row) })
            }
            item { Spacer(Modifier.height(8.dp)) }
        }
        item {
            Button("Done", onClick = {
                model.finishShopping()
                onDone()
            })
        }
    }
}

// MARK: Components

@Composable
private fun Screen(title: String, message: String?, content: ScalingLazyListScope.() -> Unit) {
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
            item { ListHeader { Text(title) } }
            if (message != null) item { Text(message, textAlign = TextAlign.Center, style = MaterialTheme.typography.caption2) }
            content()
        }
    }
}

@Composable
private fun Button(label: String, secondary: String? = null, isDimmed: Boolean = false, onClick: () -> Unit) {
    Chip(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        colors = if (isDimmed) ChipDefaults.childChipColors() else ChipDefaults.secondaryChipColors(),
        label = { Text(label, textDecoration = if (isDimmed) TextDecoration.LineThrough else null) },
        secondaryLabel = secondary?.takeIf { it.isNotEmpty() }?.let { { Text(it) } },
    )
}
