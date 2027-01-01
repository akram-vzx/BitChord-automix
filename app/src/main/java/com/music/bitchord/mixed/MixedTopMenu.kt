package com.music.bitchord.mixed

import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/** The three dots in the host's top bar on a mixed playlist's page: what the page's own menu used to hold. */
@Composable
fun MixedTopMenu() {
    val actions by MixedUiState.pageActions.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(Icons.Rounded.MoreHoriz, contentDescription = "More", tint = MaterialTheme.colorScheme.onSurface)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text("Rename") }, onClick = { open = false; actions?.onRename?.invoke() })
            if ((actions?.pending ?: 0) > 0) {
                DropdownMenuItem(text = { Text("Retry downloads") }, onClick = { open = false; actions?.onRetry?.invoke() })
            }
            DropdownMenuItem(text = { Text("Delete playlist") }, onClick = { open = false; actions?.onDelete?.invoke() })
        }
    }
}
