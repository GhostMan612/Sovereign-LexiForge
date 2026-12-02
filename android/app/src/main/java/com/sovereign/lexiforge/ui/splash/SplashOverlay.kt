package com.sovereign.lexiforge.ui.splash

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sovereign.lexiforge.LexiForgeApp
import com.sovereign.lexiforge.R
import com.sovereign.lexiforge.ui.theme.InkMuted
import com.sovereign.lexiforge.ui.theme.LivingGold
import com.sovereign.lexiforge.ui.theme.ObsidianBg
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Obsidian title card shown until the offline lexicon handle is ready. */
@Composable
fun SplashOverlay(app: LexiForgeApp, onDone: () -> Unit) {
    var alpha by remember { mutableFloatStateOf(1f) }
    var ready by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }

    LaunchedEffect(attempt) {
        failed = false
        ready = false
        val ok = withContext(Dispatchers.IO) { app.lexiconRepo.isReady() }
        if (ok) {
            ready = true
            delay(450L)
            Animatable(1f).animateTo(0f, animationSpec = tween(420)) { alpha = value }
            onDone()
        } else {
            failed = true
        }
    }

    Box(
        Modifier.fillMaxSize().background(ObsidianBg).alpha(alpha),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Image(
                painter = painterResource(R.drawable.emblem_lexiforge_crest),
                contentDescription = "LexiForge crest",
                modifier = Modifier.size(148.dp),
            )
            Spacer(Modifier.height(18.dp))
            Text("Sovereign LexiForge", color = LivingGold, fontSize = 26.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            if (failed) {
                Text(
                    "Could not initialize the offline lexicon. Check available storage and try again.",
                    color = MaterialTheme.colorScheme.error,
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(16.dp))
                Button(
                    onClick = { attempt++ },
                    colors = ButtonDefaults.buttonColors(containerColor = LivingGold, contentColor = ObsidianBg),
                ) {
                    Text("Retry")
                }
            } else {
                Text(
                    if (ready) "Offline lexicon ready" else "Preparing offline lexicon…",
                    color = InkMuted,
                    fontSize = 13.sp,
                )
            }
        }
    }
}
