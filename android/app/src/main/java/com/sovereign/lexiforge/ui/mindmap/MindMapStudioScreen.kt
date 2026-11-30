package com.sovereign.lexiforge.ui.mindmap

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sovereign.lexiforge.data.studio.MapNodeEntity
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

private val QUICK_ACTIONS = listOf("+ Rhymes", "+ Synonyms", "+ Root Cousins", "Speak", "Delete")

@Composable
fun MindMapStudioScreen(
    vm: StudioViewModel,
    soundscape: SoundscapeManager,
    onSpeakText: (String) -> Unit,
) {
    val state by vm.uiState.collectAsState()
    val haptic = LocalHapticFeedback.current
    var scale by remember { mutableFloatStateOf(0.55f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    var draggingId by remember { mutableStateOf<Long?>(null) }
    var dragDelta by remember { mutableStateOf(Offset.Zero) }
    var dragOrigin by remember { mutableStateOf(Offset.Zero) }
    var selectedId by remember { mutableStateOf<Long?>(null) }

    fun screenPosition(node: MapNodeEntity): Offset {
        val live = if (draggingId == node.id) Offset(node.x, node.y) + dragDelta / scale else Offset(node.x, node.y)
        return live * scale + pan
    }

    fun hitTest(screen: Offset): MapNodeEntity? {
        val tolerance = (26f * scale).coerceAtLeast(20f)
        return state.nodes
            .minByOrNull { (screenPosition(it) - screen).getDistance() }
            ?.takeIf { (screenPosition(it) - screen).getDistance() <= tolerance }
    }

    fun edgeColor(type: String): Color = when (type.lowercase()) {
        "rhyme", "rhymes" -> RhymeCyan
        "syn", "synonym", "synonyms" -> OntologyEmerald
        "root", "root cousins" -> LivingGold
        else -> SlantViolet
    }

    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Text("Poem & Song Mind Map Studio", color = LivingGold, fontWeight = FontWeight.Bold)
        state.error?.let { Text(it, color = InkMuted) }
        Spacer(Modifier.height(8.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = state.draftWord,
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
            modifier = Modifier.fillMaxWidth().height(300.dp).clip(RoundedCornerShape(16.dp)),
        ) {
            Box(Modifier.fillMaxSize().clip(RoundedCornerShape(16.dp))) {
                Canvas(
                    Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) {
                            detectTransformGestures { _, drag, zoom, _ ->
                                if (draggingId != null) return@detectTransformGestures
                                scale = (scale * zoom).coerceIn(0.25f, 2f)
                                pan += drag
                            }
                        }
                        .pointerInput(state.nodes, scale, pan, draggingId) {
                            detectDragGestures(
                                onDragStart = { start ->
                                    val hit = hitTest(start)
                                    draggingId = hit?.id
                                    dragDelta = Offset.Zero
                                    dragOrigin = hit?.let { Offset(it.x, it.y) } ?: Offset.Zero
                                },
                                onDrag = { _, amount -> if (draggingId != null) dragDelta += amount },
                                onDragEnd = {
                                    draggingId?.let { id ->
                                        val next = dragOrigin + dragDelta / scale
                                        vm.moveNode(id, next.x, next.y)
                                    }
                                    draggingId = null
                                    dragDelta = Offset.Zero
                                },
                                onDragCancel = {
                                    draggingId = null
                                    dragDelta = Offset.Zero
                                },
                            )
                        }
                        .pointerInput(state.nodes, scale, pan) {
                            detectTapGestures(
                                onTap = { offset -> hitTest(offset)?.let { selectedId = it.id } },
                                onLongPress = { offset ->
                                    hitTest(offset)?.let { node ->
                                        vm.requestQuickSpawn(node)
                                        soundscape.playNodeBloom(1)
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    }
                                },
                            )
                        },
                ) {
                    // Subtle dot-grid backdrop.
                    val step = 32f * scale
                    if (step > 6f) {
                        val startX = pan.x % step
                        val startY = pan.y % step
                        var x = startX
                        while (x < size.width) {
                            var y = startY
                            while (y < size.height) {
                                drawCircle(HairlineBorder.copy(alpha = 0.35f), 1.4f, Offset(x, y))
                                y += step
                            }
                            x += step
                        }
                    }

                    val byId = state.nodes.associateBy { it.id }
                    state.edges.forEach { edge ->
                        val from = byId[edge.srcNodeId]?.let { screenPosition(it) } ?: return@forEach
                        val to = byId[edge.dstNodeId]?.let { screenPosition(it) } ?: return@forEach
                        val control = Offset((from.x + to.x) / 2f, (from.y + to.y) / 2f - 60f * scale)
                        val path = Path().apply {
                            moveTo(from.x, from.y)
                            cubicTo(control.x, control.y, control.x, control.y, to.x, to.y)
                        }
                        drawPath(path, edgeColor(edge.edgeType), style = Stroke(3f))
                    }
                    state.nodes.forEach { node ->
                        val position = screenPosition(node)
                        val color = if (node.nodeType == "seed") LivingGold else edgeColor(node.nodeType)
                        val radius = (if (node.nodeType == "seed") 22f else 16f) * scale
                        drawCircle(color.copy(alpha = 0.12f), radius * 2f, position)
                        drawCircle(color, radius, position)
                        if (selectedId == node.id || draggingId == node.id) {
                            drawCircle(InkPrimary, radius + 8f, position, style = Stroke(2f))
                        }
                    }
                }

                if (state.nodes.isEmpty()) {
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
                    "Drag nodes · long-press for quick-spawn · pinch & pan",
                    color = InkMuted,
                    fontSize = 10.sp,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(6.dp),
                )
            }
        }

        state.nodes.firstOrNull { it.id == selectedId }?.let {
            Text("Selected: ${it.label} (${it.nodeType})", color = InkPrimary, fontSize = 13.sp)
        }

        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = state.lyrics,
                onValueChange = vm::onLyricsChange,
                label = { Text("Lyric / Poem Scratchpad (saved to studio.db)") },
                modifier = Modifier.weight(1f),
                minLines = 3,
            )
            Card(colors = CardDefaults.cardColors(containerColor = SlateSurface)) {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("${estimateSyllables(state.lyrics)}", color = RhymeCyan, fontWeight = FontWeight.Bold)
                    Text("syllables", color = InkMuted, fontSize = 10.sp)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Button(
            onClick = { onSpeakText(state.lyrics) },
            colors = ButtonDefaults.buttonColors(containerColor = LivingGold, contentColor = ObsidianBg),
        ) { Text("Read Cadence") }
    }

    state.quickSpawnTarget?.let { target ->
        AlertDialog(
            onDismissRequest = vm::dismissQuickSpawn,
            title = { Text("Quick-spawn from ${target.label}", color = LivingGold) },
            text = {
                Column {
                    QUICK_ACTIONS.forEach { action ->
                        TextButton(onClick = {
                            when (action) {
                                "Speak" -> onSpeakText(target.label)
                                "Delete" -> vm.deleteNode(target.id)
                                else -> vm.quickSpawn(action)
                            }
                            vm.dismissQuickSpawn()
                        }) { Text(action) }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = vm::dismissQuickSpawn) { Text("Close") } },
        )
    }
}

private fun estimateSyllables(text: String): Int {
    val vowelGroups = Regex("[aeiouy]+", RegexOption.IGNORE_CASE).findAll(text).count()
    val silentE = Regex("\\b\\w*[^aeiouy]e\\b", RegexOption.IGNORE_CASE).findAll(text).count()
    return (vowelGroups - silentE).coerceAtLeast(0)
}
