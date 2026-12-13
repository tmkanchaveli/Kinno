@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.livetv

import android.os.Build
import android.os.Trace
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.pageLeft
import androidx.compose.ui.semantics.pageRight
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import com.nuvio.tv.R
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.LocalContentFocusRequester
import com.nuvio.tv.ui.navigation.LocalPrimaryPageActive
import com.nuvio.tv.ui.theme.KinnoPetrol
import java.text.SimpleDateFormat
import java.util.Date
import java.util.TimeZone
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

@Composable
internal fun ProgrammeTimelineGuide(
    title: String, rows: List<GuideRow>, nowMillis: Long, initialRowId: String?,
    onBack: () -> Unit, onActivate: (GuideRow, GuideEntry?) -> Unit,
    modifier: Modifier = Modifier, initialTimeMillis: Long = nowMillis,
    rowHeading: String = stringResource(R.string.livetv_channels),
) {
    ProgrammeTimelineGuideWithAnchor(title, rows, nowMillis, initialRowId, onBack,
        { row, entry, _ -> onActivate(row, entry) }, modifier, initialTimeMillis, rowHeading)
}

internal class GuideEmptyState(
    @StringRes val message: Int,
    @StringRes val actionLabel: Int? = null,
    val onAction: () -> Unit = {},
)

