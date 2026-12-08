// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ui.mindmap

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import java.util.Locale
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.key
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.zIndex
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sovereign.lexiforge.data.studio.MapNodeEntity
import com.sovereign.lexiforge.data.studio.MapNodeId
import com.sovereign.lexiforge.studio.BeatStatus
import com.sovereign.lexiforge.studio.FlowPattern
import com.sovereign.lexiforge.ui.theme.DoubletCoral
import com.sovereign.lexiforge.ui.theme.HairlineBorder
import com.sovereign.lexiforge.ui.theme.InkMuted
import com.sovereign.lexiforge.ui.theme.InkPrimary
import com.sovereign.lexiforge.ui.theme.LivingGold
import com.sovereign.lexiforge.ui.theme.ObsidianBg
import com.sovereign.lexiforge.ui.theme.OntologyEmerald
import com.sovereign.lexiforge.ui.theme.RhymeCyan
import com.sovereign.lexiforge.ui.theme.SlateSurface
import com.sovereign.lexiforge.ui.theme.SlantViolet
import com.sovereign.lexiforge.voice.SoundscapeManager
import com.sovereign.lexiforge.ui.components.ExpandableSectionCard
import com.sovereign.lexiforge.util.PerfTrace
import kotlin.math.floor
import kotlin.math.roundToInt

