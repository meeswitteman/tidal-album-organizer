package nl.tidalorg.albums

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import nl.tidalorg.albums.data.Library
import nl.tidalorg.albums.data.RefreshState
import nl.tidalorg.albums.data.RefreshWorker
import nl.tidalorg.albums.ui.AlbumScreen
import nl.tidalorg.albums.ui.LibraryScreen
import nl.tidalorg.albums.ui.LoginScreen
import nl.tidalorg.albums.ui.MiniPlayer
import nl.tidalorg.albums.ui.PlayerConnection

class MainActivity : ComponentActivity() {
    private lateinit var player: PlayerConnection

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val library = Library.get(this)
        player = PlayerConnection(this)
        RefreshWorker.schedule(this)
        // Altijd starten met de gecachte lijst en op de achtergrond bijwerken
        if (savedInstanceState == null) library.refreshInBackground()

        setContent {
            val dark = isSystemInDarkTheme()
            val ctx = LocalContext.current
            MaterialTheme(colorScheme = if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)) {
                RequestNotificationPermission()
                App(library, player)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        player.connect()
    }

    override fun onStop() {
        player.release()
        super.onStop()
    }
}

@Composable
private fun RequestNotificationPermission() {
    if (Build.VERSION.SDK_INT < 33) return
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) { launcher.launch(Manifest.permission.POST_NOTIFICATIONS) }
}

@Composable
private fun App(library: Library, player: PlayerConnection) {
    val snapshot by library.snapshot.collectAsState()
    val refreshState by library.refreshState.collectAsState()
    var selectedTags by rememberSaveable { mutableStateOf(setOf<String>()) }
    var openAlbumId by rememberSaveable { mutableStateOf<String?>(null) }
    var showLogin by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(refreshState) { if (refreshState != RefreshState.LoggedOut) showLogin = false }
    // Nooit ingelogd en nog niets in de cache, of zelf gekozen: het koppelscherm
    if (refreshState == RefreshState.LoggedOut && (snapshot.albums.isEmpty() || showLogin)) {
        LoginScreen(library)
        return
    }

    val playingAlbum = player.currentAlbumId?.let(library::album)
    Scaffold(
        bottomBar = { MiniPlayer(player, playingAlbum?.cover, onOpen = { player.currentAlbumId?.let { openAlbumId = it } }) },
    ) { padding ->
        val album = openAlbumId?.let(library::album)
        if (album != null) {
            AlbumScreen(library, album, player, onBack = { openAlbumId = null }, contentPadding = padding)
        } else {
            LibraryScreen(
                snapshot = snapshot,
                refreshState = refreshState,
                selectedTags = selectedTags,
                // Eén tag tegelijk: andere tags uit; nogmaals tikken = terug naar "Alle"
                onToggleTag = { name -> selectedTags = if (name in selectedTags) emptySet() else setOf(name) },
                onClearTags = { selectedTags = emptySet() },
                onRefresh = library::refreshInBackground,
                onLogin = { showLogin = true },
                onOpenAlbum = { openAlbumId = it.id },
                contentPadding = padding,
            )
        }
    }
}
