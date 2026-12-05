package com.droidacp.ui

import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.droidacp.core.acp.PlasmaCache
import com.droidacp.core.people.Activity
import com.droidacp.core.people.CacheMeter
import com.droidacp.core.people.Look
import com.droidacp.core.people.Moment
import com.droidacp.core.people.PixelPeople
import com.droidacp.core.people.Sprite
import com.droidacp.core.chat.TabClose
import com.droidacp.core.people.StripPerson
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The break room's picture in sprites.txt: a pose with no person in it. */
private const val ROOM_POSE = "room"

/**
 * The Pixel People above the message box: one small person per PlasmaLLM tab, posed by what
 * its agent is doing, on a bar in its agent's colours. A tap opens that tab's chat (which
 * never stops anything: the chat left goes on in its tab); a long press shows its name for a
 * moment.
 *
 * With PlasmaLLM's break room ([breakRoom], protocol 19), the long press also offers "Take a
 * break", and those on a break sit in the room at the strip's end instead: tapping the room
 * lists them, and picking one brings it back. The room stays in sight on its own tile while
 * the people scroll beside it. A break only moves the person; its agent goes on
 * working. [onBreak] asks PlasmaLLM, and the strip changes when PlasmaLLM's new state comes.
 *
 * The people on the strip move a little (thinking dots, a Zzz, a blink: [rememberMoment]); those
 * on a break, and the room, stay still.
 *
 * With [onClose] (PlasmaLLM 15's `close_tab`), a tab can be closed on the computer from here:
 * ✕ beside each person in the break room's list (the user's idea, 2026-12-02), and "Close the
 * tab" in a person's long-press menu. Never this chat's own tab (as in the Chats panel), and a
 * working tab only after asking.
 */