@Composable
internal fun ProgrammeTimelineGuideWithAnchor(
    title: String, rows: List<GuideRow>, nowMillis: Long, initialRowId: String?,
    onBack: () -> Unit, onActivate: (GuideRow, GuideEntry?, GuidePosition) -> Unit,
    modifier: Modifier = Modifier, initialTimeMillis: Long = nowMillis,
    rowHeading: String = stringResource(R.string.livetv_channels),
    restoredPosition: GuidePosition? = null,
    emptyState: GuideEmptyState = GuideEmptyState(R.string.livetv_empty_filter),
) {
    val active = LocalPrimaryPageActive.current
    val focusTrace = if (BuildConfig.IS_DEBUG_BUILD && Build.VERSION.SDK_INT >= 29) remember { GuideFocusTrace() } else null
    val grid = remember { FocusRequester() }
    val back = remember { FocusRequester() }
    val recovery = remember { FocusRequester() }
    val pageEntry = LocalContentFocusRequester.current
    val pageEntryModifier = if (pageEntry == FocusRequester.Default) Modifier else Modifier.focusRequester(pageEntry)
    var gridFocused by remember { mutableStateOf(false) }
    val list = rememberLazyListState(
        initialFirstVisibleItemIndex = restoredPosition?.firstVisibleRow?.coerceIn(0, rows.lastIndex.coerceAtLeast(0)) ?: 0,
        initialFirstVisibleItemScrollOffset = restoredPosition?.scrollOffset ?: 0,
    )
    var rowId by rememberSaveable { mutableStateOf(restoredPosition?.rowId ?: initialRowId) }
    val openingTime = rememberSaveable { restoredPosition?.time ?: initialTimeMillis }
    var anchor by rememberSaveable { mutableLongStateOf(openingTime) }
    val indices = remember(rows) { rows.withIndex().associate { it.value.id to it.index } }
    val rowIndex = remember(indices, initialRowId) {
        derivedStateOf { indices[rowId] ?: indices[initialRowId] ?: 0 }
    }
    val zone = TimeZone.getDefault()
    fun tick(time: Long): Long {
        val offset = zone.getOffset(time).toLong()
        return Math.floorDiv(time + offset, GUIDE_TICK) * GUIDE_TICK - offset
    }
    var windowStart by rememberSaveable { mutableLongStateOf(restoredPosition?.windowStart ?: tick(openingTime)) }
    val dataBounds by produceState(openingTime..openingTime, rows, openingTime) {
        value = withContext(Dispatchers.Default) {
            var first = openingTime
            var last = openingTime
            rows.forEach { channel -> channel.entries.forEach { entry ->
                val end = entry.visualEnd()
                if (end > entry.startMillis) {
                    first = minOf(first, entry.startMillis)
                    last = maxOf(last, end - 1L)
                }
            } }
            first..last
        }
    }
    val isEmpty = rows.isEmpty()
    val contentTarget = when {
        !isEmpty -> grid
        emptyState.actionLabel != null -> recovery
        else -> back
    }
    LaunchedEffect(active, contentTarget) {
        if (active) {
            withFrameNanos { }
            contentTarget.requestFocus()
        }
    }
    LaunchedEffect(rowIndex, rows.size, active) {
        if (!active || isEmpty) return@LaunchedEffect
        snapshotFlow { list.layoutInfo.visibleItemsInfo.isNotEmpty() }.first { it }
        snapshotFlow { rowIndex.value }.collectLatest { index ->
            if (list.layoutInfo.visibleItemsInfo.none {
                it.index == index && it.offset >= list.layoutInfo.viewportStartOffset &&
                    it.offset + it.size <= list.layoutInfo.viewportEndOffset
            }) list.scrollToItem(index)
        }
    }
    BackHandler(enabled = active, onBack = onBack)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    BoxWithConstraints(modifier.fillMaxSize().background(KinnoPetrol.Ground).testTag("programme_timeline")) {
        val viewportHeight = maxHeight
        val compact = maxHeight < 360.dp || maxWidth < 560.dp
        val wide = maxWidth >= 760.dp * scale && !compact
        val span = if (wide) GUIDE_TICK * 7 / 2 else GUIDE_TICK * 2
        val start = windowStart
        val end = start + span
        val pinned = ((if (compact) 118.dp else 154.dp) * scale.coerceAtMost(1.25f)).coerceAtMost(maxWidth * 0.38f)
        val projection = remember(rows, span) { GuideWindowCells(rows, span) }
        val currentIndex = remember(projection, rowIndex) {
            derivedStateOf { guideCellAt(projection.forRow(rowIndex.value, windowStart), anchor) }
        }
        val chosen = remember(projection, rowIndex, currentIndex) {
            derivedStateOf {
                val index = rowIndex.value
                rows.getOrNull(index)?.let { it to projection.forRow(index, windowStart).getOrNull(currentIndex.value)?.program }
            }
        }
        val noProgramme = stringResource(R.string.livetv_no_programme)
        fun showTimeWindow(start: Long, time: Long) {
            windowStart = start
            anchor = time.coerceIn(start, start + span - 1)
        }
        fun pageWindow(forward: Boolean): Boolean {
            val boundary = if (forward) end else windowStart - 1
            if (boundary !in dataBounds) return false
            val step = span / GUIDE_TICK * GUIDE_TICK
            val start = windowStart + if (forward) step else -step
            val time = start + (anchor - windowStart).coerceIn(0L, span - 1)
            showTimeWindow(start, time.coerceIn(dataBounds.first, dataBounds.last))
            return true
        }
        fun moveHorizontal(forward: Boolean) {
            val cells = projection.forRow(rowIndex.value, windowStart)
            val index = currentIndex.value
            val next = cells.getOrNull(index + if (forward) 1 else -1)
            if (next != null) {
                anchor = if (forward) next.start else next.end - 1
                return
            }
            val programme = cells.getOrNull(index)?.program
            val currentEnd = windowStart + span
            val target = if (forward) maxOf(currentEnd, programme?.visualEnd() ?: currentEnd)
                else minOf(windowStart, programme?.startMillis ?: windowStart) - 1L
            if (target in dataBounds) {
                showTimeWindow(if (forward) tick(target) else tick(target) - (if (wide) 2 else 1) * GUIDE_TICK, target)
            }
        }
        fun activate(item: GuideRow, programme: GuideEntry?) {
            onActivate(item, programme, GuidePosition(item.id, anchor, windowStart, list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset))
        }
        fun activateCell(item: GuideRow, entry: GuideCell) {
            rowId = item.id
            anchor = anchor.coerceIn(entry.start, entry.end - 1)
            grid.requestFocus()
            activate(item, entry.program)
        }
        Column(Modifier.fillMaxSize().padding(horizontal = if (compact) 12.dp else 32.dp, vertical = 8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(title, style = if (wide) MaterialTheme.typography.displayMedium else MaterialTheme.typography.titleLarge, color = KinnoPetrol.Ivory,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(guideDate(start), style = MaterialTheme.typography.labelMedium, color = KinnoPetrol.SecondaryText,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (wide && !isEmpty) {
                    Box(Modifier.width(1.dp).height(46.dp).background(KinnoPetrol.DockTop))
                    Box(Modifier.weight(1.2f).padding(horizontal = 12.dp)) {
                        TimelinePreview(chosen, 70.dp, viewportHeight, wide = true)
                    }
                }
                LiveTvButton(onBack, (if (contentTarget == back) pageEntryModifier else Modifier).focusRequester(back).focusProperties {
                    if (contentTarget != back) down = contentTarget
                }.testTag("timeline_back"), sizeToLabel = true, pill = true) { Text(stringResource(R.string.livetv_back)) }
            }
            if (isEmpty) {
                Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically)) {
                    Text(stringResource(emptyState.message), style = MaterialTheme.typography.bodyLarge, color = KinnoPetrol.SecondaryText)
                    emptyState.actionLabel?.let { label ->
                        LiveTvButton(emptyState.onAction, pageEntryModifier.focusRequester(recovery)
                            .focusProperties { up = back }.testTag("timeline_recovery"), primary = true, sizeToLabel = true) {
                            Text(stringResource(label))
                        }
                    }
                }
                return@Column
            }
            if (!wide) TimelinePreview(chosen, if (compact) 48.dp else 58.dp, viewportHeight)
            Spacer(Modifier.height(if (wide) 10.dp else 4.dp))
            Box(Modifier.fillMaxWidth().height(1.dp).background(KinnoPetrol.DockTop))
            Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(rowHeading, modifier = Modifier.width(pinned).padding(start = 4.dp),
                    style = MaterialTheme.typography.labelMedium, color = KinnoPetrol.SecondaryText, maxLines = 1)
                TimelineRuler(start, span, nowMillis, Modifier.weight(1f))
            }
            Spacer(Modifier.height(3.dp))
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f).then(pageEntryModifier).focusRequester(grid)
                .onFocusChanged { gridFocused = it.isFocused }
                .onPreviewKeyEvent { key ->
                    if (key.key !in timelineKeys) return@onPreviewKeyEvent false
                    if (key.type == KeyEventType.KeyDown) {
                        val before = if (focusTrace != null && focusTrace.enabled()) {
                            GuideDrawTarget(rowIndex.value, currentIndex.value, windowStart)
                        } else null
                        when (key.key) {
                            Key.DirectionLeft, Key.DirectionRight -> moveHorizontal((key.key == Key.DirectionRight) != rtl)
                            Key.DirectionUp -> if (rowIndex.value > 0) rowId = rows[rowIndex.value - 1].id else back.requestFocus()
                            Key.DirectionDown -> if (rowIndex.value < rows.lastIndex) rowId = rows[rowIndex.value + 1].id
                            else -> Unit
                        }
                        if (before != null) {
                            val after = GuideDrawTarget(rowIndex.value, currentIndex.value, windowStart)
                            if (after != before) focusTrace?.moved(key.nativeKeyEvent.eventTime, after)
                        }
                    }
                    if (key.type == KeyEventType.KeyUp && key.key in timelineConfirmKeys) {
                        chosen.value?.let { (row, programme) -> activate(row, programme) }
                    }
                    true
                }.focusable().semantics {
                    val selected = chosen.value
                    contentDescription = listOfNotNull(selected?.first?.title, selected?.second?.title ?: noProgramme).joinToString(", ")
                    // Native page actions receive TalkBack's localized labels and mirror the visual time axis.
                    if ((if (rtl) end else windowStart - 1) in dataBounds) pageLeft { pageWindow(rtl) }
                    if ((if (rtl) windowStart - 1 else end) in dataBounds) pageRight { pageWindow(!rtl) }
                }.testTag("timeline_grid")) {
                val trackWidth = (maxWidth - pinned).coerceAtLeast(1.dp)
                val rowHeight = (maxHeight / 6).coerceIn(41.dp * scale.coerceAtMost(1.6f), 72.dp * scale.coerceAtMost(1.6f))
                LazyColumn(Modifier.fillMaxSize(), state = list) {
                    itemsIndexed(rows, key = { _, item -> item.id }) { index, item ->
                        val timeline = remember(projection, index, start) { projection.forRow(index, start) }
                        val selectedColumn by remember(rowIndex, currentIndex, index) {
                            derivedStateOf { if (gridFocused && rowIndex.value == index) currentIndex.value else -1 }
                        }
                        Row(Modifier.fillMaxWidth().height(rowHeight), verticalAlignment = Alignment.CenterVertically) {
                            Row(Modifier.width(pinned).fillMaxHeight().padding(end = 7.dp)
                                .drawBehind { drawLine(KinnoPetrol.DockTop, Offset.Zero, Offset(size.width, 0f), 1.dp.toPx()) },
                                horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                                item.logoUrl?.takeIf(String::isNotBlank)?.let { logo ->
                                    AsyncImage(logo, null, Modifier.size(width = 39.dp, height = 26.dp), contentScale = ContentScale.Fit)
                                }
                                Text(item.title, color = KinnoPetrol.Ivory, style = MaterialTheme.typography.labelLarge,
                                    maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 4.dp))
                            }
                            Box(Modifier.width(trackWidth).fillMaxHeight().clipToBounds()) {
                                timeline.forEachIndexed { i, entry ->
                                    val offset = trackWidth * guideTimeFraction(entry.start, start, span)
                                    val right = trackWidth * guideTimeFraction(entry.end, start, span)
                                    val focused = i == selectedColumn
                                    val position = Modifier.offset(x = offset)
                                    TimelineCell(entry, item, i, right - offset,
                                        focused, showTime = wide && rowHeight >= 48.dp,
                                        modifier = if (focused && focusTrace != null) position.drawWithContent {
                                            drawContent()
                                            focusTrace.drawn(index, i, start)
                                        } else position, activate = { activateCell(item, entry) })
                                }
                            }
                        }
                    }
                }
                if (nowMillis in start until end) {
                    // Extend the ruler through the row margins while leaving the programme lettering clear.
                    Box(Modifier.offset(x = pinned + trackWidth * guideTimeFraction(nowMillis, start, span))
                        .width(1.dp).fillMaxHeight().drawBehind {
                            val band = 3.dp.toPx()
                            val centre = size.width / 2f
                            list.layoutInfo.visibleItemsInfo.forEach { item ->
                                val top = item.offset.toFloat()
                                val bottom = top + item.size
                                drawLine(KinnoPetrol.Amber, Offset(centre, top), Offset(centre, top + band), size.width)
                                drawLine(KinnoPetrol.Amber, Offset(centre, bottom - band * 2), Offset(centre, bottom), size.width)
                            }
                        }.testTag("timeline_now"))
                }
            }
        }
    }
}

