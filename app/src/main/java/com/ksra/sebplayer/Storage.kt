package com.ksra.sebplayer

import android.app.Activity
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Storage manager: largest files + likely duplicates, with delete.
 * Calm single list, details behind expandable rows — no clutter.
 * Deleting uses the system MediaStore delete request (Android 11+)
 * so the user confirms in the system dialog; older Android deletes
 * directly via ContentResolver.
 */
@Composable
fun StorageScreen(videos: List<VideoItem>, documents: List<DocItem>,
                  onBack: () -> Unit, onChanged: () -> Unit) {
    val ctx = LocalContext.current
    var tab by remember { mutableStateOf("Largest") }
    var confirm by remember { mutableStateOf<VideoItem?>(null) }
    var message by remember { mutableStateOf<String?>(null) }

    val deleteLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            message = "Deleted. Space freed."
            onChanged()
        } else {
            message = "Delete cancelled."
        }
    }

    fun deleteVideo(v: VideoItem) {
        if (Build.VERSION.SDK_INT >= 30) {
            val pending = MediaStore.createDeleteRequest(ctx.contentResolver, listOf(v.uri))
            deleteLauncher.launch(IntentSenderRequest.Builder(pending.intentSender).build())
        } else {
            val n = runCatching { ctx.contentResolver.delete(v.uri, null, null) }.getOrDefault(0)
            message = if (n > 0) "Deleted. Space freed." else "Could not delete this file."
            if (n > 0) onChanged()
        }
    }

    val totalVideoBytes = videos.sumOf { it.sizeBytes }
    val totalDocBytes = documents.sumOf { it.sizeBytes }
    val largest = remember(videos) { videos.sortedByDescending { it.sizeBytes }.take(30) }
    // Likely duplicates: same clean title + same duration (±2s) or same size.
    val dupGroups = remember(videos) {
        videos.groupBy { it.title.lowercase() }
            .values.filter { it.size > 1 }
            .map { group ->
                group.filter { v ->
                    group.any { o -> o.id != v.id &&
                        (kotlin.math.abs(o.durationMs - v.durationMs) < 2000 ||
                         o.sizeBytes == v.sizeBytes) }
                }
            }
            .filter { it.size > 1 }
            .sortedByDescending { g -> g.sumOf { it.sizeBytes } }
    }
    val dupWaste = dupGroups.sumOf { g ->
        g.sortedByDescending { it.sizeBytes }.drop(1).sumOf { it.sizeBytes }
    }

    Column(Modifier.fillMaxSize()) {
        SebScreenHeader(title = "Storage", onBack = onBack,
            subtitle = "Videos ${fmtSize(totalVideoBytes)} • " +
                "Documents ${fmtSize(totalDocBytes)}")
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Largest", "Duplicates").forEach { t ->
                FilterChip(modifier = Modifier.heightIn(min = 48.dp), selected = tab == t, onClick = { tab = t },
                    label = { Text(if (t == "Duplicates" && dupGroups.isNotEmpty())
                        "Duplicates (${dupGroups.size})" else t) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = Amber, selectedLabelColor = Color.Black,
                        labelColor = TextMuted, containerColor = Card))
            }
        }
        message?.let {
            Text(it, color = Amber, fontSize = 13.sp,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        }
        Spacer(Modifier.height(8.dp))

        @Composable
        fun FileRow(v: VideoItem, sub: String) {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Card).border(1.dp, GoldBorder, RoundedCornerShape(14.dp))
                .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Movie, null, tint = Amber, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(v.title, color = TextMain, fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold, maxLines = 1,
                        overflow = TextOverflow.Ellipsis)
                    Text(sub, color = TextMuted, fontSize = 13.sp, maxLines = 1,
                        overflow = TextOverflow.Ellipsis)
                }
                Text(fmtSize(v.sizeBytes), color = Amber, fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold)
                IconButton(onClick = { confirm = v }) {
                    Icon(Icons.Outlined.Delete, "Delete ${v.title}", tint = TextMuted,
                        modifier = Modifier.size(20.dp))
                }
            }
        }

        AnimatedVisibility(visible = true,
            enter = fadeIn(tween(Motion.ms(220)))) {
            if (tab == "Largest") {
                LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        Text("Your biggest videos. Delete what you no longer need — " +
                            "Android will ask you to confirm.",
                            color = TextMuted, fontSize = 13.sp,
                            modifier = Modifier.padding(bottom = 4.dp))
                    }
                    items(largest, key = { it.id }) { v ->
                        FileRow(v, listOfNotNull(v.year?.toString(), fmtDuration(v.durationMs),
                            cleanFolderName(v.folder)).joinToString(" • "))
                    }
                    item { Spacer(Modifier.height(24.dp)) }
                }
            } else {
                LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        Text(if (dupGroups.isEmpty())
                            "No likely duplicates found. Nice and tidy."
                            else "Same title and length — probably copies. " +
                                "Keeping one of each could free about ${fmtSize(dupWaste)}.",
                            color = TextMuted, fontSize = 13.sp,
                            modifier = Modifier.padding(bottom = 4.dp))
                    }
                    dupGroups.forEach { group ->
                        item {
                            Text(group.first().title, color = TextMain, fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(top = 10.dp, bottom = 2.dp))
                        }
                        items(group.sortedByDescending { it.sizeBytes }, key = { it.id }) { v ->
                            FileRow(v, "${fmtDuration(v.durationMs)} • ${cleanFolderName(v.folder)}")
                        }
                    }
                    item { Spacer(Modifier.height(24.dp)) }
                }
            }
        }
    }

    confirm?.let { v ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            containerColor = Card,
            title = { Text("Delete this file?", color = TextMain) },
            text = { Text("\"${v.title}\" (${fmtSize(v.sizeBytes)}) will be deleted from your phone.",
                color = TextMuted) },
            confirmButton = {
                Button(modifier = Modifier.heightIn(min = 48.dp), onClick = { confirm = null; deleteVideo(v) },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Amber, contentColor = Color.Black)) {
                    Text("Delete", fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = { confirm = null }) { Text("Cancel", color = TextMuted) }
            }
        )
    }
}
