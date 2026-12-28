package com.donnydon.audimax.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Forward30
import androidx.compose.material.icons.filled.Forward5
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Replay30
import androidx.compose.material.icons.filled.Replay5
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

object SkipIcons {
    fun back(sec: Int): ImageVector = when (sec) {
        5 -> Icons.Filled.Replay5
        10 -> Icons.Filled.Replay10
        30 -> Icons.Filled.Replay30
        else -> Icons.Filled.Replay
    }

    fun forward(sec: Int): ImageVector? = when (sec) {
        5 -> Icons.Filled.Forward5
        10 -> Icons.Filled.Forward10
        30 -> Icons.Filled.Forward30
        else -> null
    }
}

/** A round arrow with the number of seconds in it, for any number. */
@Composable
fun SkipButton(seconds: Int, forward: Boolean, size: Dp = 56.dp, onClick: () -> Unit) {
    val label = if (forward) "Forward $seconds seconds" else "Back $seconds seconds"
    val ready = if (forward) SkipIcons.forward(seconds) else SkipIcons.back(seconds).takeIf { it != Icons.Filled.Replay }
    IconButton(onClick, Modifier.size(size)) {
        if (ready != null) {
            Icon(ready, label, Modifier.size(size * 0.68f))
        } else {
            Box(contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Replay, label, Modifier.size(size * 0.68f).scale(if (forward) -1f else 1f, 1f))
                Text("$seconds", fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = size * 0.07f))
            }
        }
    }
}
