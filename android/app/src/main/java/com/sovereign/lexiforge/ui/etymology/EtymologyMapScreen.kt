// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ui.etymology

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sovereign.lexiforge.R
import com.sovereign.lexiforge.data.lexicon.EtymologyNode
import com.sovereign.lexiforge.data.lexicon.EtymologyNodeId
import com.sovereign.lexiforge.ui.mindmap.StudioViewModel
import com.sovereign.lexiforge.ui.theme.HairlineBorder
import com.sovereign.lexiforge.ui.theme.InkMuted
import com.sovereign.lexiforge.ui.theme.InkPrimary
import com.sovereign.lexiforge.ui.theme.LivingGold
import com.sovereign.lexiforge.ui.theme.OntologyEmerald
import com.sovereign.lexiforge.ui.theme.RhymeCyan
import com.sovereign.lexiforge.ui.theme.SlantViolet
import com.sovereign.lexiforge.ui.theme.SlateSurface
import com.sovereign.lexiforge.voice.SoundscapeManager
import com.sovereign.lexiforge.ui.components.ExpandableSectionCard
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private val SEED_NODE_ID = EtymologyNodeId(-1)

// GX-m6 (Q3): era-ring radii hoisted out of the per-frame Canvas draw —
// the old code allocated listOf(50f, 100f, 150f, 200f) on every frame.
private val ERA_RADII = floatArrayOf(50f, 100f, 150f, 200f)

private data class CanvasNode(
    val node: EtymologyNode,
    val position: Offset,
    val isAncestor: Boolean,
    val parentId: EtymologyNodeId? = null,
)

// Room around the outermost nodes so labels and era crests stay on-canvas too.
// Labels sit ~18dp below a node and crests ~28dp above it; 88px covers both
// up to ~3x density, plus the node radius itself.
// (M14: deep chains used to render off-canvas with no auto-fit.)
private const val CONTENT_PADDING_PX = 88f
private const val MIN_SCALE = 0.25f
private const val MAX_SCALE = 2.5f

private data class ContentBounds(val minX: Float, val minY: Float, val maxX: Float, val maxY: Float)

/** Bounding box of the laid-out graph at scale 1, pan zero, padded for labels/crests. */
private fun contentBounds(
    width: Float,
    height: Float,
    seedWord: String,
    ancestors: List<EtymologyNode>,
    blooms: Map<EtymologyNodeId, List<EtymologyNode>>,
): ContentBounds {
    val points = layoutNodes(width, height, 1f, Offset.Zero, seedWord, ancestors, blooms)
    var minX = Float.MAX_VALUE
    var minY = Float.MAX_VALUE
    var maxX = -Float.MAX_VALUE
    var maxY = -Float.MAX_VALUE
    points.forEach { point ->
        minX = minX.coerceAtMost(point.position.x)
        minY = minY.coerceAtMost(point.position.y)
        maxX = maxX.coerceAtLeast(point.position.x)
        maxY = maxY.coerceAtLeast(point.position.y)
    }
    return ContentBounds(
        minX - CONTENT_PADDING_PX,
        minY - CONTENT_PADDING_PX,
        maxX + CONTENT_PADDING_PX,
        maxY + CONTENT_PADDING_PX,
    )
}

/**
 * Scale + pan that fit the whole laid-out graph inside the canvas, centred.
 * Never zooms in past 1x: a bare seed node is already legible at 1x.
 */
private fun fitToContent(bounds: ContentBounds, width: Float, height: Float): Pair<Float, Offset> {
    val contentW = (bounds.maxX - bounds.minX).coerceAtLeast(1f)
    val contentH = (bounds.maxY - bounds.minY).coerceAtLeast(1f)
    val fitScale = (width / contentW).coerceAtMost(height / contentH).coerceAtMost(1f).coerceIn(MIN_SCALE, 1f)
    val centerX = (bounds.minX + bounds.maxX) / 2f
    val centerY = (bounds.minY + bounds.maxY) / 2f
    // layoutNodes places the unit layout around (width/2, height/2) and pan shifts
    // it, so centring the content means offsetting its centre back to the canvas centre.
    return fitScale to Offset((width / 2f - centerX) * fitScale, (height / 2f - centerY) * fitScale)
}

