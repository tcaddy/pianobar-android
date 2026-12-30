package com.aistudio.pianobar.kxuvzq.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.draw.scale
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.aistudio.pianobar.kxuvzq.R
import com.aistudio.pianobar.kxuvzq.model.DEFAULT_AUDIO_BITRATE
import com.aistudio.pianobar.kxuvzq.model.PlayerState
import com.aistudio.pianobar.kxuvzq.ui.handleSliderDpadKeyEvent
import com.aistudio.pianobar.kxuvzq.ui.theme.AiSlopGradients
import com.aistudio.pianobar.kxuvzq.ui.theme.BodyFontFamily
import com.aistudio.pianobar.kxuvzq.ui.theme.DisplayFontFamily
import com.aistudio.pianobar.kxuvzq.ui.theme.MonoFontFamily
import com.aistudio.pianobar.kxuvzq.ui.theme.PianoAmber
import com.aistudio.pianobar.kxuvzq.ui.theme.PianoCyan
import com.aistudio.pianobar.kxuvzq.ui.theme.PianoDarkBg
import com.aistudio.pianobar.kxuvzq.ui.theme.PianoOnAccent
import com.aistudio.pianobar.kxuvzq.ui.theme.PianoPurple
import com.aistudio.pianobar.kxuvzq.ui.theme.PianoRed
import com.aistudio.pianobar.kxuvzq.ui.theme.PianoSurfaceBorder
import com.aistudio.pianobar.kxuvzq.ui.theme.PianoSurfaceElevated
import com.aistudio.pianobar.kxuvzq.ui.theme.TextPrimary
import com.aistudio.pianobar.kxuvzq.ui.theme.TextSecondary
import com.aistudio.pianobar.kxuvzq.ui.tvFocusHighlight
import java.util.Locale

@Composable
internal fun NowPlayingStationChip(
    state: PlayerState,
    isSlop: Boolean,
    onOpenStationSelect: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onOpenStationSelect,
        shape = CircleShape,
        modifier = modifier
            .tvFocusHighlight(shape = CircleShape)
            .clip(CircleShape)
            .testTag("station_selector_chip"),
        color = if (isSlop) PianoSurfaceElevated.copy(alpha = 0.85f) else PianoSurfaceElevated,
        border = if (isSlop) {
            BorderStroke(1.dp, AiSlopGradients.borderBrush)
        } else {
            BorderStroke(1.dp, PianoCyan.copy(alpha = 0.3f))
        }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = ImageVector.vectorResource(R.drawable.ic_icon_radio),
                contentDescription = stringResource(R.string.cd_station),
                tint = PianoCyan,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = state.currentStation?.name ?: stringResource(R.string.now_playing_select_station),
                color = TextPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = if (isSlop) {
                    stringResource(
                        R.string.now_playing_genre_slop_format,
                        state.currentStation?.genre ?: stringResource(R.string.now_playing_genre_slop_default)
                    )
                } else {
                    stringResource(
                        R.string.now_playing_genre_format,
                        state.currentStation?.genre ?: stringResource(R.string.now_playing_genre_default)
                    )
                },
                color = TextSecondary,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
internal fun NowPlayingArtwork(
    state: PlayerState,
    isSlop: Boolean,
    modifier: Modifier = Modifier
) {
    val track = state.currentTrack
    val glowColorPrimary = PianoCyan
    val glowColorSecondary = PianoPurple
    val artworkScale by animateFloatAsState(
        targetValue = if (state.isPlaying) 1.0f else 0.94f,
        animationSpec = tween(durationMillis = 400),
        label = "artwork_scale"
    )

    Box(
        modifier = modifier
            .aspectRatio(1f)
            .scale(artworkScale)
            .then(
                if (isSlop) {
                    Modifier.drawBehind {
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    glowColorPrimary.copy(alpha = if (state.isPlaying) 0.34f else 0.18f),
                                    glowColorSecondary.copy(alpha = if (state.isPlaying) 0.22f else 0.10f),
                                    Color.Transparent
                                )
                            ),
                            radius = size.maxDimension * 0.64f
                        )
                    }
                } else {
                    Modifier
                }
            )
            .clip(RoundedCornerShape(12.dp))
            .then(
                if (isSlop) {
                    Modifier.border(1.5.dp, AiSlopGradients.borderBrush, RoundedCornerShape(12.dp))
                } else {
                    Modifier.border(1.dp, PianoSurfaceBorder, RoundedCornerShape(12.dp))
                }
            )
            .background(PianoSurfaceElevated),
        contentAlignment = Alignment.Center
    ) {
        val artworkUrl = track?.artworkUrl
        if (!artworkUrl.isNullOrBlank()) {
            AsyncImage(
                model = ImageRequest.Builder(LocalContext.current)
                    .data(artworkUrl)
                    .crossfade(true)
                    .build(),
                contentDescription = stringResource(R.string.cd_album_artwork),
                modifier = Modifier
                    .matchParentSize()
                    .testTag("album_artwork_image"),
                contentScale = ContentScale.Crop
            )
        } else {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(PianoSurfaceElevated),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = ImageVector.vectorResource(R.drawable.ic_notif_music),
                    contentDescription = stringResource(R.string.cd_generic_music_note),
                    tint = TextSecondary,
                    modifier = Modifier.size(64.dp)
                )
            }
        }

        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(10.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(PianoDarkBg.copy(alpha = 0.9f))
                .then(
                    if (isSlop) {
                        Modifier.border(1.dp, AiSlopGradients.borderBrush, RoundedCornerShape(6.dp))
                    } else {
                        Modifier.border(1.dp, PianoSurfaceBorder, RoundedCornerShape(6.dp))
                    }
                )
                .padding(horizontal = 8.dp, vertical = 4.dp)
        ) {
            Text(
                text = if (isSlop) {
                    stringResource(R.string.now_playing_bitrate_slop, track?.audioBitrate ?: DEFAULT_AUDIO_BITRATE)
                } else {
                    track?.audioBitrate ?: DEFAULT_AUDIO_BITRATE
                },
                color = if (isSlop) PianoPurple else TextSecondary,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                fontFamily = MonoFontFamily
            )
        }

        if (state.isPlaying) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(PianoDarkBg.copy(alpha = 0.85f))
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                VisualizerBars(
                    isPlaying = state.isPlaying,
                    barCount = 16,
                    maxHeight = 20.dp
                )
            }
        }
    }
}

