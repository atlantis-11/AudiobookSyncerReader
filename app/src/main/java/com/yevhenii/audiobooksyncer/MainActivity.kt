package com.yevhenii.audiobooksyncer

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.VibrationEffect
import android.os.VibratorManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.edit
import com.yevhenii.audiobooksyncer.SABPNotificationListener.SeekAmount
import com.yevhenii.audiobooksyncer.SABPNotificationListener.SeekDirection
import com.yevhenii.audiobooksyncer.ui.theme.AudiobookSyncerTheme
import kotlin.math.abs

class MainActivity : ComponentActivity() {

    private val notificationViewModel: NotificationViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (!hasNotificationAccess()) {
            requestNotificationAccess()
        } else {
            toggleNotificationListenerService()
        }

        if (!Environment.isExternalStorageManager()) {
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:$packageName")
                )
            )
        }

        // Transparent system bars, so they show the body's background
        enableEdgeToEdge()

        setContent {
            KeepScreenOn()

            AudiobookSyncerTheme {
                // Scaffold keeps the content between the system bars
                Scaffold(modifier = Modifier.fillMaxSize()) { padding ->
                    Column(modifier = Modifier.padding(padding)) {
                        MainScreen(notificationViewModel)
                    }
                }
            }
        }
    }

    private fun hasNotificationAccess(): Boolean {
        val componentName = getNotificationListenerComponentName()
        Settings.Secure.getString(contentResolver, "enabled_notification_listeners").let {
            return it != null && it.contains(componentName.flattenToString())
        }
    }

    private fun requestNotificationAccess() {
        val componentName = getNotificationListenerComponentName()
        val intent = Intent(Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS))
        intent.putExtra(
            Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
            componentName.flattenToString()
        )
        startActivity(intent)
    }

    private fun toggleNotificationListenerService() {
        val componentName = getNotificationListenerComponentName()
        packageManager.setComponentEnabledSetting(
            componentName,
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.DONT_KILL_APP
        )
        packageManager.setComponentEnabledSetting(
            componentName,
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
            PackageManager.DONT_KILL_APP
        )
    }

    private fun getNotificationListenerComponentName(): ComponentName {
        return ComponentName(this, SABPNotificationListener::class.java)
    }
}

@Composable
fun MainScreen(viewModel: NotificationViewModel) {
    val syncFragments = viewModel.syncFragments
    val currentFragmentIndex = viewModel.currentFragmentIndex
    val playbackState = viewModel.playbackState

    syncFragments ?: return
    currentFragmentIndex ?: return

    val listState = rememberLazyListState()

    // Scroll to the current index whenever it changes
    LaunchedEffect(currentFragmentIndex) {
        listState.animateScrollAndCentralizeItem(currentFragmentIndex)
    }

    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("settings", Context.MODE_PRIVATE) }
    var progressBarMode by remember {
        mutableStateOf(
            prefs.getString(PROGRESS_BAR_MODE_KEY, null)
                ?.let { saved -> ProgressBarMode.entries.firstOrNull { it.name == saved } }
                ?: ProgressBarMode.LINE_AND_PERCENT
        )
    }

    val progress = if (syncFragments.size > 1) {
        currentFragmentIndex.toFloat() / (syncFragments.size - 1)
    } else 0f

    val barVisible = progressBarMode != ProgressBarMode.HIDDEN

    Box {
        // Text fades out at the edges instead of being cut off. When the progress bar is
        // hidden, the list also extends under its (transparent) tap area.
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(vertical = ListEdgeFade),
            modifier = Modifier
                .padding(bottom = if (barVisible) ProgressBarHeight else 0.dp)
                .fadingEdges(ListEdgeFade)
        ) {
            itemsIndexed(syncFragments) { index, item ->
                FragmentElement(item, index == currentFragmentIndex)
            }
        }

        // Always above the bar area so it neither moves nor overlaps the tap area
        PlaybackControlButton(
            playbackState = playbackState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = ProgressBarHeight)
                .padding(20.dp)
                .size(100.dp),
            onSeek = { direction, amount ->
                SABPNotificationListener.seek(direction, amount)
            },
            onTogglePlayback = {
                SABPNotificationListener.togglePlayback()
            }
        )

        ProgressBar(
            modifier = Modifier.align(Alignment.BottomCenter),
            progress = progress,
            mode = progressBarMode,
            onToggle = {
                progressBarMode = progressBarMode.next()
                prefs.edit { putString(PROGRESS_BAR_MODE_KEY, progressBarMode.name) }
            }
        )
    }
}

// Fades content to fully transparent at the top and bottom edges over the given height
private fun Modifier.fadingEdges(height: Dp) = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()

        val heightPx = height.toPx()
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(Color.Transparent, Color.Black),
                startY = 0f,
                endY = heightPx
            ),
            size = Size(size.width, heightPx),
            blendMode = BlendMode.DstIn
        )
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(Color.Black, Color.Transparent),
                startY = size.height - heightPx,
                endY = size.height
            ),
            topLeft = Offset(0f, size.height - heightPx),
            size = Size(size.width, heightPx),
            blendMode = BlendMode.DstIn
        )
    }

enum class ProgressBarMode {
    LINE_AND_PERCENT, LINE_ONLY, HIDDEN;

    fun next() = entries[(ordinal + 1) % entries.size]
}

private const val PROGRESS_BAR_MODE_KEY = "progress_bar_mode"
private val ProgressBarHeight = 32.dp
private val ListEdgeFade = 15.dp
private val ProgressDotSize = 6.dp

