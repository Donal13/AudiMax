package com.donnydon.audimax.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.donnydon.audimax.data.db.BookEntity
import com.donnydon.audimax.ui.Format
import com.donnydon.audimax.ui.LocalContainer
import com.donnydon.audimax.ui.LocalNav
import com.donnydon.audimax.ui.components.BackButton
import com.donnydon.audimax.ui.components.Cover
import kotlinx.coroutines.launch

@Composable
fun EditBookScreen(id: Long) {
    val container = LocalContainer.current
    val book by produceState<BookEntity?>(null, id) { value = container.db.books().get(id) }
    book?.let { EditForm(it) }
}

@Composable
private fun EditForm(book: BookEntity) {
    val container = LocalContainer.current
    val nav = LocalNav.current
    var title by rememberSaveable { mutableStateOf(book.title) }
    var author by rememberSaveable { mutableStateOf(book.author) }
    var narrator by rememberSaveable { mutableStateOf(book.narrator) }
    var series by rememberSaveable { mutableStateOf(book.series) }
    var index by rememberSaveable { mutableStateOf(book.seriesIndex?.let(Format::number).orEmpty()) }
    var year by rememberSaveable { mutableStateOf(book.year) }
    var description by rememberSaveable { mutableStateOf(book.description) }
    var cover by rememberSaveable { mutableStateOf<Uri?>(null) }
    val pickCover = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { if (it != null) cover = it }

    Column(Modifier.fillMaxSize().imePadding()) {
        TopAppBar(
            navigationIcon = { BackButton() },
            title = { Text("Edit details") },
            actions = {
                TextButton(enabled = title.isNotBlank(), onClick = {
                    val edited = book.copy(
                        title = title.trim(), author = author.trim(), narrator = narrator.trim(), series = series.trim(),
                        seriesIndex = index.replace(',', '.').toDoubleOrNull().takeIf { series.isNotBlank() },
                        year = year.trim(), description = description.trim(),
                    )
                    val picked = cover
                    container.scope.launch { container.library.saveDetails(edited, picked) }
                    nav.popBackStack()
                }) { Text("Save") }
            },
        )
        Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp), Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (cover != null) {
                    AsyncImage(cover, null, Modifier.size(110.dp).clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Crop)
                } else {
                    Cover(book.coverPath, book.title, Modifier.size(110.dp))
                }
                OutlinedButton(
                    { pickCover.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    Modifier.padding(start = 16.dp),
                ) { Text("Change cover") }
            }
            val words = KeyboardOptions(capitalization = KeyboardCapitalization.Words)
            val full = Modifier.fillMaxWidth()
            OutlinedTextField(title, { title = it }, full, label = { Text("Title") }, keyboardOptions = words)
            OutlinedTextField(author, { author = it }, full, label = { Text("Author") }, keyboardOptions = words, singleLine = true)
            OutlinedTextField(narrator, { narrator = it }, full, label = { Text("Narrator") }, keyboardOptions = words, singleLine = true)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(series, { series = it }, Modifier.weight(1f), label = { Text("Series") }, keyboardOptions = words, singleLine = true)
                OutlinedTextField(
                    index, { index = it }, Modifier.width(96.dp), label = { Text("No.") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
            }
            OutlinedTextField(
                year, { year = it }, Modifier.width(120.dp), label = { Text("Year") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
            OutlinedTextField(description, { description = it }, full, label = { Text("Description") }, minLines = 3, maxLines = 10)
            Text(
                "Changes are kept in AudiMax. Your files stay as they are.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (book.edited || book.customCover) {
                TextButton({
                    container.scope.launch { container.library.resetDetails(book.id) }
                    nav.popBackStack()
                }) { Text("Go back to the details in the files") }
            }
        }
    }
}
