package nl.tidalorg.albums.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import nl.tidalorg.albums.data.AlbumSearch
import nl.tidalorg.albums.data.ArtistIndex
import nl.tidalorg.albums.data.Library
import nl.tidalorg.albums.data.LibrarySnapshot
import nl.tidalorg.albums.data.RefreshState
import nl.tidalorg.albums.data.TagMatcher
import nl.tidalorg.albums.data.YearFilter
import nl.tidalorg.albums.playback.MediaIds
import nl.tidalorg.albums.playback.PlaybackTime
import nl.tidalorg.albums.tidal.Album
import nl.tidalorg.albums.tidal.DeviceLogin
import nl.tidalorg.albums.tidal.Tag
import nl.tidalorg.albums.tidal.TidalImages
import nl.tidalorg.albums.tidal.Track

private val NoInsets = WindowInsets(0, 0, 0, 0)

// ---------------- Inloggen ----------------

@Composable
fun LoginScreen(library: Library) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var login by remember { mutableStateOf<DeviceLogin?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    Column(
        Modifier.fillMaxSize().systemBarsPadding().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Tidal-albums", style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(24.dp))
        val l = login
        if (l == null) {
            Text("Koppel de app eenmalig aan je Tidal-account.", style = MaterialTheme.typography.bodyLarge)
            Spacer(Modifier.height(24.dp))
            Button(enabled = !busy, onClick = {
                busy = true
                message = null
                scope.launch {
                    try {
                        val dl = library.client.startDeviceLogin()
                        login = dl
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(dl.verificationUrl)))
                        if (library.client.awaitDeviceLogin(dl)) library.onLoggedIn()
                        else message = "De koppelcode is verlopen. Probeer het opnieuw."
                    } catch (e: Exception) {
                        message = "Koppelen mislukt: ${e.message}"
                    } finally {
                        login = null
                        busy = false
                    }
                }
            }) { Text("Koppelen met Tidal") }
        } else {
            Text("Bevestig in de browser met deze code:", style = MaterialTheme.typography.bodyLarge)
            Spacer(Modifier.height(12.dp))
            Text(l.userCode, style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(16.dp))
            OutlinedButton(onClick = {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(l.verificationUrl)))
            }) { Text("Open link.tidal.com") }
            Spacer(Modifier.height(16.dp))
            CircularProgressIndicator()
        }
        message?.let {
            Spacer(Modifier.height(16.dp))
            Text(it, color = MaterialTheme.colorScheme.error)
        }
    }
}

