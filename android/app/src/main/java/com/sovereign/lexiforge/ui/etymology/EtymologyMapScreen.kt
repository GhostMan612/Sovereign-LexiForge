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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sovereign.lexiforge.R
import com.sovereign.lexiforge.data.lexicon.EtymologyNode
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
import kotlin.math.sin

private const val SEED_NODE_ID = -1L

private data class CanvasNode(
    val node: EtymologyNode,
    val position: Offset,
    val isAncestor: Boolean,
    val parentId: Long? = null,
)

@Composable
fun EtymologyMapScreen(
    vm: EtymologyViewModel,
    studioVm: StudioViewModel,
    soundscape: SoundscapeManager,
    onOpenDossier: (String) -> Unit,
) {
    val state by vm.uiState.collectAsStateWithLifecycle()
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    var scale by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    val ancestors = state.nodes.sortedBy { it.depth }
    val pulse = remember { Animatable(1f) }

    LaunchedEffect(state.bloomedCousins.size) {
        if (state.bloomedCousins.isNotEmpty()) {
            pulse.animateTo(1.28f, spring(stiffness = 420f, dampingRatio = 0.45f))
            pulse.animateTo(1f, spring(stiffness = 260f, dampingRatio = 0.7f))
        }
    }

    val width = canvasSize.width.toFloat().coerceAtLeast(1f)
    val height = canvasSize.height.toFloat().coerceAtLeast(1f)

    // Layout is computed once per composition and reused by hit-testing,
    // the canvas draw and the label overlay (previously it was rebuilt
    // 3-4x per composition, twice per tap). Keys cover every input.
    val points = remember(state.seedWord, ancestors, state.bloomedCousins, scale, pan, width, height) {
        layoutNodes(width, height, scale, pan, state.seedWord, ancestors, state.bloomedCousins)
    }
    // The tap gesture detector is keyed on a subset of the layout inputs,
    // so hit-testing reads the latest layout through updated state rather
    // than a stale captured list.
    val latestPoints by rememberUpdatedState(points)

    // Ring strokes are hoisted out of the per-frame canvas draw.
    val eraRingStroke = remember { Stroke(2f) }
    val selectedRingStroke = remember { Stroke(3f) }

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
            "Etymology Root Map: ${state.seedWord.ifBlank { "waiting for active word" }}",
            color = LivingGold,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.align(Alignment.CenterHorizontally).padding(12.dp),
        )
        if (state.isLoading) Text("Tracing lineage…", color = InkMuted, modifier = Modifier.padding(horizontal = 16.dp))
        state.error?.let { Text(it, color = InkMuted, modifier = Modifier.padding(horizontal = 16.dp)) }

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
                        .pointerInput(Unit) {
                            detectTransformGestures { _, drag, zoom, _ ->
                                scale = (scale * zoom).coerceIn(0.5f, 2.5f)
                                pan += drag
                            }
                        }
                        .pointerInput(ancestors, state.bloomedCousins, scale, pan) {
                            detectTapGestures(
                                onTap = { offset -> hitTest(offset)?.let(::onNodeTap) },
                                onLongPress = { offset -> hitTest(offset)?.let(::onNodeLongPress) },
                            )
                        },
                ) {
                    val center = Offset(size.width / 2f + pan.x, size.height / 2f + pan.y)

                    listOf(50f, 100f, 150f, 200f).forEach { radius ->
                        drawCircle(HairlineBorder, radius * scale, center, style = eraRingStroke)
                    }
                    points.forEach { point ->
                        val target = if (point.parentId != null) {
                            points.firstOrNull { it.node.id == point.parentId }?.position ?: center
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
                        if (state.selectedNode?.id == point.node.id) {
                            drawCircle(LivingGold, (radius + 6f) * scale, point.position, style = selectedRingStroke)
                        }
                    }
                }

                // Crisp labels and era crest badges are overlaid in composition space
                // so they stay sharp regardless of canvas scale.
                points.forEach { point ->
                    val x = with(density) { point.position.x.toDp() }
                    val y = with(density) { point.position.y.toDp() }
                    if (point.isAncestor && point.node.id != SEED_NODE_ID) {
                        Image(
                            painter = painterResource(eraCrestRes(point.node.langCode)),
                            contentDescription = point.node.eraLabel,
                            modifier = Modifier.offset(x = x - 10.dp, y = y - 28.dp).size(20.dp),
                        )
                    }
                    Text(
                        text = point.node.lemma,
                        color = if (point.isAncestor) InkPrimary else OntologyEmerald,
                        fontSize = 10.sp,
                        modifier = Modifier.offset(x = x - 34.dp, y = y + (if (point.isAncestor) 18.dp else 12.dp)),
                    )
                }

                Text(
                    "Tap ancestor: bloom · Tap word: dossier · Long-press: pin",
                    color = InkMuted,
                    fontSize = 10.sp,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(6.dp),
                )
            }
        }

        state.selectedNode?.let { selected ->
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
                val cousins = state.bloomedCousins[selected.id].orEmpty()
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
                            val cousins = state.bloomedCousins[node.id].orEmpty()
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
    blooms: Map<Long, List<EtymologyNode>>,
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