@Composable
fun MindMapStudioScreen(
    vm: StudioViewModel,
    soundscape: SoundscapeManager,
    onSpeakText: (String) -> Unit,
    // GX-P1: transform gestures tag JankStats frames "Gesture=active".
    onGestureActive: () -> Unit = {},
) {
    val state by vm.uiState.collectAsStateWithLifecycle()
    // P5: the sealed UiState is resolved exhaustively here — Loading shows
    // the (empty) map, Ready shows it, Error shows it plus the banner.
    // No `else`: a new variant breaks the build here. The rest of the body
    // reads the resolved content, never the variants. (This screen never
    // used `isLoading`: the initial load renders the empty map, as before.)
    // `when (val s = state)`: `state` is a delegated property, which
    // the compiler will not smart-cast — the fresh local `s` it is.
    val (content, errorMessage) = when (val s = state) {
        is StudioViewModel.UiState.Loading -> s.content to null
        is StudioViewModel.UiState.Ready -> s to null
        is StudioViewModel.UiState.Error -> s.content to s.message
    }
    val haptic = LocalHapticFeedback.current
    var scale by remember { mutableFloatStateOf(0.55f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    var draggingId by remember { mutableStateOf<MapNodeId?>(null) }
    var dragDelta by remember { mutableStateOf(Offset.Zero) }
    var dragOrigin by remember { mutableStateOf(Offset.Zero) }
    val density = LocalDensity.current

    fun screenPosition(node: MapNodeEntity): Offset {
        val live = if (draggingId == node.id) dragOrigin + dragDelta / scale else Offset(node.x, node.y)
        return live * scale + pan
    }

    // Q1 (GX-P4): world-space position — the same live-drag math as
    // screenPosition, without the pan/zoom transform. Edge paths are built
    // in these coordinates and the transform is applied once, in Draw, by
    // withTransform (see the drawWithCache block below).
    fun worldPosition(node: MapNodeEntity): Offset {
        return if (draggingId == node.id) dragOrigin + dragDelta / scale else Offset(node.x, node.y)
    }

    fun edgeColor(type: String): Color = when (type.lowercase(Locale.ROOT)) {
        "seed" -> LivingGold
        "rhyme", "rhymes" -> RhymeCyan
        "syn", "synonym", "synonyms" -> OntologyEmerald
        "root", "root cousins" -> LivingGold
        else -> SlantViolet
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Text("Poem & Song Mind Map Studio", color = LivingGold, fontWeight = FontWeight.Bold)
        // SW-l11: errors render in the error colour and weight, distinct
        // from the muted-grey info text elsewhere on this screen.
        errorMessage?.let { Text("Error: $it", color = DoubletCoral, fontWeight = FontWeight.SemiBold) }
        Spacer(Modifier.height(8.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = content.draftWord,
                onValueChange = vm::onDraftWordChange,
                label = { Text("Word to pin") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            Button(
                onClick = vm::addNode,
                colors = ButtonDefaults.buttonColors(containerColor = LivingGold, contentColor = ObsidianBg),
            ) { Text("Pin") }
        }

        Spacer(Modifier.height(8.dp))
        Card(
            colors = CardDefaults.cardColors(containerColor = SlateSurface),
            border = BorderStroke(1.dp, HairlineBorder),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth().height(340.dp).clip(RoundedCornerShape(16.dp)),
        ) {
            Box(
                Modifier.fillMaxSize().clip(RoundedCornerShape(16.dp))
                    .pointerInput(Unit) {
                        detectTransformGestures { centroid, drag, zoom, _ ->
                            // PF-1 (PF-M1): one slice per pan/zoom gesture
                            // event, so Perfetto shows the per-frame cost of
                            // the gesture path (G1-1's drawWithCache
                            // invalidation is measured here, fixed in Q1).
                            PerfTrace.section("LexiForge.mindmap.gesture") {
                                onGestureActive()
                                if (draggingId == null) {
                                    val nextScale = (scale * zoom).coerceIn(0.25f, 2f)
                                    pan = centroid - (centroid - pan) * (nextScale / scale) + drag
                                    scale = nextScale
                                }
                            }
                        }
                    },
            ) {
                // Q1 (GX-P4, amending audit #4 Q1): edge paths live in world
                // coordinates and the pan/zoom transform is applied once, in
                // Draw, by withTransform — so the cache is keyed on
                // nodes/edges/draggingId only and never rebuilds from scale,
                // pan, or the live drag delta during a gesture. Placement
                // decision (Pack 5 §5.1): Q1's withTransform, NOT the lambda
                // graphicsLayer alternative — stacking both would
                // double-apply the transform, and withTransform keeps the
                // draw-space and layout-space (node-card screenPosition)
                // math in the same coordinates. The dot grid is drawn in
                // world space too (32px world step); its screen positions
                // are identical to before (pan.x % dotStep alignment).
                // The live-dragged node's edges are the only per-frame
                // paths: they are rebuilt into one hoisted reusable Path
                // via rewind() inside onDrawWithContent, never allocated.
                val edgeStroke = remember { Stroke(3f) }
                val liveDragPath = remember { Path() }
                Box(
                    Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) {
                            detectTapGestures(onTap = { vm.collapseNode() })
                        }
                        .drawWithCache {
                            val byId = content.nodes.associateBy { it.id }
                            val dragging = draggingId
                            // Edges not touching the dragged node: built once
                            // in world coordinates. worldPosition reads
                            // dragOrigin/dragDelta only for the dragged node,
                            // which is excluded here, so the cache reads
                            // nodes/edges/draggingId and nothing gesture-live.
                            val edgePaths = content.edges.mapNotNull { edge ->
                                if (dragging != null && (edge.srcNodeId == dragging || edge.dstNodeId == dragging)) {
                                    return@mapNotNull null
                                }
                                val from = byId[edge.srcNodeId]?.let { worldPosition(it) } ?: return@mapNotNull null
                                val to = byId[edge.dstNodeId]?.let { worldPosition(it) } ?: return@mapNotNull null
                                val control = Offset((from.x + to.x) / 2f, (from.y + to.y) / 2f - 60f)
                                Path().apply {
                                    moveTo(from.x, from.y)
                                    cubicTo(control.x, control.y, control.x, control.y, to.x, to.y)
                                } to edgeColor(edge.edgeType)
                            }
                            val dotColor = HairlineBorder.copy(alpha = 0.35f)
                            onDrawWithContent {
                                withTransform({
                                    translate(pan.x, pan.y)
                                    scale(scale, scale)
                                }) {
                                    // Dot grid in world coordinates. Visible
                                    // world span from pan/scale; the 6px
                                    // screen-step cutoff is unchanged.
                                    if (32f * scale > 6f) {
                                        val dotStep = 32f
                                        val left = -pan.x / scale
                                        val top = -pan.y / scale
                                        val right = (size.width - pan.x) / scale
                                        val bottom = (size.height - pan.y) / scale
                                        var x = floor(left / dotStep) * dotStep
                                        while (x < right) {
                                            var y = floor(top / dotStep) * dotStep
                                            while (y < bottom) {
                                                drawCircle(dotColor, 1.4f, Offset(x, y))
                                                y += dotStep
                                            }
                                            x += dotStep
                                        }
                                    }
                                    edgePaths.forEach { (path, color) ->
                                        drawPath(path, color, style = edgeStroke)
                                    }
                                    // Live-drag edge(s): rebuilt per frame
                                    // into the hoisted path (rewind, no
                                    // allocation) and drawn in the same
                                    // transform. Reads here are per-draw, not
                                    // cache keys — the cache stays stable
                                    // while the card is dragged.
                                    val dragId = draggingId
                                    if (dragId != null) {
                                        content.edges.forEach { edge ->
                                            if (edge.srcNodeId != dragId && edge.dstNodeId != dragId) return@forEach
                                            val from = byId[edge.srcNodeId]?.let { worldPosition(it) } ?: return@forEach
                                            val to = byId[edge.dstNodeId]?.let { worldPosition(it) } ?: return@forEach
                                            val control = Offset((from.x + to.x) / 2f, (from.y + to.y) / 2f - 60f)
                                            liveDragPath.rewind()
                                            liveDragPath.moveTo(from.x, from.y)
                                            liveDragPath.cubicTo(control.x, control.y, control.x, control.y, to.x, to.y)
                                            drawPath(liveDragPath, edgeColor(edge.edgeType), style = edgeStroke)
                                        }
                                    }
                                }
                            }
                        },
                ) {}

                // Like the Root Map labels, cards stay legible while their board anchors zoom.
                content.nodes.forEach { node ->
                    key(node.id) {
                        // PF-m3: the card position derives from pan/scale and
                        // the drag state — without this, every drag frame
                        // recomputed every card's position (screenPosition
                        // reads dragDelta, so the whole screen subscribed to
                        // it). derivedStateOf scopes the reads per card: a
                        // non-dragged card's calculation never reads
                        // dragDelta/dragOrigin, so it does not recompute
                        // while another card is dragged. The current node is
                        // resolved from the collected state inside the
                        // calculation, so a VM move still invalidates it.
                        val position by remember {
                            derivedStateOf {
                                val nodes = when (val s = state) {
                                    is StudioViewModel.UiState.Loading -> s.content.nodes
                                    is StudioViewModel.UiState.Ready -> s.nodes
                                    is StudioViewModel.UiState.Error -> s.content.nodes
                                }
                                val current = nodes.firstOrNull { it.id == node.id } ?: node
                                screenPosition(current)
                            }
                        }
                        var widthPx by remember { mutableFloatStateOf(with(density) { 152.dp.toPx() }) }
                        val currentNode by rememberUpdatedState(node)
                        val headerHalfHeight = with(density) { 24.dp.toPx() }
                        StudioNodeCard(
                            node = node,
                            expanded = content.expandedNodeId == node.id,
                            accent = edgeColor(node.nodeType),
                            onToggle = {
                                vm.toggleNode(node.id)
                                soundscape.playNodeBloom(1)
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            },
                            onQuickSpawn = { vm.quickSpawn(node.id, it) },
                            onSpeak = { onSpeakText(node.label) },
                            onDelete = { vm.deleteNode(node.id) },
                            modifier = Modifier
                                .zIndex(if (content.expandedNodeId == node.id || draggingId == node.id) 1f else 0f)
                                .offset { IntOffset((position.x - widthPx / 2f).roundToInt(), (position.y - headerHalfHeight).roundToInt()) }
                                .onSizeChanged { widthPx = it.width.toFloat() },
                            dragModifier = Modifier.pointerInput(node.id) {
                                detectDragGestures(
                                    onDragStart = {
                                        draggingId = node.id
                                        dragOrigin = Offset(currentNode.x, currentNode.y)
                                        dragDelta = Offset.Zero
                                    },
                                    onDrag = { change, amount ->
                                        // PF-1 (PF-M1): node-drag slice, same
                                        // gesture-path measurement as the
                                        // pan/zoom slice above.
                                        PerfTrace.section("LexiForge.mindmap.nodeDrag") {
                                            onGestureActive()
                                            change.consume()
                                            dragDelta += amount
                                        }
                                    },
                                    onDragEnd = {
                                        val next = dragOrigin + dragDelta / scale
                                        vm.moveNode(node.id, next.x, next.y)
                                        draggingId = null
                                        dragDelta = Offset.Zero
                                    },
                                    onDragCancel = {
                                        draggingId = null
                                        dragDelta = Offset.Zero
                                    },
                                )
                            },
                        )
                    }
                }

                if (content.nodes.isEmpty()) {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = SlateSurface.copy(alpha = 0.92f)),
                        modifier = Modifier.align(Alignment.Center).padding(24.dp),
                    ) {
                        Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("Your mind map is empty", color = LivingGold, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(4.dp))
                            Text("Pin a word above to plant the seed node.", color = InkMuted, fontSize = 12.sp)
                        }
                    }
                }

                Text(
                    "Tap + to expand · drag cards · pinch & pan",
                    color = InkMuted,
                    fontSize = 10.sp,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(6.dp),
                )
            }
        }

        Spacer(Modifier.height(8.dp))
        PocketAndFlowCard(vm)
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = content.lyrics,
                onValueChange = vm::onLyricsChange,
                label = { Text("Lyric / Poem Scratchpad (saved to studio.db)") },
                modifier = Modifier.weight(1f),
                minLines = 3,
            )
            Card(colors = CardDefaults.cardColors(containerColor = SlateSurface)) {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("${content.syllableCount}", color = RhymeCyan, fontWeight = FontWeight.Bold)
                    Text(if (content.estimatedWords > 0) "syllables (est.)" else "syllables", color = InkMuted, fontSize = 10.sp)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        val speaking by vm.isSpeaking.collectAsStateWithLifecycle()
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { onSpeakText(content.lyrics) },
                enabled = content.lyrics.isNotBlank(),
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 8.dp),
                colors = ButtonDefaults.buttonColors(containerColor = LivingGold, contentColor = ObsidianBg),
            ) { Text("Read Cadence", maxLines = 1, softWrap = false) }
            Button(
                onClick = vm::spitFlow,
                enabled = content.flowLine.isNotBlank() && content.flowAnalysis != null,
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 8.dp),
                colors = ButtonDefaults.buttonColors(containerColor = LivingGold, contentColor = ObsidianBg),
            ) { Text("Spit Flow", maxLines = 1, softWrap = false) }
        }
        if (speaking) TextButton(onClick = vm::stopSpeech) { Text("Stop Speech") }
    }

}