// ---------------- Favorieten met tag-filter ----------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    snapshot: LibrarySnapshot,
    refreshState: RefreshState,
    selectedTags: Set<String>,
    onToggleTag: (String) -> Unit,
    onClearTags: () -> Unit,
    onRefresh: () -> Unit,
    onLogin: () -> Unit,
    onOpenAlbum: (Album) -> Unit,
    artistView: Boolean,
    onArtistView: (Boolean) -> Unit,
    onOpenArtist: (String) -> Unit,
    albumListState: LazyListState,
    artistListState: LazyListState,
    searchOpen: Boolean,
    onSearchOpen: (Boolean) -> Unit,
    query: String,
    onQueryChange: (String) -> Unit,
    years: IntRange?,
    onYears: (IntRange?) -> Unit,
    contentPadding: PaddingValues,
) {
    val yearBounds = remember(snapshot) { YearFilter.bounds(snapshot.albums) }
    var showYearDialog by rememberSaveable { mutableStateOf(false) }
    if (showYearDialog && yearBounds != null) {
        YearDialog(yearBounds, years, onApply = { onYears(it); showYearDialog = false }, onDismiss = { showYearDialog = false })
    }
    val tagged = remember(snapshot, selectedTags, years) {
        YearFilter.filter(TagMatcher.filter(snapshot.albums, snapshot.tags, selectedTags), years)
    }
    // Albums zoeken op titel, artiesten op naam
    val albums = remember(tagged, query) { AlbumSearch.byTitle(tagged, query) }
    val artists = remember(tagged, query) { AlbumSearch.byArtist(ArtistIndex.group(tagged), query) }
    val countText = if (artistView) "${artists.size} artiesten" else "${albums.size} albums"
    val closeSearch = {
        onQueryChange("")
        onSearchOpen(false)
    }
    BackHandler(enabled = searchOpen, onBack = closeSearch)
    Column(Modifier.fillMaxSize().padding(contentPadding)) {
        if (searchOpen) {
            SearchBar(query, onQueryChange, if (artistView) "Zoek artiest" else "Zoek album", onClose = closeSearch)
            if (query.isNotBlank()) {
                Text(
                    countText,
                    Modifier.padding(horizontal = 16.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            TopAppBar(
                title = {
                    Column {
                        Text("Favorieten")
                        Text(
                            countText,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { onSearchOpen(true) }) {
                        Icon(AppIcons.Search, contentDescription = "Zoeken")
                    }
                    if (yearBounds != null) {
                        IconButton(onClick = { showYearDialog = true }) {
                            Icon(
                                AppIcons.DateRange,
                                contentDescription = "Filter op jaartal",
                                tint = if (years != null) MaterialTheme.colorScheme.primary else LocalContentColor.current,
                            )
                        }
                    }
                    IconButton(onClick = onRefresh, enabled = refreshState != RefreshState.Running) {
                        Icon(AppIcons.Refresh, contentDescription = "Bijwerken")
                    }
                },
                windowInsets = NoInsets, // Scaffold-padding bevat de statusbalk al
            )
        }
        when (refreshState) {
            RefreshState.Running -> LinearProgressIndicator(Modifier.fillMaxWidth())
            is RefreshState.Failed -> Text(
                "Bijwerken mislukt: ${refreshState.message}",
                Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
            )
            RefreshState.LoggedOut -> Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Niet ingelogd bij Tidal", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = onLogin) { Text("Koppelen") }
            }
            RefreshState.Idle -> Unit
        }

        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
            listOf("Albums", "Artiesten").forEachIndexed { index, label ->
                SegmentedButton(
                    selected = artistView == (index == 1),
                    onClick = { onArtistView(index == 1) },
                    shape = SegmentedButtonDefaults.itemShape(index, 2),
                    label = { Text(label) },
                )
            }
        }

        if (snapshot.tags.isNotEmpty() || years != null) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // Actief jaarfilter vooraan: tik om aan te passen, kruisje om te wissen
                if (years != null) item {
                    InputChip(
                        selected = true,
                        onClick = { showYearDialog = true },
                        label = { Text(YearFilter.label(years)) },
                        leadingIcon = { Icon(AppIcons.DateRange, contentDescription = null, Modifier.size(18.dp)) },
                        trailingIcon = {
                            Icon(
                                AppIcons.Close,
                                contentDescription = "Jaarfilter wissen",
                                Modifier.size(18.dp).clickable { onYears(null) },
                            )
                        },
                    )
                }
                if (snapshot.tags.isNotEmpty()) item {
                    FilterChip(
                        selected = selectedTags.isEmpty(),
                        onClick = onClearTags,
                        label = { Text("Alle") },
                    )
                }
                items(snapshot.tags, key = { it.name }) { tag ->
                    val count = snapshot.albums.count { it.id in tag.albumIds }
                    FilterChip(
                        selected = tag.name in selectedTags,
                        onClick = { onToggleTag(tag.name) },
                        label = { Text("#${tag.name} ($count)") },
                    )
                }
            }
        }

        if (if (artistView) artists.isEmpty() else albums.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    when {
                        refreshState == RefreshState.Running -> "Favorieten laden…"
                        query.isNotBlank() -> "Niets gevonden voor “${query.trim()}”"
                        selectedTags.isNotEmpty() && years != null -> "Geen albums met deze tag uit ${YearFilter.label(years)}"
                        selectedTags.isNotEmpty() -> "Geen albums met deze tag"
                        years != null -> "Geen albums uit ${YearFilter.label(years)}"
                        else -> "Geen favorieten gevonden"
                    },
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else if (artistView) {
            LazyColumn(Modifier.fillMaxSize(), state = artistListState) {
                items(artists, key = { it.name.lowercase() }) { artist ->
                    ArtistRow(artist, onClick = { onOpenArtist(artist.name) })
                }
            }
        } else {
            LazyColumn(Modifier.fillMaxSize(), state = albumListState) {
                items(albums, key = { it.id }) { album ->
                    AlbumRow(album, onClick = { onOpenAlbum(album) })
                }
            }
        }
    }
}

/** Periode kiezen met een schuifbalk (per jaar) of in één tik een heel decennium. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun YearDialog(bounds: IntRange, current: IntRange?, onApply: (IntRange?) -> Unit, onDismiss: () -> Unit) {
    val start = current?.let { maxOf(it.first, bounds.first)..minOf(it.last, bounds.last) } ?: bounds
    var range by remember { mutableStateOf(start.first.toFloat()..start.last.toFloat()) }
    val chosen = range.start.toInt()..range.endInclusive.toInt()
    val decades = (bounds.first / 10 * 10..bounds.last step 10).toList()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Jaartal") },
        text = {
            Column {
                Text(
                    YearFilter.label(chosen),
                    Modifier.fillMaxWidth(),
                    style = MaterialTheme.typography.headlineSmall,
                    textAlign = TextAlign.Center,
                )
                if (bounds.first < bounds.last) {
                    RangeSlider(
                        value = range,
                        onValueChange = { range = it.start.roundToInt().toFloat()..it.endInclusive.roundToInt().toFloat() },
                        valueRange = bounds.first.toFloat()..bounds.last.toFloat(),
                        steps = bounds.last - bounds.first - 1,
                    )
                }
                Spacer(Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    decades.forEach { d ->
                        val decade = maxOf(d, bounds.first)..minOf(d + 9, bounds.last)
                        FilterChip(
                            selected = chosen == decade,
                            onClick = { range = decade.first.toFloat()..decade.last.toFloat() },
                            label = { Text("jaren ${"%02d".format(d % 100)}") },
                        )
                    }
                }
            }
        },
        confirmButton = {
            // Het hele bereik kiezen is hetzelfde als geen filter
            TextButton(onClick = { onApply(if (chosen == bounds) null else chosen) }) { Text("Toepassen") }
        },
        dismissButton = {
            if (current != null) TextButton(onClick = { onApply(null) }) { Text("Wissen") }
            else TextButton(onClick = onDismiss) { Text("Annuleren") }
        },
    )
}

/** Zoekbalk in plaats van de titelbalk: zoekt op artiest en titel terwijl je typt. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SearchBar(query: String, onQueryChange: (String) -> Unit, placeholder: String, onClose: () -> Unit) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) { focus.requestFocus() }
    TopAppBar(
        navigationIcon = { IconButton(onClick = onClose) { Icon(AppIcons.Back, contentDescription = "Zoeken sluiten") } },
        title = {
            TextField(
                value = query,
                onValueChange = onQueryChange,
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
                placeholder = { Text(placeholder) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                ),
            )
        },
        actions = {
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQueryChange(""); focus.requestFocus() }) {
                    Icon(AppIcons.Close, contentDescription = "Wissen")
                }
            }
        },
        windowInsets = NoInsets,
    )
}

@Composable
private fun ArtistRow(artist: ArtistIndex.Artist, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Cover(artist.albums.firstNotNullOfOrNull { it.cover }, 56)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(artist.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
            Text(
                if (artist.albums.size == 1) "1 album" else "${artist.albums.size} albums",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

// ---------------- Albums van één artiest ----------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArtistScreen(
    artist: String,
    albums: List<Album>,
    onOpenAlbum: (Album) -> Unit,
    onBack: () -> Unit,
    contentPadding: PaddingValues,
) {
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().padding(contentPadding)) {
        TopAppBar(
            title = {
                Column {
                    Text(artist, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        if (albums.size == 1) "1 album" else "${albums.size} albums",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            navigationIcon = { IconButton(onClick = onBack) { Icon(AppIcons.Back, contentDescription = "Terug") } },
            windowInsets = NoInsets, // Scaffold-padding bevat de statusbalk al
        )
        LazyColumn(Modifier.fillMaxSize()) {
            items(albums, key = { it.id }) { album ->
                AlbumRow(album, onClick = { onOpenAlbum(album) })
            }
        }
    }
}

@Composable
private fun AlbumRow(album: Album, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Cover(album.cover, 56)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(album.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
            Text(
                listOfNotNull(album.artist, album.year?.toString()).joinToString(" · "),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun Cover(cover: String?, sizeDp: Int) {
    AsyncImage(
        model = TidalImages.coverUrl(cover, if (sizeDp > 100) 640 else 160),
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = Modifier.size(sizeDp.dp).clip(RoundedCornerShape(6.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
    )
}

// ---------------- Album met tracklist ----------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlbumScreen(
    library: Library,
    album: Album,
    player: PlayerConnection,
    onBack: () -> Unit,
    contentPadding: PaddingValues,
) {
    BackHandler(onBack = onBack)
    var tracks by remember(album.id) { mutableStateOf<List<Track>?>(null) }
    var error by remember(album.id) { mutableStateOf<String?>(null) }
    LaunchedEffect(album.id) {
        try {
            tracks = library.tracks(album.id)
            if (tracks.isNullOrEmpty()) error = "Dit album is niet (meer) beschikbaar op Tidal."
        } catch (e: Exception) {
            error = "Tracks laden mislukt: ${e.message}"
            tracks = emptyList()
        }
    }
    val snapshot by library.snapshot.collectAsState()
    val refreshState by library.refreshState.collectAsState()
    val albumTags = snapshot.tags.filter { album.id in it.albumIds }
    var showTagDialog by rememberSaveable(album.id) { mutableStateOf(false) }
    if (showTagDialog) {
        TagDialog(library, album, snapshot, onDismiss = { showTagDialog = false })
    }

    Column(Modifier.fillMaxSize().padding(contentPadding)) {
        TopAppBar(
            title = { Text(album.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(AppIcons.Back, contentDescription = "Terug") } },
            windowInsets = NoInsets, // Scaffold-padding bevat de statusbalk al
        )
        LazyColumn(Modifier.fillMaxSize()) {
            item {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Cover(album.cover, 128)
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text(album.title, style = MaterialTheme.typography.titleLarge, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        Text(
                            listOfNotNull(album.artist, album.year?.toString()).joinToString(" · "),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(12.dp))
                        Button(onClick = { player.playAlbum(album.id) }, enabled = !tracks.isNullOrEmpty()) {
                            Icon(AppIcons.Play, contentDescription = null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Speel album")
                        }
                    }
                }
            }
            item {
                AlbumTags(
                    albumTags = albumTags,
                    loggedIn = refreshState != RefreshState.LoggedOut,
                    onEdit = { showTagDialog = true },
                )
            }
            when {
                tracks == null -> item {
                    Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                }
                error != null -> item {
                    Text(error!!, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error)
                }
                else -> items(tracks!!, key = { it.id }) { track ->
                    val current = player.currentMediaId == MediaIds.track(album.id, track.id)
                    TrackRow(track, current, current && player.isPlaying) {
                        if (current) player.togglePlay() else player.playTrack(album.id, track.id)
                    }
                    HorizontalDivider(Modifier.padding(start = 56.dp))
                }
            }
        }
    }
}

/** Tags van dit album, met een knop om ze te bewerken. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AlbumTags(albumTags: List<Tag>, loggedIn: Boolean, onEdit: () -> Unit) {
    FlowRow(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        albumTags.forEach { tag ->
            SuggestionChip(onClick = onEdit, enabled = loggedIn, label = { Text("#${tag.name}") })
        }
        AssistChip(
            onClick = onEdit,
            enabled = loggedIn,
            label = { Text(if (albumTags.isEmpty()) "Tags toevoegen" else "Tags") },
            leadingIcon = { Icon(AppIcons.Label, contentDescription = null, Modifier.size(18.dp)) },
        )
    }
}

/**
 * Tags van één album aan- en uitvinken, een nieuwe tag maken en lege tags verwijderen.
 * Elke wijziging gaat direct naar Tidal (en daarmee naar de desktop-app).
 */
@Composable
private fun TagDialog(library: Library, album: Album, snapshot: LibrarySnapshot, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf<String?>(null) } // tagnaam waar een wijziging voor loopt
    var error by remember { mutableStateOf<String?>(null) }
    var newName by rememberSaveable { mutableStateOf("") }
    var confirmDelete by remember { mutableStateOf<String?>(null) }

    fun run(key: String, action: suspend () -> Unit) {
        if (busy != null) return
        busy = key
        error = null
        scope.launch {
            try {
                action()
            } catch (e: Exception) {
                error = e.message ?: e.javaClass.simpleName
            } finally {
                busy = null
            }
        }
    }

    fun create() = run(NEW_TAG) {
        library.createTag(newName, album)
        newName = ""
    }

    confirmDelete?.let { name ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("#$name verwijderen?") },
            text = { Text("De tag bevat geen albums meer en verdwijnt ook uit de desktop-app.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = null
                    run(name) { library.deleteTag(name) }
                }) { Text("Verwijderen") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Annuleren") } },
        )
    }

    AlertDialog(
        // Niet sluiten midden in een wijziging (die zou dan half worden afgebroken)
        onDismissRequest = { if (busy == null) onDismiss() },
        title = { Text("Tags") },
        text = {
            Column {
                Text(
                    album.title,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(8.dp))
                Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                    if (snapshot.tags.isEmpty()) {
                        Text("Nog geen tags.", Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    snapshot.tags.forEach { tag ->
                        val checked = album.id in tag.albumIds
                        val count = snapshot.albums.count { it.id in tag.albumIds }
                        Row(
                            Modifier.fillMaxWidth()
                                .clickable(enabled = busy == null) { run(tag.name) { library.setAlbumTag(album, tag.name, !checked) } },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                                if (busy == tag.name) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                                else Checkbox(checked = checked, onCheckedChange = null, enabled = busy == null)
                            }
                            Text("#${tag.name}", Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                "$count",
                                Modifier.padding(horizontal = 8.dp),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (count == 0) {
                                IconButton(onClick = { confirmDelete = tag.name }, enabled = busy == null) {
                                    Icon(AppIcons.Delete, contentDescription = "#${tag.name} verwijderen")
                                }
                            } else {
                                Spacer(Modifier.width(48.dp))
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text("Nieuwe tag") },
                        prefix = { Text("#") },
                        singleLine = true,
                        enabled = busy == null,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { if (newName.isNotBlank()) create() }),
                    )
                    Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                        if (busy == NEW_TAG) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        else IconButton(onClick = ::create, enabled = busy == null && newName.isNotBlank()) {
                            Icon(AppIcons.Add, contentDescription = "Tag aanmaken")
                        }
                    }
                }
                error?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss, enabled = busy == null) { Text("Klaar") } },
    )
}