private val timelineConfirmKeys = setOf(Key.DirectionCenter, Key.Enter, Key.NumPadEnter)
private val timelineKeys = setOf(Key.DirectionLeft, Key.DirectionRight, Key.DirectionUp, Key.DirectionDown) + timelineConfirmKeys

private data class GuideDrawTarget(val row: Int, val column: Int, val windowStart: Long)

/** Benchmark diagnostics use an input uptime and slot indices, never programme or provider data. */
private class GuideFocusTrace {
    private var pending: GuideDrawTarget? = null
    private var eventMillis = 0L

    fun enabled(): Boolean = Build.VERSION.SDK_INT >= 29 && Trace.isEnabled()

    fun moved(time: Long, target: GuideDrawTarget) {
        pending = target
        eventMillis = time
        mark("KinnoGuideFocusInput", target)
    }

    fun drawn(row: Int, column: Int, start: Long) {
        val target = pending ?: return
        if (target.row != row || target.column != column || target.windowStart != start) return
        pending = null
        if (enabled()) mark("KinnoGuideFocusDraw", target)
    }

    private fun mark(label: String, target: GuideDrawTarget) {
        Trace.beginSection("$label e=$eventMillis r=${target.row} c=${target.column}")
        Trace.endSection()
    }
}

private fun guideTimeFraction(time: Long, start: Long, span: Long): Float =
    ((time - start).toDouble() / span).toFloat().coerceIn(0f, 1f)

