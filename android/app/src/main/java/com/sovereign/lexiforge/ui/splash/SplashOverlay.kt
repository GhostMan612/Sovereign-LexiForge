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
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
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

    LaunchedEffect(Unit) {
        val ok = withContext(Dispatchers.IO) { app.lexiconRepo.isReady() }
        delay(450L)
        ready = ok
        Animatable(1f).animateTo(0f, animationSpec = tween(420)) { alpha = value }
        onDone()
    }

    Box(
        Modifier.fillMaxSize().background(ObsidianBg).alpha(alpha),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Image(
                painter = painterResource(R.drawable.emblem_lexiforge_crest),
                contentDescription = "LexiForge crest",
                modifier = Modifier.size(148.dp),
            )
            Spacer(Modifier.height(18.dp))
            Text("Sovereign LexiForge", color = LivingGold, fontSize = 26.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Text(
                if (ready) "Offline lexicon ready" else "Preparing offline lexicon…",
                color = InkMuted,
                fontSize = 13.sp,
            )
        }
    }
}