@Composable
private fun StudioNodeCard(
    node: MapNodeEntity,
    expanded: Boolean,
    accent: Color,
    onToggle: () -> Unit,
    onQuickSpawn: (QuickSpawnAction) -> Unit,
    onSpeak: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier,
    dragModifier: Modifier,
) {
    val configuration = LocalViewConfiguration.current
    val smallSlop = remember(configuration) {
        object : ViewConfiguration by configuration {
            override val touchSlop = configuration.touchSlop * 0.5f
        }
    }
    CompositionLocalProvider(LocalViewConfiguration provides smallSlop) {
        Surface(
            modifier = modifier.width(152.dp).then(dragModifier),
            shape = CutCornerShape(12.dp),
            color = SlateSurface,
            border = BorderStroke(1.dp, accent),
        ) {
            Column {
                Row(
                    Modifier.fillMaxWidth().height(48.dp)
                        .semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" }
                        .clickable(onClickLabel = if (expanded) "Collapse ${node.label}" else "Expand ${node.label}", onClick = onToggle)
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(node.label, color = accent, fontWeight = FontWeight.Bold, fontSize = 13.sp, modifier = Modifier.weight(1f), maxLines = 2)
                    Text(if (expanded) "−" else "+", color = accent, fontWeight = FontWeight.Bold)
                }
                AnimatedVisibility(visible = expanded) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)) {
                        QuickSpawnAction.entries.forEach { action ->
                            TextButton(onClick = { onQuickSpawn(action) }, modifier = Modifier.fillMaxWidth().height(34.dp), contentPadding = PaddingValues(0.dp)) {
                                Text(action.label, color = accent, maxLines = 1)
                            }
                        }
                        TextButton(onClick = onSpeak, modifier = Modifier.fillMaxWidth().height(34.dp), contentPadding = PaddingValues(0.dp)) { Text("Speak", color = InkPrimary) }
                        TextButton(onClick = onDelete, modifier = Modifier.fillMaxWidth().height(34.dp), contentPadding = PaddingValues(0.dp)) { Text("Delete", color = DoubletCoral) }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PocketAndFlowCard(vm: StudioViewModel) {
    val state by vm.uiState.collectAsStateWithLifecycle()
    // P5: exhaustive resolution; this card only needs the content — the
    // error banner lives on the main screen. `when (val s = state)`:
    // `state` is a delegated property, which the compiler will not
    // smart-cast — the fresh local `s` it is.
    val content: StudioViewModel.UiState.Ready = when (val s = state) {
        is StudioViewModel.UiState.Loading -> s.content
        is StudioViewModel.UiState.Ready -> s
        is StudioViewModel.UiState.Error -> s.content
    }
    val running by vm.metronomeRunning.collectAsStateWithLifecycle()
    val metronomeBeat by vm.metronomeBeat.collectAsStateWithLifecycle()
    val speechBeat by vm.activeBeatIndex.collectAsStateWithLifecycle()
    val sfxEnabled by vm.sfxEnabled.collectAsStateWithLifecycle()
    val activeBeat = if (speechBeat >= 0) speechBeat else metronomeBeat
    ExpandableSectionCard(title = "Pocket & Flow") {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = vm::toggleMetronome, modifier = Modifier.weight(1f), contentPadding = PaddingValues(4.dp)) {
                Text(if (running) "Stop" else "Play", maxLines = 1, softWrap = false)
            }
            TextButton(onClick = { vm.setBpm(content.bpm - 5) }, modifier = Modifier.weight(1f), contentPadding = PaddingValues(4.dp)) { Text("−5") }
            Text("${content.bpm} BPM", color = InkPrimary, maxLines = 1, modifier = Modifier.weight(1.5f), textAlign = TextAlign.Center)
            TextButton(onClick = { vm.setBpm(content.bpm + 5) }, modifier = Modifier.weight(1f), contentPadding = PaddingValues(4.dp)) { Text("+5") }
            TextButton(onClick = vm::tapTempo, modifier = Modifier.weight(1f), contentPadding = PaddingValues(4.dp)) { Text("Tap") }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            content.flowPattern.beats.forEachIndexed { index, target ->
                val slot = content.flowAnalysis?.slots?.getOrNull(index)
                val accent = when {
                    activeBeat == index -> LivingGold
                    slot?.status == BeatStatus.OVER -> DoubletCoral
                    slot?.status == BeatStatus.LOCKED -> OntologyEmerald
                    else -> InkMuted
                }
                Card(
                    colors = CardDefaults.cardColors(containerColor = accent.copy(alpha = 0.12f)),
                    border = BorderStroke(1.dp, accent),
                    modifier = Modifier.weight(1f)
                        .semantics { contentDescription = "Beat ${index + 1}, target $target, actual ${slot?.actualSyllables ?: 0}, ${slot?.status ?: "loading"}" }
                        .clickable { vm.cycleBeat(index) },
                ) {
                    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("B${index + 1}", color = accent, fontSize = 11.sp)
                        Text("$target", color = accent, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                        Text("${slot?.actualSyllables ?: "–"}/$target", color = accent, fontSize = 11.sp)
                    }
                }
            }
        }
        // FlowRow allows whole chips to move on narrow displays, never the chip label.
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            FlowPattern.PRESETS.forEach { pattern ->
                FilterChip(
                    selected = content.flowPattern.beats == pattern.beats,
                    onClick = { vm.selectFlowPattern(pattern) },
                    label = { Text(pattern.name, maxLines = 1, softWrap = false, fontSize = 11.sp) },
                )
            }
        }
        Text("Last lyric line · tap a pad to change its target", color = InkMuted, fontSize = 10.sp)
        if (!sfxEnabled) Text("Metronome is muted by the SFX setting.", color = InkMuted, fontSize = 10.sp)
        Text("TTS timing is approximate; long chunks may overrun a beat.", color = InkMuted, fontSize = 10.sp)
    }
}