@Composable
private fun guideDate(time: Long): String {
    val locale = LocalConfiguration.current.locales[0]
    val zone = TimeZone.getDefault()
    return remember(time, locale, zone) {
        val pattern = android.text.format.DateFormat.getBestDateTimePattern(locale, "EEEEdMMMM")
        SimpleDateFormat(pattern, locale).apply { timeZone = zone }.format(Date(time))
    }
}

@Composable
private fun TimelineRuler(start: Long, span: Long, now: Long, modifier: Modifier) {
    val showNow = now in start until start + span
    val ticks = ((span - 1) / GUIDE_TICK).toInt() + 1
    Layout(modifier = modifier.heightIn(min = 23.dp).testTag("timeline_ruler"), content = {
        if (showNow) {
            Text(stringResource(R.string.programme_timeline_now_time, stringResource(R.string.livetv_now), clockTime(now)),
                style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = KinnoPetrol.Amber,
                maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("timeline_now_label"))
        }
        repeat(ticks) { index ->
            Text(clockTime(start + index * GUIDE_TICK), style = MaterialTheme.typography.labelMedium, color = KinnoPetrol.SecondaryText,
                maxLines = 1, softWrap = false, modifier = Modifier.testTag("timeline_tick_$index"))
        }
    }) { children, constraints ->
        val width = constraints.maxWidth
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val labels = children.map { it.measure(loose) }
        val height = constraints.constrainHeight(labels.maxOf { it.height })
        val marker = if (showNow) labels.first() else null
        val markerX = marker?.let {
            (width * guideTimeFraction(now, start, span) - it.width / 2f).roundToInt().coerceIn(0, width - it.width)
        } ?: 0
        val gap = 5.dp.roundToPx()
        layout(width, height) {
            marker?.placeRelative(markerX, (height - marker.height) / 2)
            var previousEnd = -gap
            repeat(ticks) { index ->
                val label = labels[index + if (showNow) 1 else 0]
                val x = (width * guideTimeFraction(start + index * GUIDE_TICK, start, span)).roundToInt()
                val right = x + label.width
                if (x >= previousEnd + gap && right <= width &&
                    (marker == null || right + gap <= markerX || x >= markerX + marker.width + gap)) {
                    label.placeRelative(x, (height - label.height) / 2)
                    previousEnd = right
                }
            }
        }
    }
}