/**
 * Clamp pan so the content can never be panned off-screen: each axis keeps the
 * padded content box inside the canvas (with an 8px margin). When the content
 * is wider than the canvas the range flips, so the user can pan across the
 * whole span but never push it fully past either edge.
 */
private fun clampPan(pan: Offset, scale: Float, bounds: ContentBounds, width: Float, height: Float): Offset {
    return Offset(
        clampPanAxis(pan.x, scale, bounds.minX, bounds.maxX, width),
        clampPanAxis(pan.y, scale, bounds.minY, bounds.maxY, height),
    )
}

private fun clampPanAxis(pan: Float, scale: Float, min: Float, max: Float, size: Float): Float {
    val center = size / 2f
    val margin = 8f
    // Screen position of the min edge is center + pan + (min - center) * scale;
    // keeping it >= margin gives the lower pan bound, and keeping the max edge
    // <= size - margin gives the upper bound.
    val lo = margin - center - (min - center) * scale
    val hi = size - margin - center - (max - center) * scale
    return pan.coerceIn(lo.coerceAtMost(hi), lo.coerceAtLeast(hi))
}

@Composable
fun EtymologyMapScreen(
    vm: EtymologyViewModel,
    studioVm: StudioViewModel,
    soundscape: SoundscapeManager,
    onOpenDossier: (String) -> Unit,
    // GX-P1: transform gestures tag JankStats frames "Gesture=active".
    onGestureActive: () -> Unit = {},
    // GX-m10: system reduce-motion (ANIMATOR_DURATION_SCALE == 0) — the
    // bloom pulse below is skipped outright.
    reduceMotion: Boolean = false,
) {
    val state by vm.uiState.collectAsStateWithLifecycle()
    // P5: the sealed UiState is resolved exhaustively here — Loading shows
    // the seed being traced, Ready shows the chain, Error shows the seed
    // plus the message. No `else`: a new variant breaks the build here.
    // The rest of the body reads the resolved content, never the variants.
    // `when (val s = state)`: `state` is a delegated property, which
    // the compiler will not smart-cast — the fresh local `s` it is.
    val (content, showLoading, errorMessage) = when (val s = state) {
        is EtymologyViewModel.UiState.Loading -> Triple(s.content, true, null)
        is EtymologyViewModel.UiState.Ready -> Triple(s, false, null)
        is EtymologyViewModel.UiState.Error -> Triple(s.content, false, s.message)
    }
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    var scale by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    val ancestors = content.nodes.sortedBy { it.depth }
    val pulse = remember { Animatable(1f) }

    LaunchedEffect(content.bloomedCousins.size) {
        // GX-m10: no decorative pulse when the system reduce-motion
        // setting is on.
        if (!reduceMotion && content.bloomedCousins.isNotEmpty()) {
            pulse.animateTo(1.28f, spring(stiffness = 420f, dampingRatio = 0.45f))
            pulse.animateTo(1f, spring(stiffness = 260f, dampingRatio = 0.7f))
        }
    }

    val width = canvasSize.width.toFloat().coerceAtLeast(1f)
    val height = canvasSize.height.toFloat().coerceAtLeast(1f)

    // Layout is computed once per composition and reused by hit-testing,
    // the canvas draw and the label overlay (previously it was rebuilt
    // 3-4x per composition, twice per tap). Keys cover every input.
    val points = remember(content.seedWord, ancestors, content.bloomedCousins, scale, pan, width, height) {
        layoutNodes(width, height, scale, pan, content.seedWord, ancestors, content.bloomedCousins)
    }
    // The tap gesture detector is keyed on a subset of the layout inputs,
    // so hit-testing reads the latest layout through updated state rather
    // than a stale captured list.
    val latestPoints by rememberUpdatedState(points)

    // Ring strokes are hoisted out of the per-frame canvas draw.
    val eraRingStroke = remember { Stroke(2f) }
    val selectedRingStroke = remember { Stroke(3f) }

    // Q3 (GX-P5, g1-2): ContentBounds is scale/pan-independent (it lays out
    // at scale 1, pan zero), so memoize it once per node set instead of
    // calling layoutNodes from the gesture handler on every event.
    val bounds = remember(width, height, content.seedWord, ancestors, content.bloomedCousins) {
        contentBounds(width, height, content.seedWord, ancestors, content.bloomedCousins)
    }

    // Q3 (GX-P5, G1-3): lemma labels are static, non-interactive text, so
    // they move into the Canvas via rememberTextMeasurer + drawText (Pack 3
    // §3.3 — cite this, NOT the 10-pack decoder: its drawText row was
    // dropped, H-GX-9). Layouts are cached per node id, keyed on the node
    // set only — never on scale/pan, so pan/zoom costs zero Composition
    // or Layout passes for labels. The 68 dp cap + ellipsis survive the
    // move (cached TextLayoutResult per lemma, as Q3 specifies).
    val textMeasurer = rememberTextMeasurer()
    val labelWidthPx = with(density) { 68.dp.toPx() }
    val labelDyAncestorPx = with(density) { 18.dp.toPx() }
    val labelDyCousinPx = with(density) { 12.dp.toPx() }
    val labelLayouts = remember(content.seedWord, ancestors, content.bloomedCousins) {
        val layouts = mutableMapOf<EtymologyNodeId, TextLayoutResult>()
        fun measure(node: EtymologyNode, isAncestor: Boolean) {
            layouts[node.id] = textMeasurer.measure(
                text = AnnotatedString(node.lemma),
                style = TextStyle(
                    color = if (isAncestor) InkPrimary else OntologyEmerald,
                    fontSize = 10.sp,
                ),
                constraints = Constraints(maxWidth = labelWidthPx.roundToInt()),
                overflow = TextOverflow.Ellipsis,
                softWrap = false,
                maxLines = 1,
            )
        }
        measure(
            EtymologyNode(SEED_NODE_ID, 0, "seed", "en", "Modern English", content.seedWord, null, null),
            isAncestor = true,
        )
        ancestors.forEach { measure(it, isAncestor = true) }
        content.bloomedCousins.values.flatten().forEach { measure(it, isAncestor = false) }
        layouts
    }

    // Q3 (GX-P5, g1-1): O(1) parent lookup — the old draw block did a
    // points.firstOrNull per node per frame (O(n^2)).
    val positionsById = remember(points) {
        points.associate { it.node.id to it.position }
    }

    // M14 auto-fit: whenever a new lineage loads, scale/pan so the whole graph
    // fits the canvas instead of leaving deep chains off-screen at scale 1.
    LaunchedEffect(content.seedWord, ancestors, canvasSize) {
        if (canvasSize.width <= 0 || canvasSize.height <= 0) return@LaunchedEffect
        val (fitScale, fitPan) = fitToContent(bounds, width, height)
        scale = fitScale
        pan = fitPan
    }

    // Blooming adds cousins that may land off-canvas: shrink to fit only if
    // needed, so a manual zoom that still contains everything is left alone.
    LaunchedEffect(content.bloomedCousins, canvasSize) {
        if (canvasSize.width <= 0 || canvasSize.height <= 0) return@LaunchedEffect
        val (fitScale, fitPan) = fitToContent(bounds, width, height)
        if (fitScale < scale) {
            scale = fitScale
            pan = fitPan
        }
    }


    fun hitTest(offset: Offset): CanvasNode? {
        val tolerance = (26f * scale).coerceAtLeast(18f)
        return latestPoints
            .minByOrNull { (it.position - offset).getDistance() }
            ?.takeIf { (it.position - offset).getDistance() <= tolerance }
    }

    fun onNodeTap(hit: CanvasNode) {
        vm.select(hit.node)
        when {
            hit.node.id == SEED_NODE_ID -> onOpenDossier(hit.node.lemma)
            hit.isAncestor -> {
                vm.toggleBloom(hit.node)
                soundscape.playNodeBloom(hit.node.depth)
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }
            else -> onOpenDossier(hit.node.lemma)
        }
    }

    fun onNodeLongPress(hit: CanvasNode) {
        studioVm.pinWord(hit.node.lemma)
        soundscape.playPinSnap()
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
    }

    Column(Modifier.fillMaxSize()) {
        Text(
            "Etymology Root Map: ${content.seedWord.ifBlank { "waiting for active word" }}",
            color = LivingGold,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.align(Alignment.CenterHorizontally).padding(12.dp),
        )
        // OE-M5: a * form is a scholarly reconstruction, not an attested
        // word — the map shows reconstructions alongside attested forms,
        // so the legend states the distinction the nodes themselves do not.
        Text(
            "* marks a reconstructed form — scholarly reconstruction, not an attested word.",
            color = InkMuted,
            fontSize = 12.sp,
            modifier = Modifier.align(Alignment.CenterHorizontally).padding(horizontal = 16.dp),
        )
        if (showLoading) Text("Tracing lineage…", color = InkMuted, modifier = Modifier.padding(horizontal = 16.dp))
        errorMessage?.let { Text(it, color = InkMuted, modifier = Modifier.padding(horizontal = 16.dp)) }

        Card(
            colors = CardDefaults.cardColors(containerColor = SlateSurface),
            border = BorderStroke(1.dp, HairlineBorder),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth().height(300.dp).padding(horizontal = 12.dp).clip(RoundedCornerShape(16.dp)),
        ) {
            Box(Modifier.fillMaxSize().clip(RoundedCornerShape(16.dp))) {
                Image(
                    painter = painterResource(R.drawable.bg_parchment_grain),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().alpha(0.18f),
                )
                Canvas(
                    Modifier
                        .fillMaxSize()
                        .onSizeChanged { canvasSize = it }
                        .pointerInput(canvasSize, ancestors, content.bloomedCousins) {
                            detectTransformGestures { _, drag, zoom, _ ->
                                onGestureActive()
                                val newScale = (scale * zoom).coerceIn(MIN_SCALE, MAX_SCALE)
                                pan = clampPan(
                                    pan + drag,
                                    newScale,
                                    bounds,
                                    width,
                                    height,
                                )
                                scale = newScale
                            }
                        }
                        // Q3 (GX-P5, g1-3): re-keyed off scale/pan — the tap
                        // detector used to restart on every pan/zoom frame.
                        // Hit-testing reads the latest layout via
                        // latestPoints (already wired for this).
                        .pointerInput(ancestors, content.bloomedCousins) {
                            detectTapGestures(
                                onTap = { offset -> hitTest(offset)?.let(::onNodeTap) },
                                onLongPress = { offset -> hitTest(offset)?.let(::onNodeLongPress) },
                            )
                        },
                ) {
                    val center = Offset(size.width / 2f + pan.x, size.height / 2f + pan.y)

                    ERA_RADII.forEach { radius ->
                        drawCircle(HairlineBorder, radius * scale, center, style = eraRingStroke)
                    }
                    points.forEach { point ->
                        val target = if (point.parentId != null) {
                            positionsById[point.parentId] ?: center
                        } else center
                        drawLine(HairlineBorder, target, point.position, strokeWidth = 2f)
                    }
                    points.forEach { point ->
                        val color = when {
                            point.node.id == SEED_NODE_ID -> LivingGold
                            !point.isAncestor -> OntologyEmerald
                            point.node.depth == 1 -> RhymeCyan
                            point.node.depth == 2 -> SlantViolet
                            else -> LivingGold
                        }
                        val base = if (point.node.id == SEED_NODE_ID) 22f else if (point.isAncestor) 16f else 11f
                        val radius = base * scale
                        // Soft radial gold/cyan halo with a spring pulse on bloom.
                        drawCircle(color.copy(alpha = 0.10f), radius * 2.4f * pulse.value, point.position)
                        drawCircle(color.copy(alpha = 0.16f), radius * 1.6f * pulse.value, point.position)
                        drawCircle(color, radius, point.position)
                        if (content.selectedNode?.id == point.node.id) {
                            drawCircle(LivingGold, (radius + 6f) * scale, point.position, style = selectedRingStroke)
                        }
                        // Q3 (GX-P5, G1-3): lemma label drawn in the Canvas
                        // from the cached layout — no per-node composable,
                        // no Layout pass during pan/zoom. Centred on the
                        // node (the old 68 dp box centred the same text);
                        // the 18/12 dp below-node offsets are unchanged.
                        labelLayouts[point.node.id]?.let { layout ->
                            drawText(
                                layout,
                                topLeft = Offset(
                                    point.position.x - layout.size.width / 2f,
                                    point.position.y + if (point.isAncestor) labelDyAncestorPx else labelDyCousinPx,
                                ),
                            )
                        }
                    }
                }

                // Era crest badges stay composables (resource-backed images,
                // not Canvas text — GX-M6 boundary). The loop is keyed
                // (GX-M6: it was unkeyed, so the whole overlay recomposed
                // as one block during pan/zoom). Labels moved into the
                // Canvas above; only crests remain here.
                points.forEach { point ->
                    key(point.node.id) {
                        val x = with(density) { point.position.x.toDp() }
                        val y = with(density) { point.position.y.toDp() }
                        if (point.isAncestor && point.node.id != SEED_NODE_ID) {
                            Image(
                                painter = painterResource(eraCrestRes(point.node.langCode)),
                                contentDescription = point.node.eraLabel,
                                modifier = Modifier.offset(x = x - 10.dp, y = y - 28.dp).size(20.dp),
                            )
                        }
                    }
                }

                Text(
                    "Tap ancestor: bloom · Tap word: dossier · Long-press: pin",
                    color = InkMuted,
                    fontSize = 10.sp,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(6.dp),
                )
            }
        }

        content.selectedNode?.let { selected ->
            Spacer(Modifier.height(8.dp))
            ExpandableSectionCard(
                title = "${selected.eraLabel} · ${selected.lemma}",
                modifier = Modifier.padding(horizontal = 16.dp),
            ) {
                Image(
                    painter = painterResource(eraCrestRes(selected.langCode)),
                    contentDescription = selected.eraLabel,
                    modifier = Modifier.size(20.dp),
                )
                selected.gloss?.let { Text(it, color = InkPrimary, fontSize = 13.sp) }
                val cousins = content.bloomedCousins[selected.id].orEmpty()
                if (cousins.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    Text("Descendants: ${cousins.joinToString(", ") { it.lemma }}", color = OntologyEmerald, fontSize = 12.sp)
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(ancestors, key = { it.id }) { node ->
                ExpandableSectionCard(title = node.lemma, initiallyExpanded = false) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Image(
                            painter = painterResource(eraCrestRes(node.langCode)),
                            contentDescription = node.eraLabel,
                            modifier = Modifier.size(24.dp).padding(end = 10.dp),
                        )
                        Column {
                            Text("${node.eraLabel} · ${node.langCode} · ${node.relType}", color = InkMuted, fontSize = 12.sp)
                            node.gloss?.let { Text(it, color = InkPrimary, fontSize = 13.sp) }
                            val cousins = content.bloomedCousins[node.id].orEmpty()
                            if (cousins.isNotEmpty()) {
                                Text("Cousins: ${cousins.joinToString(", ") { it.lemma }}", color = OntologyEmerald, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun layoutNodes(
    width: Float,
    height: Float,
    scale: Float,
    pan: Offset,
    seedWord: String,
    ancestors: List<EtymologyNode>,
    blooms: Map<EtymologyNodeId, List<EtymologyNode>>,
): List<CanvasNode> {
    val cx = width / 2f + pan.x
    val cy = height / 2f + pan.y
    val out = mutableListOf(
        CanvasNode(
            EtymologyNode(SEED_NODE_ID, 0, "seed", "en", "Modern English", seedWord, null, null),
            Offset(cx, cy),
            isAncestor = true,
        )
    )
    ancestors.forEachIndexed { index, node ->
        val angle = (index.toFloat() / ancestors.size.coerceAtLeast(1)) * 2f * Math.PI.toFloat()
        val radius = (50f + node.depth * 32f) * scale
        val position = Offset(cx + cos(angle) * radius, cy + sin(angle) * radius)
        out += CanvasNode(node, position, isAncestor = true)
        val cousins = blooms[node.id].orEmpty()
        cousins.forEachIndexed { cousinIndex, cousin ->
            val cousinAngle = angle + (cousinIndex.toFloat() / cousins.size.coerceAtLeast(1)) * 2f * Math.PI.toFloat()
            val cousinRadius = radius + 52f * scale
            out += CanvasNode(
                cousin,
                Offset(cx + cos(cousinAngle) * cousinRadius, cy + sin(cousinAngle) * cousinRadius),
                isAncestor = false,
                parentId = node.id,
            )
        }
    }
    return out
}
