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
import androidx.compose.foundation.lazy.rememberLazyListState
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
import nl.tidalorg.albums.data.ArtistIndex
import nl.tidalorg.albums.data.Library
import nl.tidalorg.albums.data.RefreshState
import nl.tidalorg.albums.data.RefreshWorker
import nl.tidalorg.albums.ui.AlbumScreen
import nl.tidalorg.albums.ui.ArtistScreen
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
    var openArtist by rememberSaveable { mutableStateOf<String?>(null) }
    var artistView by rememberSaveable { mutableStateOf(false) }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    // Jaarfilter (van–tot); twee losse getallen zodat het een schermrotatie overleeft
    var yearFrom by rememberSaveable { mutableStateOf<Int?>(null) }
    var yearTo by rememberSaveable { mutableStateOf<Int?>(null) }
    val years = yearFrom?.let { from -> yearTo?.let { to -> from..to } }
    // Buiten de schermen bewaard, zodat terug van een album/artiest op dezelfde plek uitkomt
    val albumListState = rememberLazyListState()
    val artistListState = rememberLazyListState()
    // Andere tag, zoekvraag of periode: beide lijsten weer bovenaan
    LaunchedEffect(selectedTags, query, years) {
        albumListState.scrollToItem(0)
        artistListState.scrollToItem(0)
    }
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
        val artist = openArtist
        val artistAlbums = artist?.let { ArtistIndex.albumsOf(snapshot.albums, it) }.orEmpty()
        if (album != null) {
            AlbumScreen(library, album, player, onBack = { openAlbumId = null }, contentPadding = padding)
        } else if (artist != null && artistAlbums.isNotEmpty()) {
            ArtistScreen(
                artist = artist,
                albums = artistAlbums,
                onOpenAlbum = { openAlbumId = it.id },
                onBack = { openArtist = null },
                contentPadding = padding,
            )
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
                artistView = artistView,
                onArtistView = { artistView = it },
                onOpenArtist = { openArtist = it },
                albumListState = albumListState,
                artistListState = artistListState,
                searchOpen = searchOpen,
                onSearchOpen = { searchOpen = it },
                query = query,
                onQueryChange = { query = it },
                years = years,
                onYears = {
                    yearFrom = it?.first
                    yearTo = it?.last
                },
                contentPadding = padding,
            )
        }
    }
}
