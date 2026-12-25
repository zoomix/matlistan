package se.kvrgic.matlistan

import android.app.RemoteInput
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.wear.input.RemoteInputIntentHelper

private const val INPUT_KEY = "text"

private val AMOUNT = Regex("""^(\d+(?:[.,/]\d+)?(?:\s*(?:st|kg|hg|g|l|dl|cl|ml|förp|pkt|paket|burkar|burk|påsar|påse|flaskor|flaska|x)(?![\p{L}]))?)\s*(.*)$""", RegexOption.IGNORE_CASE)

/** Splits an item text such as "2 l mjölk" into amount and name. The API only knows the whole text. */
fun splitItemText(text: String): Pair<String, String> {
    val match = AMOUNT.find(text.trim()) ?: return "" to text.trim()
    val (amount, name) = match.destructured
    return if (name.isEmpty()) "" to text.trim() else amount to name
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
