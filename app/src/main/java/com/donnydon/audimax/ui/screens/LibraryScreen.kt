package com.donnydon.audimax.ui.screens

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.LibraryBooks
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import com.donnydon.audimax.data.db.BookEntity
import com.donnydon.audimax.data.db.ShelfEntity
import com.donnydon.audimax.data.db.ShelfWithCount
import com.donnydon.audimax.data.library.NaturalOrder
import com.donnydon.audimax.data.library.Series
import com.donnydon.audimax.data.settings.LibrarySort
import com.donnydon.audimax.playback.matches
import com.donnydon.audimax.ui.AskForNotifications
import com.donnydon.audimax.ui.Format
import com.donnydon.audimax.ui.GroupKind
import com.donnydon.audimax.ui.LocalContainer
import com.donnydon.audimax.ui.LocalNav
import com.donnydon.audimax.ui.LocalSnackbar
import com.donnydon.audimax.ui.Routes
import com.donnydon.audimax.ui.components.BookRow
import com.donnydon.audimax.ui.components.BookTile
import com.donnydon.audimax.ui.components.ConfirmDialog
import com.donnydon.audimax.ui.components.Cover
import com.donnydon.audimax.ui.components.EmptyState
import com.donnydon.audimax.ui.components.TextDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

private enum class View(val label: String) {
    BOOKS("Books"), AUTHORS("Authors"), SERIES("Series"), NARRATORS("Narrators"), SHELVES("Shelves")
}

private enum class Filter(val label: String) {
    ALL("All"), STARTED("In progress"), NEW("Not started"), FINISHED("Finished");

    fun accepts(b: BookEntity) = when (this) {
        ALL -> true
        STARTED -> b.isStarted
        NEW -> !b.isStarted && !b.isFinished
        FINISHED -> b.isFinished
    }
}

private val LibrarySort.label
    get() = when (this) {
        LibrarySort.RECENTLY_PLAYED -> "Recently played"
        LibrarySort.TITLE -> "Title"
        LibrarySort.AUTHOR -> "Author"
        LibrarySort.DATE_ADDED -> "Recently added"
        LibrarySort.LENGTH -> "Length"
    }

private fun List<BookEntity>.sortedFor(sort: LibrarySort): List<BookEntity> {
    val byTitle = compareBy(NaturalOrder) { b: BookEntity -> sortTitle(b.title) }
    return when (sort) {
        LibrarySort.RECENTLY_PLAYED -> sortedWith(compareByDescending<BookEntity> { maxOf(it.lastPlayedAt, it.addedAt) }.then(byTitle))
        LibrarySort.TITLE -> sortedWith(byTitle)
        LibrarySort.AUTHOR -> sortedWith(
            compareBy<BookEntity> { it.author.isEmpty() }.thenBy { it.author.lowercase() }
                .thenBy { it.series.lowercase() }.thenBy { it.seriesIndex ?: 0.0 }.then(byTitle)
        )
        LibrarySort.DATE_ADDED -> sortedWith(compareByDescending<BookEntity> { it.addedAt }.then(byTitle))
        LibrarySort.LENGTH -> sortedWith(compareByDescending<BookEntity> { it.durationMs }.then(byTitle))
    }
}

/** "The Hobbit" belongs under H. */
private fun sortTitle(title: String) = title.lowercase().removePrefix("the ").removePrefix("a ").removePrefix("an ")

@Composable
fun rememberFolderPicker(): () -> Unit {
    val container = LocalContainer.current
    val scope = rememberCoroutineScope()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) scope.launch { container.library.addFolder(uri) }
    }
    return { launcher.launch(null) }
}

