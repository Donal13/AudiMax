package com.donnydon.audimax.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.donnydon.audimax.data.db.ShelfBook
import com.donnydon.audimax.data.db.ShelfEntity
import com.donnydon.audimax.data.library.NaturalOrder
import com.donnydon.audimax.ui.Format
import com.donnydon.audimax.ui.GroupKind
import com.donnydon.audimax.ui.LocalContainer
import com.donnydon.audimax.ui.LocalNav
import com.donnydon.audimax.ui.Routes
import com.donnydon.audimax.ui.components.BackButton
import com.donnydon.audimax.ui.components.BookRow
import com.donnydon.audimax.ui.components.ConfirmDialog
import com.donnydon.audimax.ui.components.TextDialog
import kotlinx.coroutines.launch

/** The books of one author, series, narrator or shelf. For shelves, [name] is the shelf's id. */
@Composable
fun GroupScreen(kind: GroupKind, name: String) {
    val container = LocalContainer.current
    val nav = LocalNav.current
    val all by remember { container.db.books().observeAll() }.collectAsStateWithLifecycle(emptyList())
    val shelves by remember { container.db.shelves().observe() }.collectAsStateWithLifecycle(emptyList())
    val entries by remember { container.db.shelves().observeEntries() }.collectAsStateWithLifecycle(emptyList())
    val shelfId = if (kind == GroupKind.SHELF) name.toLong() else -1
    val shelf = shelves.firstOrNull { it.shelf.id == shelfId }?.shelf

    val books = if (kind == GroupKind.SHELF) {
        val ids = entries.filter { it.shelfId == shelfId }.map { it.bookId }.toSet()
        all.filter { it.id in ids }
    } else {
        all.filter { kind.of(it).equals(name, ignoreCase = true) }
    }.sortedWith(
        compareBy<com.donnydon.audimax.data.db.BookEntity> { if (kind == GroupKind.AUTHOR) it.series.lowercase() else "" }
            .thenBy { if (kind == GroupKind.SHELF) 0.0 else it.seriesIndex ?: Double.MAX_VALUE }
            .then(compareBy(NaturalOrder) { it.title })
    )

    var menu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            navigationIcon = { BackButton() },
            title = {
                Column {
                    Text(if (kind == GroupKind.SHELF) shelf?.name.orEmpty() else name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        Format.count(books.size, "book") + ", " + Format.length(books.sumOf { it.durationMs }),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            actions = {
                if (shelf != null) {
                    IconButton({ menu = true }) { Icon(Icons.Filled.MoreVert, "Actions") }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem({ Text("Rename shelf") }, { menu = false; renaming = true })
                        DropdownMenuItem({ Text("Delete shelf") }, { menu = false; deleting = true })
                    }
                }
            },
        )
        LazyColumn(Modifier.fillMaxSize()) {
            if (books.isEmpty() && shelf != null) {
                item {
                    Text(
                        "This shelf is empty. Open a book and choose \"Shelves\" to put it here, or long-press books in the library.",
                        Modifier.padding(32.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(books, key = { it.id }) { b ->
                val place = b.seriesIndex?.takeIf { kind == GroupKind.SERIES }?.let { Format.number(it) + ". " }.orEmpty()
                BookRow(b, prefix = place) { nav.navigate(Routes.book(b.id)) }
            }
        }
    }
    if (renaming && shelf != null) TextDialog("Rename shelf", shelf.name, "Name", onDismiss = { renaming = false }) {
        renaming = false
        container.scope.launch { container.db.shelves().rename(shelf.id, it) }
    }
    if (deleting && shelf != null) ConfirmDialog(
        "Delete \"${shelf.name}\"?", "The books on it stay in your library.", "Delete", { deleting = false },
    ) {
        nav.popBackStack()
        container.scope.launch { container.db.shelves().delete(shelf.id) }
    }
}

/** Puts books on shelves, or takes them off. */
@Composable
fun ShelfPicker(bookIds: List<Long>, shelves: List<ShelfEntity>, onDismiss: () -> Unit, onDone: () -> Unit) {
    val container = LocalContainer.current
    val entries by remember { container.db.shelves().observeEntries() }.collectAsStateWithLifecycle(emptyList())
    var creating by remember { mutableStateOf(false) }

    if (creating) {
        TextDialog("New shelf", label = "Name", confirm = "Create", onDismiss = { creating = false }) { name ->
            creating = false
            container.scope.launch {
                val id = container.db.shelves().insert(ShelfEntity(name = name, createdAt = System.currentTimeMillis()))
                bookIds.forEach { container.db.shelves().add(ShelfBook(id, it)) }
            }
        }
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Shelves") },
        text = {
            LazyColumn(Modifier.heightIn(max = 360.dp)) {
                items(shelves, key = { it.id }) { s ->
                    val on = bookIds.all { id -> entries.any { it.shelfId == s.id && it.bookId == id } }
                    val toggle = {
                        container.scope.launch {
                            bookIds.forEach { id ->
                                if (on) container.db.shelves().remove(s.id, id) else container.db.shelves().add(ShelfBook(s.id, id))
                            }
                        }
                        Unit
                    }
                    Row(Modifier.fillMaxWidth().clickable(onClick = toggle), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(on, { toggle() })
                        Text(s.name)
                    }
                }
                item { TextButton({ creating = true }) { Text("New shelf") } }
            }
        },
        confirmButton = { TextButton(onDone) { Text("Done") } },
    )
}
