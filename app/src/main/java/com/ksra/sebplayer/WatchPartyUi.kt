package com.ksra.sebplayer

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * WATCH PARTY sheet (prototype) — minimal UI inside the player's
 * existing PlayerSheet, existing tokens (Amber/TextMain/TextMuted/
 * Card). No new screens, no player-face chrome: entry is one
 * MenuRow in the More sheet (hidden for Vault, like Cast).
 * Reaction burst over the video is a separate tiny overlay the
 * patch plan adds next to overlayText; this sheet is control+chat.
 */
@Composable
fun WatchPartySheet(
    session: WatchPartySession,
    currentUri: String,
    currentTitle: String,
    onClose: () -> Unit
) {
    val ctx = LocalContext.current
    var name by remember { mutableStateOf("") }
    var joinCode by remember { mutableStateOf("") }
    var draft by remember { mutableStateOf("") }

    PlayerSheet("Watch Party", onClose = onClose, tall = true) {
        when (session.phase) {
            WpPhase.IDLE, WpPhase.FAILED -> {
                Text("Watch this file together. Everyone needs the " +
                    "same file on their device — only play/pause/" +
                    "seek and chat travel over the network.",
                    color = TextMuted, fontSize = 13.sp,
                    modifier = Modifier.padding(12.dp))
                session.errorText?.let {
                    Text(it, color = Amber, fontSize = 13.sp,
                        modifier = Modifier.padding(horizontal = 12.dp))
                }
                OutlinedTextField(
                    value = name, onValueChange = { name = it.take(40) },
                    label = { Text("Your name") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp))
                MenuRow(Icons.Outlined.Groups, "Create room (you host)") {
                    session.startHost(ctx, currentUri, currentTitle,
                        name.ifBlank { "Host" })
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = joinCode,
                    onValueChange = {
                        joinCode = it.uppercase().take(10) },
                    label = { Text("Room code") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp))
                val codeOk = WpRoomCode.normalize(joinCode) != null
                MenuRow(Icons.Outlined.Groups,
                    if (codeOk) "Join room" else "Join room (enter code)") {
                    if (codeOk) session.join(ctx, joinCode, currentUri,
                        currentTitle, name.ifBlank { "Guest" })
                }
            }
            WpPhase.HASHING -> {
                Text("Checking your file… " +
                    "${(session.hashProgress * 100).toInt()}%",
                    color = TextMain, fontSize = 15.sp,
                    modifier = Modifier.padding(12.dp))
                LinearProgressIndicator(
                    progress = { session.hashProgress },
                    color = Amber,
                    modifier = Modifier.fillMaxWidth()
                        .padding(horizontal = 12.dp))
                Text("First time only — the result is remembered " +
                    "for this file.", color = TextMuted,
                    fontSize = 13.sp, modifier = Modifier.padding(12.dp))
                MenuRow(Icons.Outlined.Lock, "Cancel") { session.leave() }
            }
            WpPhase.CONNECTING, WpPhase.RECONNECTING -> {
                Text("Connecting…", color = TextMain, fontSize = 15.sp,
                    modifier = Modifier.padding(12.dp))
                MenuRow(Icons.Outlined.Lock, "Cancel") { session.leave() }
            }
            WpPhase.IN_ROOM -> {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(if (session.isHost) "You are hosting"
                             else "In room",
                            color = TextMuted, fontSize = 12.sp)
                        Text(session.roomCode, color = TextMain,
                            fontSize = 26.sp, fontWeight = FontWeight.Bold)
                    }
                    IconButton(onClick = {
                        val cm = ctx.getSystemService(
                            Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText(
                            "Watch Party code", session.roomCode))
                    }) {
                        Icon(Icons.Outlined.ContentCopy, "Copy code",
                            tint = Amber)
                    }
                    IconButton(onClick = {
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT,
                                "Watch with me on SeB Player — " +
                                "room code ${session.roomCode} " +
                                "for \"$currentTitle\" (same file needed)")
                        }
                        ctx.startActivity(Intent.createChooser(
                            send, "Share room code"))
                    }) {
                        Icon(Icons.Outlined.Share, "Share code",
                            tint = Amber)
                    }
                }
                session.errorText?.let {
                    Text(it, color = Amber, fontSize = 13.sp,
                        modifier = Modifier.padding(horizontal = 12.dp))
                }
                if (session.outOfSync) {
                    MenuRow(Icons.Outlined.Groups,
                        "You paused/seeked — tap to resync") {
                        session.resync()
                    }
                }
                // Roster
                session.roster.forEach { m ->
                    Row(Modifier.fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(m.name + if (m.role == "host") " (host)" else "",
                            color = TextMain, fontSize = 14.sp,
                            modifier = Modifier.weight(1f))
                        Text(when (m.verdict) {
                                WpVerdict.EXACT -> "same file ✓"
                                WpVerdict.SAME_DURATION_DIFFERENT_FILE ->
                                    "different file"
                                WpVerdict.DIFFERENT -> "wrong file"
                                else -> "checking…"
                            }, color = TextMuted, fontSize = 12.sp)
                    }
                }
                if (session.isHost) {
                    MenuRow(Icons.Outlined.Lock,
                        if (session.locked) "Room locked — tap to unlock"
                        else "Lock room (no new joins)") {
                        session.setLocked(!session.locked)
                    }
                }
                // Reactions
                Row(Modifier.fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly) {
                    WpProtocol.REACTIONS.forEach { emoji ->
                        Box(Modifier.size(44.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Card.copy(alpha = 1f))
                            .clickable { session.sendReaction(emoji) },
                            contentAlignment = Alignment.Center) {
                            Text(emoji, fontSize = 20.sp)
                        }
                    }
                }
                // Chat
                val listState = rememberLazyListState()
                LaunchedEffect(session.chat.size) {
                    if (session.chat.isNotEmpty())
                        listState.animateScrollToItem(
                            session.chat.lastIndex)
                }
                LazyColumn(state = listState,
                    modifier = Modifier.fillMaxWidth()
                        .heightIn(min = 80.dp, max = 220.dp)
                        .padding(horizontal = 12.dp)) {
                    items(session.chat) { line ->
                        Text("${line.name}: ${line.text}",
                            color = if (line.mine) Amber else TextMain,
                            fontSize = 14.sp,
                            modifier = Modifier.padding(vertical = 2.dp))
                    }
                }
                Row(Modifier.fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = draft,
                        onValueChange = {
                            draft = it.take(WpProtocol.MAX_CHAT_CHARS) },
                        label = { Text("Message") }, singleLine = true,
                        modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    IconButton(onClick = {
                        session.sendChat(draft); draft = ""
                    }) {
                        Icon(Icons.AutoMirrored.Outlined.Send,
                            "Send", tint = Amber)
                    }
                }
                MenuRow(Icons.Outlined.Lock,
                    if (session.isHost) "End room for everyone"
                    else "Leave room") {
                    session.leave(); onClose()
                }
            }
        }
    }
}