@UnstableApi
@Composable
fun LibraryScreen() {
    val container = LocalContainer.current
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val settings by container.settings.settings.collectAsStateWithLifecycle()
    val books by remember { container.db.books().observeAll() }.collectAsStateWithLifecycle(null)
    val folders by remember { container.db.folders().observe() }.collectAsStateWithLifecycle(null)
    val shelves by remember { container.db.shelves().observe() }.collectAsStateWithLifecycle(emptyList())
    val scan by container.library.scanner.state.collectAsStateWithLifecycle()
    val places by container.library.savedPlaces.collectAsStateWithLifecycle()

    var view by rememberSaveable { mutableStateOf(View.BOOKS) }
    var filter by rememberSaveable { mutableStateOf(Filter.ALL) }
    var query by rememberSaveable { mutableStateOf<String?>(null) }
    var selected by rememberSaveable { mutableStateOf(emptyList<Long>()) }
    val pickFolder = rememberFolderPicker()

    BackHandler(selected.isNotEmpty() || query != null) { if (selected.isNotEmpty()) selected = emptyList() else query = null }

    val all = books ?: return
    Column(Modifier.fillMaxSize()) {
        when {
            selected.isNotEmpty() -> SelectionBar(all, selected, shelves.map { it.shelf }) { selected = emptyList() }
            query != null -> SearchBar(query!!, { query = it }) { query = null }
            else -> LibraryBar(settings.libraryGrid, settings.librarySort, view == View.BOOKS, onSearch = { query = "" })
        }
        if (scan.running && scan.total > 0) {
            LinearProgressIndicator({ scan.done.toFloat() / scan.total }, Modifier.fillMaxWidth())
            Text(
                "Reading new files: ${scan.done} of ${scan.total}", style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            )
        }
        if (all.isEmpty() && query == null) {
            when {
                folders?.isEmpty() == true -> EmptyState(
                    Icons.AutoMirrored.Filled.LibraryBooks, "Add your audiobooks",
                    "Choose the folder where you keep them. AudiMax finds the books in it and in every folder below, and never changes your files.\n\n" +
                        "Android doesn't let apps use the whole Download folder; pick or make a folder inside it.",
                ) { Button(pickFolder) { Text("Choose folder") } }
                !scan.running && folders != null -> EmptyState(
                    Icons.AutoMirrored.Filled.LibraryBooks, "No audiobooks found",
                    "There are no audio files in the folders you chose.",
                ) { Button(pickFolder) { Text("Add another folder") } }
            }
            return
        }
        if (all.isNotEmpty()) AskForNotifications()

        if (query == null && selected.isEmpty()) {
            PrimaryScrollableTabRow(selectedTabIndex = view.ordinal, edgePadding = 8.dp, containerColor = Color.Transparent) {
                View.entries.forEach { v -> Tab(v == view, { view = v }, text = { Text(v.label) }, unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
        PullToRefreshBox(isRefreshing = scan.running && scan.total == 0, onRefresh = { container.library.rescan() }, Modifier.weight(1f)) {
            val q = query
            when {
                q != null || view == View.BOOKS -> {
                    val shown = remember(all, filter, q, settings.librarySort) {
                        (if (q != null) all.filter { it.matches(q) } else all.filter(filter::accepts)).sortedFor(settings.librarySort)
                    }
                    BookList(
                        shown, settings.libraryGrid, selected,
                        onSelect = { id -> selected = if (id in selected) selected - id else selected + id },
                        header = {
                            if (q == null) Column {
                                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp), Arrangement.spacedBy(8.dp)) {
                                    Filter.entries.forEach { f -> FilterChip(f == filter, { filter = f }, { Text(f.label) }) }
                                }
                                if (filter == Filter.ALL && selected.isEmpty()) {
                                    if (places.isNotEmpty() && settings.loaded && !settings.offeredPlaces) SavedPlacesCard(places.size)
                                    val next = remember(all) { Series.upNext(all) }
                                    val current = all.filter { it.isStarted && !it.missing && it.id != next?.id }.maxByOrNull { it.lastPlayedAt }
                                    next?.let { BookCard(it, "Next in ${it.series}") }
                                    current?.let { BookCard(it, "Continue listening") }
                                }
                            }
                        },
                        empty = if (q != null) "No books match \"$q\"" else "Nothing here",
                    )
                }
                view == View.SHELVES -> ShelfList(shelves)
                else -> GroupList(all, view)
            }
        }
    }
}

@UnstableApi
@Composable
private fun LibraryBar(grid: Boolean, sort: LibrarySort, showOptions: Boolean, onSearch: () -> Unit) {
    val container = LocalContainer.current
    val scope = rememberCoroutineScope()
    var sorting by remember { mutableStateOf(false) }
    TopAppBar(
        title = { Text("AudiMax", fontWeight = FontWeight.Bold) },
        actions = {
            IconButton(onSearch) { Icon(Icons.Filled.Search, "Search") }
            if (showOptions) {
                IconButton({ scope.launch { container.settings.setLibraryGrid(!grid) } }) {
                    Icon(if (grid) Icons.AutoMirrored.Filled.ViewList else Icons.Filled.GridView, if (grid) "Show as list" else "Show as grid")
                }
                Box {
                    IconButton({ sorting = true }) { Icon(Icons.AutoMirrored.Filled.Sort, "Sort") }
                    DropdownMenu(sorting, { sorting = false }) {
                        LibrarySort.entries.forEach { s ->
                            DropdownMenuItem(
                                text = { Text(s.label) },
                                trailingIcon = { if (s == sort) Icon(Icons.Filled.Check, "Current") },
                                onClick = {
                                    sorting = false
                                    scope.launch { container.settings.setLibrarySort(s) }
                                },
                            )
                        }
                    }
                }
            }
        },
    )
}

@Composable
private fun SearchBar(query: String, onChange: (String) -> Unit, onClose: () -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    TopAppBar(
        navigationIcon = { IconButton(onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Close search") } },
        title = {
            TextField(
                query, onChange, placeholder = { Text("Title, author, narrator, series") }, singleLine = true,
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                ),
            )
        },
        actions = { if (query.isNotEmpty()) IconButton({ onChange("") }) { Icon(Icons.Filled.Close, "Clear") } },
    )
}

/** What can be done with the books picked by long-pressing. */
@UnstableApi
@Composable
private fun SelectionBar(all: List<BookEntity>, selected: List<Long>, shelves: List<ShelfEntity>, onDone: () -> Unit) {
    val container = LocalContainer.current
    val snackbar = LocalSnackbar.current
    var menu by remember { mutableStateOf(false) }
    var choosingShelf by remember { mutableStateOf(false) }
    var combining by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    val books = selected.mapNotNull { id -> all.firstOrNull { it.id == id } }

    TopAppBar(
        navigationIcon = { IconButton(onDone) { Icon(Icons.Filled.Close, "Cancel selection") } },
        title = { Text("${selected.size} selected") },
        actions = {
            IconButton({ menu = true }) { Icon(Icons.Filled.MoreVert, "Actions") }
            DropdownMenu(menu, { menu = false }) {
                @Composable
                fun item(text: String, action: () -> Unit) = DropdownMenuItem({ Text(text) }, {
                    menu = false
                    action()
                })
                item("Add to shelf") { choosingShelf = true }
                if (books.size > 1) item("Combine into one book") { combining = true }
                item("Mark as finished") {
                    container.scope.launch { books.forEach { container.library.setFinished(it.id, true) } }
                    books.forEach { container.player.closeBook(it.id) }
                    onDone()
                }
                item("Mark as not finished") {
                    container.scope.launch { books.forEach { container.library.setFinished(it.id, false) } }
                    onDone()
                }
                item("Remove from library") { removing = true }
            }
        },
    )
    if (choosingShelf) ShelfPicker(selected, shelves, onDismiss = { choosingShelf = false }) {
        choosingShelf = false
        onDone()
    }
    if (combining) {
        val sameFolder = books.map { it.key.substringBefore(':') }.distinct().size == 1
        val ordered = books.sortedWith(compareBy(NaturalOrder) { it.title })
        if (sameFolder) {
            ConfirmDialog(
                "Combine ${books.size} books?",
                "They become one book, in this order:\n\n" + ordered.joinToString("\n") { "• ${it.title}" } +
                    "\n\nBookmarks are kept. Your files aren't changed.",
                "Combine", { combining = false },
            ) {
                books.forEach { container.player.closeBook(it.id) }
                container.scope.launch { container.library.combine(ordered.map { it.id }) }
                onDone()
            }
        } else {
            LaunchedEffect(Unit) {
                combining = false
                snackbar.showSnackbar("Only books from the same library folder can be combined")
            }
        }
    }
    if (removing) {
        ConfirmDialog(
            "Remove ${Format.count(books.size, "book")}?",
            "Your files stay on the phone. You can bring removed books back from Settings.",
            "Remove", { removing = false },
        ) {
            books.forEach { container.player.closeBook(it.id) }
            container.scope.launch { books.forEach { container.db.books().setHidden(it.id, true) } }
            onDone()
        }
    }
}

@UnstableApi
@Composable
private fun BookList(
    books: List<BookEntity>,
    grid: Boolean,
    selected: List<Long>,
    onSelect: (Long) -> Unit,
    header: @Composable () -> Unit,
    empty: String,
) {
    val nav = LocalNav.current
    val open = { b: BookEntity -> if (selected.isNotEmpty()) onSelect(b.id) else nav.navigate(Routes.book(b.id)) }
    LazyVerticalGrid(
        columns = if (grid) GridCells.Adaptive(150.dp) else GridCells.Fixed(1),
        contentPadding = PaddingValues(start = if (grid) 6.dp else 0.dp, end = if (grid) 6.dp else 0.dp, top = 8.dp, bottom = 16.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) { header() }
        if (books.isEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Text(empty, Modifier.padding(32.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        items(books, key = { it.id }) { b ->
            if (grid) BookTile(b, b.id in selected, { open(b) }, { onSelect(b.id) }, Modifier.animateItem())
            else BookRow(b, b.id in selected, onLongClick = { onSelect(b.id) }) { open(b) }
        }
    }
}

/** Offers, once, to carry on where the listener was in another audiobook app. */
@UnstableApi
@Composable
private fun SavedPlacesCard(books: Int) {
    val container = LocalContainer.current
    val snackbar = LocalSnackbar.current
    fun answered() = container.scope.launch { container.settings.setOfferedPlaces() }
    val take = rememberTakePlaces()
    Card(
        colors = CardDefaults.cardColors(MaterialTheme.colorScheme.secondaryContainer),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 10.dp),
    ) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 6.dp)) {
            Text("Carry on where you were?", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(
                "Smart AudioBook Player saved your place in ${Format.count(books, "book")}. AudiMax can start from there.",
                Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium,
            )
            Row(Modifier.fillMaxWidth(), Arrangement.End) {
                TextButton({
                    answered()
                    container.scope.launch(Dispatchers.Main) { snackbar.showSnackbar("You can still do this in Settings") }
                }) { Text("Not now") }
                TextButton({
                    answered()
                    take()
                }) { Text("Use my places") }
            }
        }
    }
}

/** Takes over the places another app saved, and says how many there were. */
@UnstableApi
@Composable
fun rememberTakePlaces(): () -> Unit {
    val container = LocalContainer.current
    val snackbar = LocalSnackbar.current
    return {
        // Not tied to the screen: the card that started this goes away at once.
        container.scope.launch(Dispatchers.Main) {
            container.library.savedPlaces.value.forEach { container.player.closeBook(it.bookId) }
            val books = container.library.takeSavedPlaces()
            snackbar.showSnackbar("Found your place in ${Format.count(books, "book")}")
        }
    }
}

/** One book to go on with. */
@UnstableApi
@Composable
fun BookCard(book: BookEntity, label: String) {
    val container = LocalContainer.current
    val nav = LocalNav.current
    val now by container.nowPlaying.state.collectAsStateWithLifecycle()
    val playing = now.isPlaying && now.bookId == book.id
    Card(
        onClick = { nav.navigate(Routes.book(book.id)) },
        colors = CardDefaults.cardColors(MaterialTheme.colorScheme.primaryContainer),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 10.dp),
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Cover(book.coverPath, book.title, Modifier.size(84.dp))
            Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    book.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                Text(Format.length(book.remainingMs) + if (book.isStarted) " left" else "", style = MaterialTheme.typography.bodySmall)
                if (book.isStarted) LinearProgressIndicator(
                    progress = { book.progress }, drawStopIndicator = {}, gapSize = 0.dp,
                    trackColor = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.18f),
                    modifier = Modifier.padding(top = 8.dp).fillMaxWidth().height(5.dp).clip(CircleShape),
                )
            }
            FilledIconButton({ container.player.toggle(book.id) }, Modifier.size(52.dp)) {
                Icon(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (playing) "Pause" else "Play", Modifier.size(30.dp))
            }
        }
    }
}

