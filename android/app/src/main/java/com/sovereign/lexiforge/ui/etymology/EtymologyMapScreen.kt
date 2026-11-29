package com.sovereign.lexiforge.ui.etymology

import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
    val state by vm.uiState.collectAsState()
    val haptic = LocalHapticFeedback.current
    var scale by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    val ancestors = state.nodes.sortedBy { it.depth }

    fun layout(width: Float, height: Float): List<CanvasNode> =
        layoutNodes(width, height, scale, pan, state.seedWord, ancestors, state.bloomedCousins)

    fun hitTest(offset: Offset, width: Float, height: Float): CanvasNode? {
        val tolerance = (26f * scale).coerceAtLeast(18f)
        return layout(width, height)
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
            "Etymology Root Map: ${state.seedWord}",
            color = LivingGold,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.align(Alignment.CenterHorizontally).padding(12.dp),
        )
        if (state.isLoading) Text("Tracing lineage…", color = InkMuted, modifier = Modifier.padding(horizontal = 16.dp))
        state.error?.let { Text(it, color = InkMuted, modifier = Modifier.padding(horizontal = 16.dp)) }

        Box(Modifier.fillMaxWidth().height(280.dp).padding(8.dp)) {
            Canvas(
                Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        detectTransformGestures { _, drag, zoom, _ ->
                            scale = (scale * zoom).coerceIn(0.5f, 2.5f)
                            pan += drag
                        }
                    }
                    .pointerInput(ancestors, state.bloomedCousins, scale, pan) {
                        detectTapGestures(
                            onTap = { offset ->
                                hitTest(offset, size.width.toFloat(), size.height.toFloat())
                                    ?.let(::onNodeTap)
                            },
                            onLongPress = { offset ->
                                hitTest(offset, size.width.toFloat(), size.height.toFloat())
                                    ?.let(::onNodeLongPress)
                            },
                        )
                    },
            ) {
                val points = layout(size.width, size.height)
                val center = Offset(size.width / 2f + pan.x, size.height / 2f + pan.y)

                listOf(50f, 100f, 150f, 200f).forEach { radius ->
                    drawCircle(HairlineBorder, radius * scale, center, style = Stroke(2f))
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
                    val radius = if (point.node.id == SEED_NODE_ID) 22f else if (point.isAncestor) 16f else 11f
                    drawCircle(color, radius * scale, point.position)
                    if (state.selectedNode?.id == point.node.id) {
                        drawCircle(LivingGold, (radius + 6f) * scale, point.position, style = Stroke(3f))
                    }
                }
            }
            Text(
                "Tap ancestor: bloom · Tap word: dossier · Long-press: pin",
                color = InkMuted,
                fontSize = 11.sp,
                modifier = Modifier.align(Alignment.TopStart).padding(6.dp),
            )
        }

        state.selectedNode?.let { selected ->
            Spacer(Modifier.height(8.dp))
            Card(colors = CardDefaults.cardColors(containerColor = SlateSurface), modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                Column(Modifier.padding(12.dp)) {
                    Text("${selected.eraLabel} · ${selected.lemma}", color = LivingGold, fontWeight = FontWeight.SemiBold)
                    selected.gloss?.let { Text(it, color = InkPrimary, fontSize = 13.sp) }
                    val cousins = state.bloomedCousins[selected.id].orEmpty()
                    if (cousins.isNotEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        Text("Descendants: ${cousins.joinToString(", ") { it.lemma }}", color = OntologyEmerald, fontSize = 12.sp)
                    }
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(ancestors) { node ->
                Card(colors = CardDefaults.cardColors(containerColor = SlateSurface), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text("${node.eraLabel} · ${node.langCode} · ${node.relType}", color = InkMuted, fontSize = 12.sp)
                        Text(node.lemma, color = LivingGold, fontWeight = FontWeight.SemiBold)
                        node.gloss?.let { Text(it, color = InkPrimary, fontSize = 13.sp) }
                        val cousins = state.bloomedCousins[node.id].orEmpty()
                        if (cousins.isNotEmpty()) {
                            Row { Text("Cousins: ", color = InkMuted, fontSize = 12.sp) }
                            Text(cousins.joinToString(", ") { it.lemma }, color = OntologyEmerald, fontSize = 12.sp)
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