@Composable
fun ProgressBar(
    progress: Float,
    mode: ProgressBarMode,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier
) {
    val visible = mode != ProgressBarMode.HIDDEN
    val fraction = progress.coerceIn(0f, 1f)

    val color = LocalContentColor.current
    // Opaque, so the track doesn't show through the moving dot
    val dotColor = color.copy(alpha = 0.6f).compositeOver(MaterialTheme.colorScheme.background)
    val dot = Modifier
        .size(ProgressDotSize)
        .then(if (visible) Modifier.background(dotColor, CircleShape) else Modifier)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(dot)
        // The tap area stays when hidden so the bar can be brought back
        Box(
            modifier = Modifier
                .weight(1f)
                .height(ProgressBarHeight)
                .progressSemantics(fraction)
                .clickable(onClickLabel = "Change progress bar display", onClick = onToggle),
            contentAlignment = Alignment.CenterStart
        ) {
            if (visible) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(color.copy(alpha = 0.2f))
                )
                Box(
                    modifier = Modifier
                        // Never narrower than the dot, so it stays round near 0%
                        .widthIn(min = ProgressDotSize)
                        .fillMaxWidth(fraction)
                        .height(ProgressDotSize),
                    contentAlignment = Alignment.CenterEnd
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(end = ProgressDotSize)
                            .height(1.dp)
                            .background(color.copy(alpha = 0.6f))
                    )
                    Box(dot)
                }
            }
        }
        Box(dot)
        if (mode == ProgressBarMode.LINE_AND_PERCENT) {
            val textStyle = TextStyle(color = color.copy(alpha = 0.6f), fontSize = 12.sp)
            // Reserve the width of "100%" so the line doesn't change length as the number grows
            Box(
                modifier = Modifier.padding(start = 10.dp),
                contentAlignment = Alignment.CenterEnd
            ) {
                Text(text = "100%", style = textStyle, modifier = Modifier.alpha(0f))
                Text(text = "${(fraction * 100).toInt()}%", style = textStyle)
            }
        }
    }
}

@Composable
fun PlaybackControlButton(
    playbackState: Int,
    modifier: Modifier = Modifier,
    onSeek: (direction: SeekDirection, amount: SeekAmount) -> Unit,
    onTogglePlayback: () -> Unit
) {
    val vibratorManager = LocalContext.current.getSystemService(VibratorManager::class.java)
    val vibrator = vibratorManager.defaultVibrator

    var totalDragAmount by remember { mutableFloatStateOf(0f) }

    // thresholds in dp
    val smallDragThreshold = 40
    val largeDragThreshold = 110

    fun handleSeek(dragAmount: Float) {
        val absAmount = abs(dragAmount)
        val seekAmount = when {
            absAmount > largeDragThreshold -> SeekAmount.LARGE
            absAmount > smallDragThreshold -> SeekAmount.SMALL
            else -> return
        }

        val vibrationEffect = when (seekAmount) {
            SeekAmount.LARGE -> VibrationEffect.EFFECT_CLICK
            SeekAmount.SMALL -> VibrationEffect.EFFECT_TICK
        }

        val direction = when {
            dragAmount > 0 -> SeekDirection.FORWARD
            else -> SeekDirection.BACKWARD
        }

        vibrator.vibrate(VibrationEffect.createPredefined(vibrationEffect))
        onSeek(direction, seekAmount)
    }

    val dragModifier = Modifier.pointerInput(Unit) {
        detectHorizontalDragGestures(
            onDragStart = {
                totalDragAmount = 0f
            },
            onHorizontalDrag = { change, dragAmount ->
                change.consume()
                totalDragAmount += dragAmount
            },
            onDragEnd = {
                handleSeek(totalDragAmount.toDp().value)
            }
        )
    }

    IconButton(
        modifier = modifier.then(dragModifier),
        onClick = { onTogglePlayback() }
    ) {
        if (playbackState == PlaybackState.STATE_PAUSED) {
            Icon(Icons.Default.PlayArrow, contentDescription = "Play")
        } else {
            Icon(Icons.Default.Pause, contentDescription = "Pause")
        }
    }
}

@Composable
fun FragmentElement(syncFragment: SyncFragment, highlighted: Boolean) {
    var showTgt by remember { mutableStateOf(false) }

    val regularColor = LocalContentColor.current.copy(alpha = 0.8f)
    val fadedColor = LocalContentColor.current.copy(alpha = 0.3f)

    val textColor = if (highlighted) regularColor else fadedColor
    val fontSize = 17.sp
    val toggleContent = { showTgt = !showTgt }

    Column(
        modifier = Modifier
            .clickable(onClick = toggleContent)
            .fillMaxWidth()
            .padding(15.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        Text(text = syncFragment.src, color = textColor, fontSize = fontSize)

        if (showTgt) {
            Text(text = syncFragment.tgt, color = textColor, fontSize = fontSize)
        }
    }
}

suspend fun LazyListState.animateScrollAndCentralizeItem(index: Int) {
    val getItemInfo = {
        this.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }
    }

    var animate = true
    var itemInfo = getItemInfo()

    if (itemInfo == null) {
        animate = false
        scrollToItem(index)
        itemInfo = getItemInfo()
    }

    if (itemInfo != null) {
        val center = layoutInfo.viewportEndOffset / 2
        val childCenter = itemInfo.offset + itemInfo.size / 2

        (childCenter - center).toFloat().let {
            if (animate) animateScrollBy(it)
            else scrollBy(it)
        }
    }
}

@Composable
fun KeepScreenOn() {
    val currentView = LocalView.current
    DisposableEffect(Unit) {
        currentView.keepScreenOn = true
        onDispose {
            currentView.keepScreenOn = false
        }
    }
}
