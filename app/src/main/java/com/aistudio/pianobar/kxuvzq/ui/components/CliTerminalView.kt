package com.aistudio.pianobar.kxuvzq.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ElevatedButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aistudio.pianobar.kxuvzq.R
import com.aistudio.pianobar.kxuvzq.model.LogType
import com.aistudio.pianobar.kxuvzq.model.PianobarLog
import com.aistudio.pianobar.kxuvzq.model.PlayerState
import com.aistudio.pianobar.kxuvzq.ui.tvFocusHighlight
import com.aistudio.pianobar.kxuvzq.ui.theme.AiSlopGradients
import com.aistudio.pianobar.kxuvzq.ui.theme.MonoFontFamily
import com.aistudio.pianobar.kxuvzq.ui.theme.TerminalBg
import com.aistudio.pianobar.kxuvzq.ui.theme.TerminalBorderColor
import com.aistudio.pianobar.kxuvzq.ui.theme.TerminalError
import com.aistudio.pianobar.kxuvzq.ui.theme.TerminalHeader
import com.aistudio.pianobar.kxuvzq.ui.theme.TerminalInfo
import com.aistudio.pianobar.kxuvzq.ui.theme.TerminalMuted
import com.aistudio.pianobar.kxuvzq.ui.theme.TerminalOnAccent
import com.aistudio.pianobar.kxuvzq.ui.theme.TerminalPrompt
import com.aistudio.pianobar.kxuvzq.ui.theme.TerminalSurface
import com.aistudio.pianobar.kxuvzq.ui.theme.TerminalText
import androidx.compose.ui.text.TextStyle
import com.aistudio.pianobar.kxuvzq.ui.theme.TerminalWarn
import com.aistudio.pianobar.kxuvzq.ui.theme.isAiSlopTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun CliTerminalView(
    state: PlayerState,
    logs: List<PianobarLog>,
    currentPositionMs: Long,
    onExecuteCommand: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var commandInput by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    // Auto-scroll on new logs
    LaunchedEffect(logs.size) {
        if (logs.isNotEmpty()) {
            listState.animateScrollToItem(logs.size - 1)
        }
    }

    val currentSeconds = currentPositionMs / 1000
    val totalSeconds = state.durationMs / 1000
    val timeFormatted = String.format(
        Locale.US,
        "-%02d:%02d/%02d:%02d",
        (totalSeconds - currentSeconds).coerceAtLeast(0) / 60,
        (totalSeconds - currentSeconds).coerceAtLeast(0) % 60,
        totalSeconds / 60,
        totalSeconds % 60
    )

    val isSlop = isAiSlopTheme

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(if (isSlop) TerminalBg.copy(alpha = 0.78f) else TerminalBg)
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        // Authentic ASCII Header
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .then(
                    if (isSlop) {
                        Modifier.border(1.dp, AiSlopGradients.borderBrush, RoundedCornerShape(8.dp))
                    } else {
                        Modifier.border(1.dp, TerminalPrompt.copy(alpha = 0.3f), RoundedCornerShape(8.dp))
                    }
                ),
            color = if (isSlop) TerminalHeader.copy(alpha = 0.85f) else TerminalHeader
        ) {
            Column(modifier = Modifier.padding(10.dp)) {
                Text(
                    text = stringResource(R.string.terminal_ascii_header),
                    style = if (isSlop) {
                        TextStyle(
                            brush = AiSlopGradients.textBrush,
                            fontFamily = MonoFontFamily,
                            fontSize = 10.sp,
                            lineHeight = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    } else {
                        TextStyle(
                            fontFamily = MonoFontFamily,
                            fontSize = 10.sp,
                            lineHeight = 12.sp,
                            color = TerminalPrompt,
                            fontWeight = FontWeight.Bold
                        )
                    }
                )

                Spacer(modifier = Modifier.height(6.dp))

                val station = state.currentStation
                val stationLine = if (station != null) {
                    stringResource(R.string.terminal_station_line, station.name, station.id)
                } else {
                    stringResource(R.string.terminal_station_none)
                }
                val track = state.currentTrack
                val trackTitle = track?.title ?: stringResource(R.string.terminal_ready)
                val trackArtist = track?.artist ?: stringResource(R.string.terminal_default_artist)
                val trackAlbum = track?.album ?: stringResource(R.string.terminal_default_album)
                val ratingSuffix = when {
                    track == null -> ""
                    state.lovedTrackIds.contains(track.id) -> stringResource(R.string.terminal_love_icon)
                    state.bannedTrackIds.contains(track.id) -> stringResource(R.string.terminal_ban_icon)
                    else -> ""
                }
                val songLine = stringResource(
                    R.string.terminal_song_line,
                    trackTitle,
                    trackArtist,
                    trackAlbum,
                    ratingSuffix
                )
                val status = stringResource(
                    when {
                        state.isPlaying -> R.string.terminal_status_playing
                        state.isBuffering -> R.string.terminal_status_buffering
                        else -> R.string.terminal_status_paused
                    }
                )

                Text(
                    text = stationLine,
                    fontFamily = MonoFontFamily,
                    fontSize = 12.sp,
                    color = TerminalText,
                    fontWeight = FontWeight.SemiBold
                )

                Text(
                    text = songLine,
                    fontFamily = MonoFontFamily,
                    fontSize = 12.sp,
                    color = TerminalText
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = stringResource(R.string.terminal_time_line, timeFormatted, status),
                        fontFamily = MonoFontFamily,
                        fontSize = 11.sp,
                        color = TerminalInfo
                    )
                    Text(
                        text = track?.audioBitrate ?: stringResource(R.string.terminal_default_bitrate),
                        fontFamily = MonoFontFamily,
                        fontSize = 11.sp,
                        color = TerminalPrompt
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        // CLI Quick Action Shortcut Bar
        val shortcuts = listOf(
            "p" to stringResource(R.string.terminal_shortcut_play_pause),
            "n" to stringResource(R.string.terminal_shortcut_next),
            "+" to stringResource(R.string.terminal_shortcut_love),
            "-" to stringResource(R.string.terminal_shortcut_ban),
            "t" to stringResource(R.string.terminal_shortcut_tired),
            "b" to stringResource(R.string.terminal_shortcut_bookmark),
            "e" to stringResource(R.string.terminal_shortcut_explain),
            "s" to stringResource(R.string.terminal_shortcut_stations),
            "h" to stringResource(R.string.terminal_shortcut_history),
            "help" to stringResource(R.string.terminal_shortcut_help)
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            shortcuts.forEach { (key, label) ->
                ElevatedButton(
                    onClick = { onExecuteCommand(key) },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    colors = ButtonDefaults.elevatedButtonColors(
                        containerColor = TerminalSurface,
                        contentColor = TerminalPrompt
                    ),
                    shape = RoundedCornerShape(4.dp),
                    modifier = Modifier
                        .tvFocusHighlight(shape = RoundedCornerShape(4.dp), scaleOnFocus = 1.06f)
                        .testTag("cli_btn_$key")
                ) {
                    Text(
                        text = stringResource(R.string.terminal_shortcut_button, key, label),
                        fontFamily = MonoFontFamily,
                        fontSize = 11.sp
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        // Live Log Terminal Window
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(6.dp))
                .background(if (isSlop) TerminalHeader.copy(alpha = 0.82f) else TerminalHeader)
                .then(
                    if (isSlop) {
                        Modifier.border(1.dp, AiSlopGradients.borderBrush, RoundedCornerShape(6.dp))
                    } else {
                        Modifier.border(1.dp, TerminalBorderColor, RoundedCornerShape(6.dp))
                    }
                )
                .padding(8.dp)
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize()
            ) {
                items(
                    count = logs.size,
                    key = { index -> "${logs[index].id}_$index" }
                ) { index ->
                    val log = logs[index]
                    LogLineItem(log = log)
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        // Interactive Command Prompt Input
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = commandInput,
                onValueChange = { commandInput = it },
                modifier = Modifier
                    .weight(1f)
                    .testTag("cli_command_input"),
                placeholder = {
                    Text(
                        text = stringResource(R.string.terminal_command_hint),
                        fontFamily = MonoFontFamily,
                        fontSize = 12.sp,
                        color = TerminalMuted
                    )
                },
                leadingIcon = {
                    Text(
                        text = stringResource(R.string.terminal_prompt_icon),
                        fontFamily = MonoFontFamily,
                        color = TerminalPrompt,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp
                    )
                },
                singleLine = true,
                textStyle = TextStyle(
                    fontFamily = MonoFontFamily,
                    fontSize = 13.sp,
                    color = TerminalText
                ),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = TerminalPrompt,
                    unfocusedBorderColor = TerminalBorderColor,
                    focusedContainerColor = TerminalSurface,
                    unfocusedContainerColor = TerminalSurface
                ),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(
                    onSend = {
                        if (commandInput.isNotBlank()) {
                            onExecuteCommand(commandInput)
                            commandInput = ""
                        }
                    }
                )
            )

            Spacer(modifier = Modifier.width(8.dp))

            IconButton(
                onClick = {
                    if (commandInput.isNotBlank()) {
                        onExecuteCommand(commandInput)
                        commandInput = ""
                    }
                },
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .then(
                        if (isSlop) {
                            Modifier.background(AiSlopGradients.vibrantBrush)
                        } else {
                            Modifier.background(TerminalPrompt)
                        }
                    )
                    .tvFocusHighlight(shape = RoundedCornerShape(8.dp), scaleOnFocus = 1.08f)
                    .testTag("cli_submit_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.Send,
                    contentDescription = stringResource(R.string.terminal_send_command_cd),
                    tint = TerminalOnAccent
                )
            }
        }
    }
}

@Composable
private fun LogLineItem(log: PianobarLog) {
    val color = when (log.type) {
        LogType.INFO -> TerminalInfo
        LogType.PLAYING -> TerminalText
        LogType.LOVE -> TerminalPrompt
        LogType.BAN -> TerminalError
        LogType.WARNING -> TerminalWarn
        LogType.PROMPT -> TerminalPrompt
        LogType.COMMAND -> TerminalInfo
    }

    val time = remember(log.timestampMs) {
        SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(log.timestampMs))
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 1.5.dp)
    ) {
        Text(
            text = "$time ",
            fontFamily = MonoFontFamily,
            fontSize = 11.sp,
            color = TerminalMuted
        )
        Text(
            text = "${log.prefix} ",
            fontFamily = MonoFontFamily,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = color
        )
        Text(
            text = log.message,
            fontFamily = MonoFontFamily,
            fontSize = 11.sp,
            color = if (log.type == LogType.PLAYING) TerminalText else color.copy(alpha = 0.9f)
        )
    }
}