@Composable
private fun TimelineCell(cell: GuideCell, row: GuideRow, index: Int, width: Dp, focused: Boolean, showTime: Boolean,
                         modifier: Modifier, activate: () -> Unit) {
    val label = cell.program?.title ?: stringResource(R.string.livetv_no_programme)
    val shape = RoundedCornerShape(4.dp)
    Box(modifier.width(width).fillMaxHeight().padding(end = minOf(2.dp, width / 3), bottom = 3.dp)
        .background(if (focused) KinnoPetrol.Ivory else if (cell.program != null) KinnoPetrol.DockBottom else Color(0xFF122329), shape)
        .focusProperties { canFocus = false }.clickable(interactionSource = remember { MutableInteractionSource() },
            indication = null, role = Role.Button, onClick = activate)
        .semantics { selected = focused; contentDescription = "${row.title}, $label" }.testTag("timeline_cell_${row.id}_$index")
        .clipToBounds(), contentAlignment = Alignment.CenterStart) {
        if (width >= 18.dp) Column(Modifier.padding(horizontal = minOf(8.dp, width / 10))) {
            val programme = cell.program
            if (showTime && programme != null && width >= 86.dp) {
                Text(clockTime(programme.startMillis), color = if (focused) KinnoPetrol.DockTop else KinnoPetrol.SecondaryText,
                    style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
            }
            Text(label, color = if (focused) KinnoPetrol.Ground else if (programme == null) KinnoPetrol.SecondaryText else KinnoPetrol.Ivory,
                style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun TimelinePreview(selection: State<Pair<GuideRow, GuideEntry?>?>, standardHeight: Dp, viewportHeight: Dp, wide: Boolean = false) {
    val (row, entry) = selection.value ?: return
    val context = LocalContext.current
    val typography = MaterialTheme.typography
    val density = LocalDensity.current
    val summary = entry?.description?.takeIf(String::isNotBlank)
    val titleStyle = if (wide) typography.headlineSmall.copy(lineHeight = 24.sp) else typography.titleMedium
    val titleLine = with(density) { titleStyle.lineHeight.toDp() }
    val twoLines = titleLine + with(density) { typography.labelMedium.lineHeight.toDp() } + 2.dp
    val threeLines = twoLines + with(density) { typography.bodySmall.lineHeight.toDp() }
    val height = maxOf(standardHeight, minOf(if (summary != null) threeLines else twoLines, viewportHeight * 0.33f))
    val showTime = height >= twoLines
    val showSummary = summary != null && height >= threeLines
    val imageHeight = with(density) { (height - 4.dp).roundToPx().coerceAtLeast(1) }
    val art = entry?.imageUrl?.takeIf(String::isNotBlank)
    var settledArt by remember(art) { mutableStateOf<String?>(null) }
    LaunchedEffect(art) {
        if (art != null) {
            delay(260)
            settledArt = art
        }
    }
    Row(Modifier.fillMaxWidth().height(height).testTag("timeline_preview"), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        val title = entry?.title ?: row.title
        val time = entry?.let {
            if (it.endMillis != null) "${clockTime(it.startMillis)} – ${clockTime(it.endMillis)}" else clockTime(it.startMillis)
        }
        val metadata = if (time != null) "$time  ·  ${row.title}" else stringResource(R.string.livetv_no_programme)
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) {
            contentDescription = listOfNotNull(title, metadata, summary).joinToString(". ")
        }.testTag("timeline_preview_info")) {
            Text(title, color = KinnoPetrol.Ivory, style = titleStyle, fontWeight = FontWeight.SemiBold,
                maxLines = if (height >= twoLines + titleLine) 2 else 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("timeline_preview_title"))
            if (showTime) Text(metadata, color = KinnoPetrol.SecondaryText, style = typography.labelMedium,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("timeline_preview_time"))
            if (showSummary) Text(summary.orEmpty(), color = KinnoPetrol.Ivory, style = typography.bodySmall,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.layout { measurable, constraints ->
                    // The fixed preview gives the selected title and airtime priority over its synopsis.
                    if (constraints.maxHeight < typography.bodySmall.lineHeight.roundToPx()) layout(0, 0) {}
                    else {
                        val line = measurable.measure(constraints)
                        layout(line.width, line.height) { line.placeRelative(0, 0) }
                    }
                }.testTag("timeline_preview_summary"))
        }
        if (art != null) {
            Box(Modifier.height(height - 4.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(6.dp))
                .background(KinnoPetrol.DockBottom),
                contentAlignment = Alignment.Center) {
                var hasLogo by remember(row.logoUrl) { mutableStateOf(false) }
                if (!hasLogo) Text(row.title.take(1), color = KinnoPetrol.SecondaryText, style = MaterialTheme.typography.titleMedium)
                row.logoUrl?.let { logo ->
                    val request = remember(context, logo) { ImageRequest.Builder(context).data(logo)
                        .networkCachePolicy(CachePolicy.DISABLED).build() }
                    AsyncImage(request, null, Modifier.fillMaxSize().padding(5.dp), contentScale = ContentScale.Fit,
                        onSuccess = { hasLogo = true }, onError = { hasLogo = false })
                }
                settledArt?.let { url ->
                    val request = remember(context, url, imageHeight) { ImageRequest.Builder(context).data(url)
                        .size(imageHeight * 16 / 9, imageHeight).build() }
                    AsyncImage(request, null, Modifier.fillMaxSize().testTag("timeline_selected_artwork"), contentScale = ContentScale.Crop)
                }
            }
        }
    }
}