private const val NEW_TAG = "\u0000nieuw"

@Composable
private fun TrackRow(track: Track, current: Boolean, playing: Boolean, onClick: () -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(28.dp), contentAlignment = Alignment.CenterStart) {
            if (current) Icon(if (playing) AppIcons.Pause else AppIcons.Play, null, Modifier.size(18.dp), tint = accent)
            else Text("${track.trackNumber}", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        Text(
            track.title,
            Modifier.weight(1f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            color = if (current) accent else MaterialTheme.colorScheme.onSurface,
        )
        Text(
            PlaybackTime.format(track.duration * 1000L),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

// ---------------- Minispeler ----------------

@Composable
fun MiniPlayer(player: PlayerConnection, albumCover: String?, onOpen: () -> Unit) {
    if (player.currentMediaId == null) return
    Surface(tonalElevation = 3.dp, shadowElevation = 6.dp) {
        // De app tekent tot de schermrand: houd de knoppen boven de navigatiebalk (terug/home)
        Column(Modifier.navigationBarsPadding()) {
            player.error?.let {
                Text(
                    it,
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Row(
                Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Cover(albumCover, 44)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(player.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                    Text(
                        player.artist,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = player::previous) { Icon(AppIcons.SkipPrevious, contentDescription = "Vorige") }
                IconButton(onClick = player::togglePlay) {
                    if (player.isBuffering && !player.isPlaying) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                    else Icon(if (player.isPlaying) AppIcons.Pause else AppIcons.Play, contentDescription = "Afspelen/pauze")
                }
                IconButton(onClick = player::next, enabled = player.hasNext) { Icon(AppIcons.SkipNext, contentDescription = "Volgende") }
            }
            Timeline(player)
        }
    }
}

/** Voortgang van de huidige track; tikken of slepen op de balk spoelt door. */
@Composable
private fun Timeline(player: PlayerConnection) {
    // Positie bijwerken zolang er gespeeld wordt; bij pauze één keer
    LaunchedEffect(player.isPlaying, player.currentMediaId) {
        player.updatePosition()
        while (player.isPlaying) {
            delay(500)
            player.updatePosition()
        }
    }
    var dragging by remember { mutableStateOf<Float?>(null) } // positie (ms) tijdens slepen
    val duration = player.durationMs
    val shown = dragging?.toLong() ?: player.positionMs
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TimeText(PlaybackTime.format(shown))
        Slider(
            value = if (duration > 0) shown.coerceIn(0L, duration).toFloat() else 0f,
            onValueChange = { dragging = it },
            onValueChangeFinished = {
                dragging?.let { player.seekTo(it.toLong()) }
                dragging = null
            },
            valueRange = 0f..duration.coerceAtLeast(1L).toFloat(),
            enabled = player.canSeek,
            modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
        )
        TimeText(if (duration > 0) PlaybackTime.format(duration) else "–:––")
    }
}

@Composable
private fun TimeText(text: String) {
    Text(
        text,
        // Cijfers even breed: de tijden verspringen niet tijdens het afspelen
        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