@Composable
private fun GroupList(books: List<BookEntity>, view: View) {
    val nav = LocalNav.current
    val kind = when (view) {
        View.AUTHORS -> GroupKind.AUTHOR
        View.SERIES -> GroupKind.SERIES
        else -> GroupKind.NARRATOR
    }
    val groups = remember(books, kind) {
        books.groupBy { kind.of(it) }.filterKeys { it.isNotEmpty() }.toSortedMap(String.CASE_INSENSITIVE_ORDER).toList()
    }
    if (groups.isEmpty()) {
        Text(
            "None of your books say who their ${view.label.lowercase()} are. You can add this by editing a book.".takeIf { view != View.SERIES }
                ?: "None of your books say which series they belong to. You can add this by editing a book.",
            Modifier.fillMaxSize().padding(32.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 8.dp)) {
        items(groups, key = { it.first }) { (name, members) ->
            GroupRow(name, members) { nav.navigate(Routes.group(kind, name)) }
        }
    }
}

@Composable
private fun GroupRow(name: String, members: List<BookEntity>, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val first = members.firstOrNull { it.coverPath != null } ?: members.first()
        Cover(first.coverPath, first.title, Modifier.size(56.dp), 10.dp)
        Column(Modifier.padding(start = 14.dp)) {
            Text(name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Text(
                Format.count(members.size, "book"), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ShelfList(shelves: List<ShelfWithCount>) {
    val container = LocalContainer.current
    val nav = LocalNav.current
    var creating by remember { mutableStateOf(false) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 8.dp)) {
        item {
            Row(
                Modifier.fillMaxWidth().clickable { creating = true }.padding(16.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Add, null, tint = MaterialTheme.colorScheme.primary)
                Text("New shelf", Modifier.padding(start = 16.dp), color = MaterialTheme.colorScheme.primary)
            }
        }
        items(shelves, key = { it.shelf.id }) { s ->
            Row(
                Modifier.fillMaxWidth().clickable { nav.navigate(Routes.group(GroupKind.SHELF, s.shelf.id.toString())) }.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.AutoMirrored.Filled.LibraryBooks, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Column(Modifier.padding(start = 16.dp)) {
                    Text(s.shelf.name, style = MaterialTheme.typography.bodyLarge)
                    Text(
                        Format.count(s.bookCount, "book"), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
    if (creating) TextDialog("New shelf", label = "Name", confirm = "Create", onDismiss = { creating = false }) { name ->
        creating = false
        container.scope.launch { container.db.shelves().insert(ShelfEntity(name = name, createdAt = System.currentTimeMillis())) }
    }
}

fun GroupKind.of(b: BookEntity): String = when (this) {
    GroupKind.AUTHOR -> b.author
    GroupKind.SERIES -> b.series
    GroupKind.NARRATOR -> b.narrator
    GroupKind.SHELF -> ""
}