@Composable
fun PeopleStrip(
    people: List<StripPerson>,
    breakRoom: Boolean,
    onOpen: (StripPerson) -> Unit,
    onBreak: suspend (tabId: String, onBreak: Boolean) -> String?,
    onClose: (suspend (tabId: String, force: Boolean) -> TabClose)? = null,
    /** Each person's tab name for /msg (by session), where "Send a Message to …" is offered. */
    messageNames: Map<String, String> = emptyMap(),
    /** "Send a Message to …" picked: that tab's chip in the message box. */
    onMessage: (String) -> Unit = {},
) {
    if (people.isEmpty()) return
    val size = pixelPerfect(76.dp)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    fun setBreak(person: StripPerson, on: Boolean) {
        val tabId = person.tabId ?: return
        scope.launch {
            onBreak(tabId, on)?.let { Toast.makeText(context, it, Toast.LENGTH_LONG).show() }
        }
    }

    // A working tab's person, being asked about before it closes.
    var closeBusy by remember { mutableStateOf<StripPerson?>(null) }
    fun close(person: StripPerson, force: Boolean = false) {
        val tabId = person.tabId ?: return
        val closeTab = onClose ?: return
        scope.launch {
            when (val r = closeTab(tabId, force)) {
                TabClose.Closed -> {}
                TabClose.Busy -> closeBusy = person
                is TabClose.Refused -> Toast.makeText(context, r.message, Toast.LENGTH_LONG).show()
            }
        }
    }
    // Not this chat's own tab: the Chats panel doesn't offer that either.
    fun closer(person: StripPerson): (() -> Unit)? = if (onClose != null && person.tabId != null && !person.front) ({ close(person) }) else null

    val (away, here) = people.partition { breakRoom && it.onBreak }
    // The break room stays at the right end, on a tile of its own, always in sight; only the
    // people scroll, sliding under the tile's edge (the user's pick, A3, 2026-12-02). While
    // everyone fits, the people and the room sit together in the middle, as before.
    Row(
        Modifier
            .fillMaxWidth()
            .padding(end = if (breakRoom) 12.dp else 0.dp, top = 2.dp, bottom = 2.dp),
        horizontalArrangement = Arrangement.Center,
    ) {
        Row(
            Modifier
                .weight(1f, fill = false)
                .horizontalScroll(rememberScrollState())
                .padding(start = 12.dp, end = if (breakRoom) 8.dp else 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            here.forEach { person ->
                PersonView(
                    person,
                    size,
                    onOpen,
                    onTakeBreak = if (breakRoom && person.tabId != null) ({ setBreak(person, true) }) else null,
                    onClose = closer(person),
                    message = messageNames[person.sessionId]?.let { name -> name to { onMessage(name) } },
                )
            }
        }
        if (breakRoom) RoomView(away, size, people.first().look, onBack = { setBreak(it, false) }, onClose = ::closer)
    }

    closeBusy?.let { person ->
        AlertDialog(
            onDismissRequest = { closeBusy = null },
            title = { Text("Close a working tab?") },
            text = { Text("${person.name} is working. Closing the tab stops it mid-turn.") },
            confirmButton = {
                TextButton(onClick = {
                    closeBusy = null
                    close(person, force = true)
                }) { Text("Stop and close") }
            },
            dismissButton = { TextButton(onClick = { closeBusy = null }) { Text("Keep it") } },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PersonView(
    person: StripPerson,
    size: Dp,
    onOpen: (StripPerson) -> Unit,
    onTakeBreak: (() -> Unit)?,
    onClose: (() -> Unit)?,
    /** The tab's name for /msg and what "Send a Message to …" does; null: not offered. */
    message: Pair<String, () -> Unit>? = null,
) {
    val hasMenu = onTakeBreak != null || onClose != null || message != null
    val phase = remember(person.tabId, person.sessionId) { PixelPeople.phaseOf(person.tabId ?: person.sessionId) }
    val moment = rememberMoment(person.pose, phase)
    // A picture per moment seen (a few for a pose), kept while the pose and look stay.
    val frames = remember(person.pose, person.look) { HashMap<Moment, ImageBitmap>() }
    val bitmap = frames.getOrPut(moment) { spriteBitmap(person.pose, person.look, moment) }
    val bar = remember(person.look.agent) { PixelPeople.default.bar(person.look.agent).toImageBitmap() }
    val pixel = size / PixelPeople.SIZE
    val meter = rememberCacheMeter(person.cache)
    var showName by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    LaunchedEffect(showName) {
        if (showName) {
            delay(2500)
            showName = false
        }
    }
    // This chat's person scrolls into sight when it becomes this chat's (a new chat's comes last,
    // and would start under the break room; the user's idea, 2026-12-02), and when the strip opens.
    val inSight = remember { BringIntoViewRequester() }
    var placed by remember { mutableStateOf(IntSize.Zero) }
    val margin = with(LocalDensity.current) { 12.dp.toPx() } // the strip's own, kept beside it
    LaunchedEffect(person.front, person.tabId, placed.width > 0) {
        if (person.front && placed.width > 0) inSight.bringIntoView(Rect(-margin, 0f, placed.width + margin, placed.height.toFloat()))
    }
    Box(Modifier.bringIntoViewRequester(inSight).onSizeChanged { placed = it }, contentAlignment = Alignment.Center) {
        Column(
            Modifier
                // Not clipped: a bubble or Zzz may reach the corner.
                .background(
                    if (person.front) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f) else Color.Transparent,
                    RoundedCornerShape(14.dp),
                )
                .combinedClickable(
                    onClickLabel = if (person.front) null else "Open ${person.name}'s chat",
                    onLongClickLabel = if (hasMenu) "Show the name and what you can do" else "Show the name",
                    onClick = { if (!person.front) onOpen(person) },
                    onLongClick = { if (hasMenu) menu = true else showName = true },
                )
                .semantics { contentDescription = person.description + (if (person.front) ", this chat" else "") + cacheWords(meter) },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Image(bitmap, contentDescription = null, filterQuality = FilterQuality.None, modifier = Modifier.size(size))
            // The agent's colours, whatever the person wears.
            Image(
                bar,
                contentDescription = null,
                filterQuality = FilterQuality.None,
                modifier = Modifier
                    .padding(bottom = pixel * 2)
                    .size(pixel * PixelPeople.BAR_WIDTH, pixel * PixelPeople.BAR_HEIGHT)
                    .drawWithContent {
                        drawContent()
                        meter?.let { drawCacheMeter(it) }
                    },
            )
        }
        if (showName) {
            Popup(
                alignment = Alignment.TopCenter,
                offset = IntOffset(0, with(LocalDensity.current) { -58.dp.roundToPx() }),
                onDismissRequest = { showName = false },
                properties = PopupProperties(focusable = false),
            ) {
                NameLabel(person)
            }
        }
        if (hasMenu) {
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                Column(Modifier.widthIn(max = 300.dp).padding(horizontal = 16.dp, vertical = 6.dp)) {
                    // A long name wraps to a second line rather than being cut off.
                    Text(
                        nameAndAgent(person),
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        doing(person),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                HorizontalDivider()
                if (message != null) {
                    DropdownMenuItem(
                        text = { Text("Send a Message to ${message.first}") },
                        leadingIcon = { Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null) },
                        onClick = {
                            menu = false
                            message.second()
                        },
                    )
                }
                if (onTakeBreak != null) {
                    DropdownMenuItem(
                        text = { Text("Take a break") },
                        onClick = {
                            menu = false
                            onTakeBreak()
                        },
                    )
                }
                if (onClose != null) {
                    DropdownMenuItem(
                        text = { Text("Close the tab") },
                        leadingIcon = { Icon(Icons.Default.Close, contentDescription = null) },
                        onClick = {
                            menu = false
                            onClose()
                        },
                    )
                }
            }
        }
    }
}

/**
 * The break room at the strip's end: a couch with how many are on it. A tap lists them, and
 * picking one brings it back ([onBack]). Lit like the chat's own person when this chat's is in
 * there.
 */
@Composable
private fun RoomView(away: List<StripPerson>, size: Dp, anyLook: Look, onBack: (StripPerson) -> Unit, onClose: (StripPerson) -> (() -> Unit)?) {
    val bitmap = remember(anyLook) { spriteBitmap(ROOM_POSE, anyLook) }
    var open by remember { mutableStateOf(false) }
    val count = away.size
    Box {
        Column(
            Modifier
                // Its own tile, so it stands apart from the people scrolling beside it.
                .background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(14.dp))
                .background(
                    if (away.any { it.front }) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f) else Color.Transparent,
                    RoundedCornerShape(14.dp),
                )
                .clickable(onClickLabel = "Show who's on a break") { open = true }
                .semantics {
                    contentDescription = when (count) {
                        0 -> "Break room, empty"
                        1 -> "Break room: ${away.first().name}"
                        else -> "Break room: $count on a break"
                    }
                },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box {
                Image(bitmap, contentDescription = null, filterQuality = FilterQuality.None, modifier = Modifier.size(size))
                if (count > 0) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.align(Alignment.TopEnd).padding(2.dp),
                    ) {
                        Text("$count", style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp))
                    }
                }
            }
            Text("Break room", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            Text(
                if (count == 0) "No one's on a break. Press and hold someone to send them here." else "On a break: tap one to bring them back",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.widthIn(max = 300.dp).padding(horizontal = 16.dp, vertical = 6.dp),
            )
            for (person in away) {
                val small = remember(person.pose, person.look) { spriteBitmap(person.pose, person.look) }
                DropdownMenuItem(
                    // The person as on the strip, beside its name (an icon slot would shrink it).
                    text = {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Image(small, contentDescription = null, filterQuality = FilterQuality.None, modifier = Modifier.size(pixelPerfect(48.dp)))
                            Column(Modifier.widthIn(max = 240.dp)) {
                                Text(
                                    nameAndAgent(person),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                // "This chat" here, so the name above has the room it needs.
                                Text(
                                    (if (person.front) "This chat · " else "") + doing(person),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    },
                    trailingIcon = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (person.busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            onClose(person)?.let { close ->
                                IconButton(onClick = {
                                    open = false
                                    close()
                                }) {
                                    Icon(Icons.Default.Close, contentDescription = "Close ${person.name}'s tab on the computer", Modifier.size(18.dp))
                                }
                            }
                        }
                    },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    onClick = {
                        open = false
                        onBack(person)
                    },
                )
            }
        }
    }
}

@Composable
private fun NameLabel(person: StripPerson) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.inverseSurface,
        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
        shadowElevation = 4.dp,
    ) {
        Column(
            Modifier.widthIn(max = 300.dp).padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                nameAndAgent(person),
                style = MaterialTheme.typography.labelLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
            Text(
                doing(person),
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** "ofr · Claude", the "·" kept with the agent, so a long name wraps before it. */
private fun nameAndAgent(person: StripPerson): String = person.name + (person.agent?.let { " ·\u00A0$it" } ?: "")

/** "Reading files: README.md", for a label. */
private fun doing(person: StripPerson): String =
    Activity.describe(person.activity).replaceFirstChar { it.uppercase() } + (person.detail?.let { ": $it" } ?: "")

/**
 * What moves in [pose] now, for a person whose clock is [phase] ms ahead: a new moment at each
 * frame's edge ([PixelPeople.nextChange]), worked out again from the wall clock on every wake
 * (so a clock that jumps settles at once), with no sleep longer than a second. Only while
 * DroidACP is in front with the strip on screen, and not with Android's "Remove animations";
 * otherwise, or for a pose where nothing moves, it's [Moment.STILL] and no clock runs.
 */
@Composable
private fun rememberMoment(pose: String, phase: Long): Moment {
    var moment by remember(pose, phase) { mutableStateOf(Moment.STILL) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(pose, phase, lifecycle) {
        val people = PixelPeople.default
        if (people.nextChange(pose, System.currentTimeMillis(), phase) == null) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            // Asked again each time DroidACP comes to the front, so a change in Settings counts.
            if (!ValueAnimator.areAnimatorsEnabled()) return@repeatOnLifecycle
            try {
                while (true) {
                    val now = System.currentTimeMillis()
                    moment = people.moment(pose, now, phase)
                    val next = people.nextChange(pose, now, phase) ?: break
                    delay((next - now).coerceIn(1L, 1000L))
                }
            } finally {
                moment = Moment.STILL
            }
        }
    }
    return moment
}

/** The prompt-cache meter for [cache] now, changing on its own as the minutes pass (protocol 26). */
@Composable
private fun rememberCacheMeter(cache: PlasmaCache?): CacheMeter? {
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(cache) {
        now = System.currentTimeMillis()
        while (true) {
            val next = CacheMeter.nextChange(cache, now) ?: break
            delay(next + 50)
            now = System.currentTimeMillis()
        }
    }
    return CacheMeter.of(cache, now)
}

/** For TalkBack: how long the prompt cache stays warm, or that it's cold. */
private fun cacheWords(meter: CacheMeter?): String = when {
    meter == null -> ""
    meter.cold -> ", prompt cache cold"
    else -> ", prompt cache warm for under ${meter.lit * 10} minutes"
}

/**
 * Draws [meter] over the bar's top row, as PlasmaLLM's window does: six blocks of 10 minutes,
 * the spent ones dark, with a device pixel's gap between blocks; once cold, the row iced and
 * three frost sparkles above it, over the person's feet (nothing there reaches that low).
 */
private fun DrawScope.drawCacheMeter(meter: CacheMeter) {
    val p = size.width / PixelPeople.BAR_WIDTH
    val inner = PixelPeople.BAR_WIDTH - 2
    val left = p
    val width = p * inner
    fun px(color: Int, x: Float, y: Float, w: Float, h: Float) =
        drawRect(Color(0xFF000000.toInt() or color), Offset(x, y), Size(w, h))
    if (meter.cold) {
        px(CacheMeter.ICE, left, p, width, p)
        val cy = p * (1 - CacheMeter.FROST_ABOVE)
        for (fx in CacheMeter.FROST_X) {
            val cx = left + p * fx
            px(CacheMeter.FROST, cx - p, cy, p * 3, p)
            px(CacheMeter.FROST, cx, cy - p, p, p * 3)
        }
        return
    }
    val gap = 1f // a device pixel
    for (i in 0 until CacheMeter.BLOCKS) {
        val a = left + Math.round(i * width / CacheMeter.BLOCKS)
        val z = left + Math.round((i + 1) * width / CacheMeter.BLOCKS)
        if (i >= meter.lit) px(CacheMeter.SPENT, a, p, z - a, p)
        if (i < CacheMeter.BLOCKS - 1) px(CacheMeter.GAP, z - gap, p, gap, p)
    }
}

/** About [target], rounded so each sprite pixel is a whole number of screen pixels (crisp edges). */
@Composable
private fun pixelPerfect(target: Dp): Dp {
    val density = LocalDensity.current
    val perPixel = (with(density) { target.toPx() } / PixelPeople.SIZE).toInt().coerceAtLeast(1)
    return with(density) { (perPixel * PixelPeople.SIZE).toDp() }
}

private fun spriteBitmap(pose: String, look: Look, moment: Moment = Moment.STILL): ImageBitmap =
    PixelPeople.default.render(pose, look, moment).toImageBitmap()

/** Just [look]'s head, still, as PlasmaLLM draws it for /msg's list ([PixelPeople.head]). */
internal fun headBitmap(look: Look): ImageBitmap = PixelPeople.default.head(look).toImageBitmap()

private fun Sprite.toImageBitmap(): ImageBitmap =
    Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888).asImageBitmap()
