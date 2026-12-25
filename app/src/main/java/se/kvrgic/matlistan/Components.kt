package se.kvrgic.matlistan

import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.IntrinsicSize
import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Star
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.ScalingLazyListScope
import androidx.wear.compose.foundation.lazy.ScalingLazyListState
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.EdgeButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.IconButton
import androidx.wear.compose.material3.IconButtonDefaults
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text

private const val SPEECH_LANGUAGE = "sv-SE"

// MARK: Screens

/** A scrolling screen with a title, and optionally a button hugging the bottom edge. */
@Composable
fun ListScreen(
    title: String,
    message: String?,
    subtitle: String? = null,
    aboveTitle: (@Composable () -> Unit)? = null,
    state: ScalingLazyListState = rememberScalingLazyListState(),
    content: ScalingLazyListScope.() -> Unit,
) {
    ScreenScaffold(scrollState = state) { padding ->
        ScalingLazyColumn(state = state, modifier = Modifier.fillMaxSize(), contentPadding = padding) {
            if (aboveTitle != null) item { aboveTitle() }
            item { ListHeader { Text(title, color = if (LocalAmbient.current) Dimmed else MaterialTheme.colorScheme.primary, textAlign = TextAlign.Center) } }
            if (subtitle != null) item { Caption(subtitle) }
            if (message != null) item { Caption(message) }
            content()
        }
    }
}

/** A screen with one thing to say and one thing to do. */
@Composable
fun ActionScreen(action: String, onAction: () -> Unit, isDanger: Boolean = false, content: @Composable () -> Unit) {
    val colors = if (isDanger) {
        ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.errorContainer, contentColor = MaterialTheme.colorScheme.onErrorContainer)
    } else {
        ButtonDefaults.buttonColors()
    }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().padding(start = 24.dp, end = 24.dp, top = 24.dp, bottom = 56.dp).verticalScroll(rememberScrollState()), Arrangement.Center, Alignment.CenterHorizontally) { content() }
        EdgeButton(onClick = onAction, colors = colors, modifier = Modifier.align(Alignment.BottomCenter)) { Text(action) }
    }
}

/** [ticked] is drawn in grey where it reaches past [synced]. */
@Composable
fun BoxScope.ProgressRing(ticked: Float, synced: Float) {
    if (LocalAmbient.current) return
    val animatedTicked by animateFloatAsState(ticked, label = "ticked")
    val animatedSynced by animateFloatAsState(synced, label = "synced")
    val trackColor = MaterialTheme.colorScheme.surfaceContainerHigh
    val syncedColor = MaterialTheme.colorScheme.primary
    Canvas(Modifier.matchParentSize().padding(5.dp)) {
        val stroke = Stroke(width = 5.dp.toPx(), cap = StrokeCap.Round)
        // Open at the top, where the time is.
        fun arc(color: Color, fraction: Float) {
            if (fraction > 0f) drawArc(color, startAngle = 290f, sweepAngle = 320f * fraction, useCenter = false, style = stroke)
        }
        arc(trackColor, 1f)
        arc(Unsynced, animatedTicked)
        arc(syncedColor, animatedSynced)
    }
}

// MARK: Rows

/** A pill shaped row. [amount] lines up on the right. */
@Composable
fun Pill(label: String, secondary: String? = null, amount: String = "", icon: String? = null, isHighlighted: Boolean = false, isDone: Boolean = false, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val isAmbient = LocalAmbient.current
    val container = when {
        isAmbient || isDone -> Color.Transparent
        isHighlighted -> scheme.primaryContainer
        else -> scheme.surfaceContainer
    }
    val content = when {
        isAmbient -> Dimmed
        isDone -> scheme.onSurfaceVariant
        isHighlighted -> scheme.onPrimaryContainer
        else -> scheme.onSurface
    }
    Button(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        colors = ButtonDefaults.buttonColors(containerColor = container, contentColor = content, secondaryContentColor = content.copy(alpha = 0.7f), iconColor = content),
        border = if (isAmbient && !isDone) BorderStroke(1.dp, Color(0xFF333333)) else null,
        icon = icon?.let { { Text(it) } },
        secondaryLabel = secondary?.takeIf { it.isNotEmpty() }?.let { { Text(it) } },
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, modifier = Modifier.weight(1f), textDecoration = if (isDone) TextDecoration.LineThrough else null)
            if (amount.isNotEmpty()) Text(amount, color = if (isAmbient || isDone) content else scheme.primary, modifier = Modifier.padding(start = 6.dp))
        }
    }
}