@Composable
internal fun NowPlayingMetadata(
    state: PlayerState,
    isSlop: Boolean,
    alignment: Alignment.Horizontal = Alignment.CenterHorizontally
) {
    val track = state.currentTrack
    Column(horizontalAlignment = alignment) {
        Text(
            text = track?.title ?: if (state.isBuffering) {
                stringResource(R.string.now_playing_loading_title)
            } else {
                state.currentStation?.name ?: stringResource(R.string.now_playing_select_station_play)
            },
            style = if (isSlop) {
                TextStyle(
                    brush = AiSlopGradients.textBrush,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.ExtraBold
                )
            } else {
                TextStyle(
                    fontFamily = DisplayFontFamily,
                    color = TextPrimary,
                    fontSize = 21.sp,
                    lineHeight = 27.sp,
                    letterSpacing = (-0.3).sp,
                    fontWeight = FontWeight.Bold
                )
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )

        Spacer(modifier = Modifier.height(4.dp))

        Text(
            text = track?.artist ?: if (state.isBuffering) {
                stringResource(R.string.now_playing_loading_artist)
            } else {
                stringResource(R.string.app_name)
            },
            fontFamily = BodyFontFamily,
            color = PianoCyan,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )

        Text(
            text = when {
                track != null -> {
                    val album = track.album.trim()
                    val year = track.year.trim()
                    when {
                        album.isNotBlank() && year.isNotBlank() -> stringResource(R.string.now_playing_album_year, album, year)
                        album.isNotBlank() -> album
                        year.isNotBlank() -> year
                        else -> state.currentStation?.genre ?: stringResource(R.string.now_playing_default_album)
                    }
                }
                else -> state.currentStation?.genre ?: stringResource(R.string.now_playing_default_album)
            },
            color = TextSecondary,
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
internal fun NowPlayingProgressSection(
    state: PlayerState,
    currentPositionMs: Long,
    onSeek: (Long) -> Unit
) {
    var isDraggingSlider by remember { mutableStateOf(false) }
    var dragSliderPosition by remember { mutableFloatStateOf(0f) }

    val sliderProgress = if (isDraggingSlider) {
        dragSliderPosition
    } else {
        (currentPositionMs.toFloat() / state.durationMs.toFloat()).coerceIn(0f, 1f)
    }

    val currentSeconds = currentPositionMs / 1000
    val totalSeconds = (state.durationMs / 1000).coerceAtLeast(1)
    val currentFormatted = String.format(Locale.US, "%02d:%02d", currentSeconds / 60, currentSeconds % 60)
    val totalFormatted = String.format(Locale.US, "%02d:%02d", totalSeconds / 60, totalSeconds % 60)

    Slider(
        value = sliderProgress,
        onValueChange = {
            isDraggingSlider = true
            dragSliderPosition = it
        },
        onValueChangeFinished = {
            isDraggingSlider = false
            val targetMs = (dragSliderPosition * state.durationMs).toLong()
            onSeek(targetMs)
        },
        colors = SliderDefaults.colors(
            thumbColor = PianoCyan,
            activeTrackColor = PianoCyan,
            inactiveTrackColor = PianoSurfaceBorder
        ),
        modifier = Modifier
            .fillMaxWidth()
            .tvFocusHighlight(shape = RoundedCornerShape(10.dp), borderWidth = 2.dp, scaleOnFocus = 1.01f)
            .onPreviewKeyEvent { keyEvent ->
                handleSliderDpadKeyEvent(
                    keyEvent = keyEvent,
                    currentPositionMs = currentPositionMs,
                    durationMs = state.durationMs,
                    onSeek = onSeek
                )
            }
            .testTag("playback_progress_slider")
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = currentFormatted,
            style = TextStyle(
                fontFamily = MonoFontFamily,
                fontFeatureSettings = "tnum",
                color = TextSecondary,
                fontSize = 11.5.sp
            )
        )
        Text(
            text = totalFormatted,
            style = TextStyle(
                fontFamily = MonoFontFamily,
                fontFeatureSettings = "tnum",
                color = TextSecondary,
                fontSize = 11.5.sp
            )
        )
    }
}

@Composable
internal fun NowPlayingTransportRow(
    state: PlayerState,
    isSlop: Boolean,
    isLoved: Boolean,
    isBanned: Boolean,
    onTogglePlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    onLoveTrack: () -> Unit,
    onBanTrack: () -> Unit,
    onTiredTrack: () -> Unit,
    playPauseFocusRequester: FocusRequester? = null,
    onRemoteKeyEvent: ((androidx.compose.ui.input.key.KeyEvent) -> Boolean)? = null,
) {
    val track = state.currentTrack
    val glowColorPrimary = PianoCyan
    val glowColorSecondary = PianoPurple

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(
            onClick = onLoveTrack,
            modifier = Modifier
                .size(48.dp)
                .tvFocusHighlight(shape = CircleShape, scaleOnFocus = 1.12f)
                .testTag("love_button")
        ) {
            Icon(
                imageVector = if (isLoved) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                contentDescription = stringResource(R.string.cd_love_song),
                tint = if (isLoved) PianoRed else TextSecondary,
                modifier = Modifier.size(26.dp)
            )
        }

        IconButton(
            onClick = onBanTrack,
            modifier = Modifier
                .size(48.dp)
                .tvFocusHighlight(shape = CircleShape, scaleOnFocus = 1.12f)
                .testTag("ban_button")
        ) {
            Icon(
                imageVector = ImageVector.vectorResource(
                    if (isBanned) R.drawable.ic_icon_thumb_down else R.drawable.ic_icon_thumb_down_outlined
                ),
                contentDescription = stringResource(R.string.cd_ban_song),
                tint = if (isBanned) PianoRed else TextSecondary,
                modifier = Modifier.size(24.dp)
            )
        }

        // TODO: Fix focus requester for compose 2026.12.00 - Modifier.focusRequester() semantics changed
        FilledIconButton(
            onClick = onTogglePlayPause,
            modifier = Modifier
                .size(68.dp)
                .then(
                    if (playPauseFocusRequester != null) {
                        Modifier.focusRequester(playPauseFocusRequester)
                    } else {
                        Modifier
                    }
                )
                .onGloballyPositioned { coordinates ->
                    if (playPauseFocusRequester != null) {
                        try {
                            playPauseFocusRequester.requestFocus()
                        } catch (_: Exception) {
                        }
                    }
                }
                .focusable()
                .focusTarget()
                .onPreviewKeyEvent { keyEvent ->
                    onRemoteKeyEvent?.invoke(keyEvent) ?: false
                }
                .tvFocusHighlight(shape = CircleShape, borderWidth = 3.dp, scaleOnFocus = 1.08f)
                .then(
                    if (isSlop) {
                        Modifier
                            .drawBehind {
                                drawCircle(
                                    brush = Brush.radialGradient(
                                        colors = listOf(
                                            glowColorPrimary.copy(alpha = 0.45f),
                                            glowColorSecondary.copy(alpha = 0.25f),
                                            Color.Transparent
                                        )
                                    ),
                                    radius = size.maxDimension * 0.72f
                                )
                            }
                            .clip(CircleShape)
                            .background(AiSlopGradients.vibrantBrush)
                    } else {
                        Modifier
                    }
                )
                .testTag("play_pause_button"),
            colors = IconButtonDefaults.filledIconButtonColors(
                containerColor = if (isSlop) Color.Transparent else PianoCyan,
                contentColor = PianoOnAccent
            ),
            shape = CircleShape
        ) {
            if (state.isBuffering) {
                CircularProgressIndicator(
                    modifier = Modifier.size(30.dp),
                    color = PianoOnAccent,
                    strokeWidth = 3.dp
                )
            } else {
                Icon(
                    imageVector = if (state.isPlaying) {
                        ImageVector.vectorResource(R.drawable.ic_notif_pause)
                    } else {
                        Icons.Default.PlayArrow
                    },
                    contentDescription = stringResource(if (state.isPlaying) R.string.action_pause else R.string.action_play),
                    modifier = Modifier.size(36.dp)
                )
            }
        }

        IconButton(
            onClick = onSkipNext,
            modifier = Modifier
                .size(48.dp)
                .tvFocusHighlight(shape = CircleShape, scaleOnFocus = 1.12f)
                .testTag("skip_next_button")
        ) {
            Icon(
                imageVector = ImageVector.vectorResource(R.drawable.ic_notif_skip),
                contentDescription = stringResource(R.string.cd_skip_song),
                tint = TextPrimary,
                modifier = Modifier.size(30.dp)
            )
        }

        IconButton(
            onClick = onTiredTrack,
            enabled = track != null,
            modifier = Modifier
                .size(48.dp)
                .tvFocusHighlight(shape = CircleShape, scaleOnFocus = 1.12f)
                .testTag("tired_button")
        ) {
            Icon(
                imageVector = ImageVector.vectorResource(R.drawable.ic_icon_snooze),
                contentDescription = stringResource(R.string.cd_tired_song),
                tint = if (track != null) TextSecondary else TextSecondary.copy(alpha = 0.4f),
                modifier = Modifier.size(24.dp)
            )
        }
    }
}

@Composable
internal fun NowPlayingExplainButton(
    enabled: Boolean,
    isSlop: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .heightIn(min = 48.dp)
            .tvFocusHighlight(shape = RoundedCornerShape(12.dp), scaleOnFocus = 1.02f)
            .testTag("explain_song_button"),
        shape = RoundedCornerShape(12.dp),
        color = PianoSurfaceElevated.copy(alpha = if (isSlop) 0.72f else 0.65f),
        border = if (isSlop && enabled) {
            BorderStroke(1.dp, AiSlopGradients.borderBrush)
        } else {
            BorderStroke(1.dp, PianoSurfaceBorder.copy(alpha = 0.75f))
        }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.Info,
                contentDescription = stringResource(R.string.cd_explain_song),
                tint = if (enabled) PianoCyan else TextSecondary.copy(alpha = 0.5f),
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = stringResource(R.string.now_playing_explain_button),
                fontFamily = BodyFontFamily,
                color = if (enabled) TextPrimary else TextSecondary.copy(alpha = 0.5f),
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = stringResource(R.string.now_playing_key_e),
                color = if (enabled) TextSecondary else TextSecondary.copy(alpha = 0.4f),
                fontSize = 11.sp,
                fontFamily = MonoFontFamily
            )
        }
    }
}

