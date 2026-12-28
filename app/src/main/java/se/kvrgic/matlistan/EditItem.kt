package se.kvrgic.matlistan

import androidx.compose.ui.res.stringResource
import android.app.RemoteInput
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material3.EdgeButton
import androidx.wear.compose.material3.IconButton
import androidx.wear.compose.material3.IconButtonDefaults
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.TextButton
import androidx.wear.compose.material3.TextButtonDefaults
import androidx.wear.input.RemoteInputIntentHelper

private const val INPUT_KEY = "text"

private val AMOUNT = Regex("""^(\d+(?:[.,/]\d+)?(?:\s*(?:st|kg|hg|g|l|dl|cl|ml|förp|pkt|paket|burkar|burk|påsar|påse|flaskor|flaska|liter|x)(?![\p{L}\d]))?)\s+(.+)$""", RegexOption.IGNORE_CASE)

/** Splits an item text such as "2 l mjölk" into amount and name. The API only knows the whole text. */
fun splitItemText(text: String): Pair<String, String> {
    val match = AMOUNT.find(text.trim()) ?: return "" to text.trim()
    val (amount, name) = match.destructured
    return amount to name
}

/** Opens the watch's text input, which offers both voice and keyboard. */
@Composable
fun rememberTextInput(label: String, onText: (String) -> Unit): () -> Unit {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data ?: return@rememberLauncherForActivityResult
        val text = RemoteInput.getResultsFromIntent(data)?.getCharSequence(INPUT_KEY)?.toString()
        if (text != null) onText(text.trim())
    }
    return {
        val intent = RemoteInputIntentHelper.createActionRemoteInputIntent()
        RemoteInputIntentHelper.putRemoteInputsExtra(intent, listOf(RemoteInput.Builder(INPUT_KEY).setLabel(label).build()))
        launcher.launch(intent)
    }
}

@Composable
fun EditItem(model: MainViewModel, itemId: String, onSaved: () -> Unit, onDelete: () -> Unit) {
    val item = model.rows.find { it.item.id == itemId }?.item
    val original = splitItemText(item?.text.orEmpty())
    var amount by rememberSaveable { mutableStateOf(original.first) }
    var name by rememberSaveable { mutableStateOf(original.second) }
    val editAmount = rememberTextInput(stringResource(R.string.amount)) { amount = it }
    val editName = rememberTextInput(stringResource(R.string.name)) { if (it.isNotEmpty()) name = it }

    val number = amount.takeWhile { it.isDigit() }
    val unit = amount.drop(number.length)
    val count = number.toIntOrNull() ?: 1

    val state = rememberScalingLazyListState()
    // The buttons only count whole numbers, so they would mangle a fraction.
    val isFraction = unit.startsWith("/")
    // Putting the parts together again could change the text, so an untouched item is not saved.
    val save = { if (amount == original.first && name == original.second) onSaved() else model.rename(itemId, "$amount $name".trim(), onSaved) }
    ScreenScaffold(scrollState = state, edgeButton = { EdgeButton(onClick = { save() }) { Text(stringResource(R.string.save)) } }) { padding ->
        ScalingLazyColumn(state = state, modifier = Modifier.fillMaxSize(), contentPadding = padding) {
            item { ListHeader { Text(stringResource(R.string.edit), color = MaterialTheme.colorScheme.primary) } }
            if (model.message != null) item { Caption(model.message!!) }
            item { Pill(name.replaceFirstChar { it.uppercase() }, stringResource(R.string.tap_to_rename), onClick = editName) }
            item {
                Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer, CircleShape).padding(4.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    if (!isFraction) Stepper("−", onClick = { if (count > 1) amount = "${count - 1}$unit" })
                    TextButton(onClick = editAmount, modifier = Modifier.weight(1f)) { Text(amount.ifEmpty { "–" }, style = MaterialTheme.typography.titleLarge, maxLines = 1) }
                    if (!isFraction) Stepper("+", onClick = { amount = if (number.isEmpty()) "2$unit" else "${count + 1}$unit" })
                }
            }
            item { TextButton(onClick = onDelete, modifier = Modifier.fillMaxWidth(), colors = TextButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text(stringResource(R.string.delete)) } }
        }
    }
}

@Composable
private fun Stepper(symbol: String, onClick: () -> Unit) {
    val colors = IconButtonDefaults.iconButtonColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh, contentColor = MaterialTheme.colorScheme.onSurface)
    IconButton(onClick = onClick, colors = colors, modifier = Modifier.size(48.dp)) { Text(symbol, style = MaterialTheme.typography.titleLarge) }
}
