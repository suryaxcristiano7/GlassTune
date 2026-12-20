package com.nocturne.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nocturne.app.player.PlayerController
import dev.chrisbanes.haze.HazeState

@Composable
fun QueueScreen(
    hazeState: HazeState,
    onBack: () -> Unit,
    bottomPadding: Dp
) {
    val state by PlayerController.state.collectAsState()

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 48.dp, bottom = bottomPadding)
    ) {
        item {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier.size(42.dp).glass(hazeState, CircleShape)
                        .clickable { onBack() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back",
                        tint = Color.White, modifier = Modifier.size(22.dp)
                    )
                }
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        "Queue",
                        style = MaterialTheme.typography.titleLarge,
                        color = NocturneColors.TextPrimary
                    )
                    Text(
                        songCount(state.queue.size),
                        style = MaterialTheme.typography.bodySmall,
                        color = NocturneColors.TextSecondary
                    )
                }
                if (state.queue.size > 1) {
                    Text(
                        "Clear",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = LocalAccent.current,
                        modifier = Modifier.clickable {
                            PlayerController.clearQueueKeepingCurrent()
                        }.padding(8.dp)
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
        }

        if (state.queue.isEmpty()) {
            item {
                EmptyState("Queue is empty", "Play a song and it will show up here.")
            }
        } else {
            val current = state.current
            if (current != null) {
                item {
                    SectionHeader("Now playing")
                    SongRow(current, onClick = {})
                    Spacer(Modifier.height(8.dp))
                    SectionHeader("Next up")
                }
            }
            val upcoming = state.queue.drop(state.currentIndex + 1)
            if (upcoming.isEmpty()) {
                item {
                    Text(
                        "Nothing after this — radio will keep it going.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = NocturneColors.TextSecondary,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp)
                    )
                }
            } else {
                itemsIndexed(upcoming, key = { i, s -> "${s.key}-$i" }) { i, song ->
                    val absoluteIndex = state.currentIndex + 1 + i
                    SwipeRemoveRow(
                        onRemove = { PlayerController.removeQueueItem(absoluteIndex) }
                    ) {
                        SongRow(
                            song,
                            onClick = { PlayerController.playQueueIndex(absoluteIndex) }
                        ) {
                            IconButton(onClick = {
                                PlayerController.removeQueueItem(absoluteIndex)
                            }) {
                                Icon(
                                    Icons.Filled.Close,
                                    contentDescription = "Remove from queue",
                                    tint = NocturneColors.TextSecondary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }
            }
            // Already played (history within queue)
            val played = state.queue.take(state.currentIndex)
            if (played.isNotEmpty()) {
                item {
                    Spacer(Modifier.height(12.dp))
                    SectionHeader("Played earlier")
                }
                itemsIndexed(played, key = { i, s -> "played-${s.key}-$i" }) { i, song ->
                    Box(Modifier.background(Color.Transparent)) {
                        SongRow(song, onClick = { PlayerController.playQueueIndex(i) })
                    }
                }
            }
        }
    }
}
