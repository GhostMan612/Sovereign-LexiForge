package com.sovereign.lexiforge

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountTree
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Book
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModelProvider
import com.sovereign.lexiforge.ai.AiVoiceViewModel
import com.sovereign.lexiforge.ai.NavigationTarget
import com.sovereign.lexiforge.ui.dossier.DossierViewModel
import com.sovereign.lexiforge.ui.dossier.WordDossierScreen
import com.sovereign.lexiforge.ui.etymology.EtymologyMapScreen
import com.sovereign.lexiforge.ui.etymology.EtymologyViewModel
import com.sovereign.lexiforge.ui.mindmap.MindMapStudioScreen
import com.sovereign.lexiforge.ui.mindmap.StudioViewModel
import com.sovereign.lexiforge.ui.theme.ObsidianBg
import com.sovereign.lexiforge.ui.theme.SlantViolet
import com.sovereign.lexiforge.ui.theme.SlateSurface
import com.sovereign.lexiforge.ui.theme.SovereignLexiForgeTheme
import com.sovereign.lexiforge.ui.voice.VoiceOrbOverlay

enum class LexiTab(val label: String) {
    DOSSIER("Dossier"),
    ETYMOLOGY("Roots"),
    MINDMAP("Studio"),
}

class MainActivity : ComponentActivity() {
    private lateinit var voiceVm: AiVoiceViewModel
    private lateinit var dossierVm: DossierViewModel
    private lateinit var etymologyVm: EtymologyViewModel
    private lateinit var studioVm: StudioViewModel

    private val requestRecordAudio = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) voiceVm.startListening() else voiceVm.onPermissionDenied()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as LexiForgeApp
        val provider = ViewModelProvider(this)
        voiceVm = provider[AiVoiceViewModel::class.java]
        dossierVm = provider[DossierViewModel::class.java]
        etymologyVm = provider[EtymologyViewModel::class.java]
        studioVm = provider[StudioViewModel::class.java]
        setContent {
            SovereignLexiForgeTheme {
                LexiForgeRoot(app, voiceVm, dossierVm, etymologyVm, studioVm, ::onVoiceListenRequested)
            }
        }
    }

    private fun onVoiceListenRequested() {
        if (ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.RECORD_AUDIO,
            ) == PackageManager.PERMISSION_GRANTED
        ) {
            voiceVm.startListening()
        } else {
            requestRecordAudio.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
}

@Composable
fun LexiForgeRoot(
    app: LexiForgeApp,
    voiceVm: AiVoiceViewModel,
    dossierVm: DossierViewModel,
    etymologyVm: EtymologyViewModel,
    studioVm: StudioViewModel,
    onListen: () -> Unit,
) {
    var activeTab by remember { mutableStateOf(LexiTab.DOSSIER) }
    var voiceOpen by remember { mutableStateOf(false) }
    val voiceState by voiceVm.uiState.collectAsState()

    LaunchedEffect(Unit) {
        voiceVm.navigationEvents.collect { event ->
            dossierVm.selectWord(event.word)
            val toRoots = event.target == NavigationTarget.ROOT_MAP
            if (toRoots) etymologyVm.load(event.word)
            activeTab = if (toRoots) LexiTab.ETYMOLOGY else LexiTab.DOSSIER
            voiceOpen = false
        }
    }

    Scaffold(
        containerColor = ObsidianBg,
        bottomBar = {
            NavigationBar(containerColor = SlateSurface) {
                NavigationBarItem(
                    selected = activeTab == LexiTab.DOSSIER,
                    onClick = { activeTab = LexiTab.DOSSIER },
                    icon = { Icon(Icons.Rounded.Book, contentDescription = "Dossier") },
                    label = { Text("Dossier") },
                )
                NavigationBarItem(
                    selected = activeTab == LexiTab.ETYMOLOGY,
                    onClick = { activeTab = LexiTab.ETYMOLOGY },
                    icon = { Icon(Icons.Rounded.AccountTree, contentDescription = "Roots") },
                    label = { Text("Root Map") },
                )
                NavigationBarItem(
                    selected = activeTab == LexiTab.MINDMAP,
                    onClick = { activeTab = LexiTab.MINDMAP },
                    icon = { Icon(Icons.Rounded.Hub, contentDescription = "Studio") },
                    label = { Text("Mind Map") },
                )
            }
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = { voiceOpen = !voiceOpen },
                containerColor = SlantViolet,
            ) {
                Icon(Icons.Rounded.AutoAwesome, contentDescription = "AI Voice Orb")
            }
        },
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            when (activeTab) {
                LexiTab.DOSSIER -> WordDossierScreen(
                    vm = dossierVm,
                    onOpenRootMap = { word ->
                        etymologyVm.load(word)
                        activeTab = LexiTab.ETYMOLOGY
                    },
                    voiceOutput = app.voiceOutput,
                )
                LexiTab.ETYMOLOGY -> EtymologyMapScreen(
                    vm = etymologyVm,
                    studioVm = studioVm,
                    soundscape = app.soundscape,
                    onOpenDossier = { word ->
                        dossierVm.selectWord(word)
                        activeTab = LexiTab.DOSSIER
                    },
                )
                LexiTab.MINDMAP -> MindMapStudioScreen(
                    vm = studioVm,
                    soundscape = app.soundscape,
                    onSpeakText = { app.voiceOutput.speakCadence(it) },
                )
            }

            if (voiceOpen) {
                VoiceOrbOverlay(
                    state = voiceState,
                    onListen = onListen,
                    onStop = voiceVm::stopListening,
                    onDismiss = { voiceOpen = false },
                    onWordPicked = {
                        dossierVm.selectWord(it)
                        activeTab = LexiTab.DOSSIER
                        voiceOpen = false
                    },
                )
            }
        }
    }
}