@Composable
internal fun NowPlayingBookmarkButton(
    enabled: Boolean,
    isBookmarked: Boolean,
    isSlop: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .heightIn(min = 48.dp)
            .tvFocusHighlight(shape = RoundedCornerShape(12.dp), scaleOnFocus = 1.02f)
            .testTag("bookmark_button"),
        shape = RoundedCornerShape(12.dp),
        color = PianoSurfaceElevated.copy(alpha = if (isSlop) 0.72f else 0.65f),
        border = when {
            isSlop && enabled -> BorderStroke(1.dp, AiSlopGradients.borderBrush)
            isBookmarked -> BorderStroke(1.dp, PianoAmber.copy(alpha = 0.6f))
            else -> BorderStroke(1.dp, PianoSurfaceBorder.copy(alpha = 0.75f))
        }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = ImageVector.vectorResource(
                    if (isBookmarked) R.drawable.ic_icon_bookmark else R.drawable.ic_icon_bookmark_border
                ),
                contentDescription = null,
                tint = if (enabled) PianoAmber else TextSecondary.copy(alpha = 0.5f),
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = stringResource(if (isBookmarked) R.string.now_playing_bookmarked else R.string.now_playing_bookmark_button),
                fontFamily = BodyFontFamily,
                color = if (enabled) TextPrimary else TextSecondary.copy(alpha = 0.5f),
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = stringResource(R.string.now_playing_key_b),
                color = if (enabled) TextSecondary else TextSecondary.copy(alpha = 0.4f),
                fontSize = 11.sp,
                fontFamily = MonoFontFamily
            )
        }
    }
}
