package se.kvrgic.matlistan

import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.wear.ambient.AmbientLifecycleObserver
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.navigation.SwipeDismissableNavHost
import androidx.wear.compose.navigation.composable
import androidx.wear.compose.navigation.currentBackStackEntryAsState
import androidx.wear.compose.navigation.rememberSwipeDismissableNavController

private const val NO_STORE = "none"

class MainActivity : ComponentActivity() {
    private var isAmbient by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        // Registering for ambient mode keeps the app on screen, dimmed, instead of returning to the watch face.
        lifecycle.addObserver(AmbientLifecycleObserver(this, object : AmbientLifecycleObserver.AmbientLifecycleCallback {
            override fun onEnterAmbient(ambientDetails: AmbientLifecycleObserver.AmbientDetails) {
                isAmbient = true
            }

            override fun onExitAmbient() {
                isAmbient = false
            }
        }))
        setContent {
            CompositionLocalProvider(LocalAmbient provides isAmbient) {
                MatlistanTheme { AppScaffold { App() } }
            }
        }
    }
}

@Composable
private fun App(model: MainViewModel = viewModel()) {
    if (!model.isSignedIn && !model.isGuest) {
        SignInScreen(model)
        return
    }

    val navigation = rememberSwipeDismissableNavController()
    val interrupted = remember { model.trip }
    SwipeDismissableNavHost(navController = navigation, startDestination = "lists") {
        composable("lists") {
            ListsScreen(model, onOpen = { navigation.navigate("list/$it") }, onSignOut = { navigation.navigate("signout") })
        }
        composable("signout") {
            SignOutScreen(model, onDone = { navigation.popBackStack("lists", inclusive = false) })
        }
        composable("list/{listId}") { entry ->
            val listId = entry.arguments!!.getString("listId")!!
            ItemsScreen(model, listId, onShop = { navigation.navigate(if (model.isGuest) "shop/$listId/$NO_STORE" else "stores/$listId") }, onEdit = { navigation.navigate("edit/$it") }, onDeleted = { navigation.popBackStack("lists", inclusive = false) })
        }
        composable("edit/{itemId}") { entry ->
            val itemId = entry.arguments!!.getString("itemId")!!
            EditItem(model, itemId, onSaved = { navigation.popBackStack() }, onDelete = { navigation.navigate("delete/$itemId") })
        }
        composable("delete/{itemId}") { entry ->
            val itemId = entry.arguments!!.getString("itemId")!!
            ConfirmDeleteScreen(model, itemId, onDeleted = { navigation.popBackStack("list/{listId}", inclusive = false) })
        }
        composable("stores/{listId}") { entry ->
            val listId = entry.arguments!!.getString("listId")!!
            StoreScreen(model, onStore = { navigation.navigate("shop/$listId/${it ?: NO_STORE}") })
        }
        composable("shop/{listId}/{storeId}") { entry ->
            val listId = entry.arguments!!.getString("listId")!!
            val storeId = entry.arguments!!.getString("storeId")!!.takeIf { it != NO_STORE }
            ShoppingScreen(model, listId, storeId, onDone = { navigation.popBackStack("lists", inclusive = false) })
        }
    }

    // The trip ends once the user has left it. A screen that is merely drawn behind, during a swipe, does not count.
    val current by navigation.currentBackStackEntryAsState()
    val route = current?.destination?.route
    LaunchedEffect(route) {
        if (route != null && !route.startsWith("shop/")) model.leaveShopping()
    }

    LaunchedEffect(Unit) {
        val (listId, storeId) = interrupted ?: return@LaunchedEffect
        if (navigation.currentDestination?.route == "lists") navigation.navigate("shop/$listId/${storeId ?: NO_STORE}")
    }
}