@Composable
fun ItemPill(row: Row, onClick: () -> Unit) {
    val (amount, name) = splitItemText(row.item.text)
    Pill(name.replaceFirstChar { it.uppercase() }, amount = amount, isDone = row.isChecked, onClick = onClick)
}

/** A list, with a star beside it that makes it the favourite. */
@Composable
fun ListPill(name: String, secondary: String, isFavourite: Boolean, onFavourite: () -> Unit, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val isAmbient = LocalAmbient.current
    val content = when {
        isAmbient -> Dimmed
        isFavourite -> scheme.onPrimaryContainer
        else -> scheme.onSurface
    }
    val container = when {
        isAmbient -> Color.Transparent
        isFavourite -> scheme.primaryContainer
        else -> scheme.surfaceContainer
    }
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).height(IntrinsicSize.Min).clip(CircleShape).background(container), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).fillMaxHeight().clickable(onClick = onClick).padding(start = 18.dp), verticalArrangement = Arrangement.Center) {
            Text(name, color = content, maxLines = 1, style = MaterialTheme.typography.labelMedium)
            Text(secondary, color = content.copy(alpha = 0.7f), maxLines = 1, style = MaterialTheme.typography.bodySmall)
        }
        Box(Modifier.width(1.dp).height(30.dp).background(content.copy(alpha = 0.15f)))
        Box(Modifier.width(48.dp).fillMaxHeight().clickable(onClick = onFavourite), contentAlignment = Alignment.Center) {
            Icon(Icons.Default.Star, contentDescription = stringResource(R.string.favourite), tint = if (isAmbient) Dimmed else if (isFavourite) Gold else Color(0xFF6C7064))
        }
    }
}

@Composable
fun Caption(text: String) {
    Text(text, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center, style = MaterialTheme.typography.bodySmall, color = if (LocalAmbient.current) Dimmed else MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Separates the departments of a store, which the API does not name. */
@Composable
fun Dots() {
    val color = if (LocalAmbient.current) Dimmed else MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
    Row(Modifier.heightIn(min = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(3) { Box(Modifier.size(4.dp).background(color, CircleShape)) }
    }
}

// MARK: Buttons

@Composable
fun RoundButton(painter: Painter, description: String, isMain: Boolean, width: Int = 60, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val isAmbient = LocalAmbient.current
    val colors = if (isAmbient) {
        IconButtonDefaults.iconButtonColors(containerColor = Color.Transparent, contentColor = Dimmed)
    } else if (isMain) {
        IconButtonDefaults.iconButtonColors(containerColor = scheme.primary, contentColor = scheme.onPrimary)
    } else {
        IconButtonDefaults.iconButtonColors(containerColor = scheme.surfaceContainerHigh, contentColor = scheme.onSurface)
    }
    IconButton(onClick = onClick, colors = colors, modifier = Modifier.size(width.dp, 60.dp)) { Icon(painter, contentDescription = description) }
}

/** Asks for an item by voice, or by keyboard on a watch without speech recognition. */
@Composable
fun AddButton(isVoiceIcon: Boolean, onText: (String) -> Unit) {
    val typeText = rememberTextInput(stringResource(R.string.add_item), onText)
    val speech = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val spoken = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (!spoken.isNullOrBlank()) onText(spoken.trim())
    }
    val painter = if (isVoiceIcon) painterResource(R.drawable.ic_mic) else rememberVectorPainter(Icons.Default.Add)
    RoundButton(painter, stringResource(R.string.add_item), isMain = isVoiceIcon, width = if (isVoiceIcon) 84 else 60, onClick = {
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
