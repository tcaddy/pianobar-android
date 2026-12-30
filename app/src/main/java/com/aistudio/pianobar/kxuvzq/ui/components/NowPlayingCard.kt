package com.aistudio.pianobar.kxuvzq.ui.components

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.unit.dp
import com.aistudio.pianobar.kxuvzq.model.PlayerState
import com.aistudio.pianobar.kxuvzq.ui.LocalIsTv
import com.aistudio.pianobar.kxuvzq.ui.theme.AiSlopBentoStrip
import com.aistudio.pianobar.kxuvzq.ui.theme.AiSlopGradients
import com.aistudio.pianobar.kxuvzq.ui.theme.PianoSurface
import com.aistudio.pianobar.kxuvzq.ui.theme.PianoSurfaceBorder
import com.aistudio.pianobar.kxuvzq.ui.theme.isAiSlopTheme

@Composable
fun NowPlayingCard(
    state: PlayerState,
    currentPositionMs: Long = 0L,
    onTogglePlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    onLoveTrack: () -> Unit,
    onBanTrack: () -> Unit,
    onBookmarkTrack: () -> Unit,
    onExplainTrack: () -> Unit,
    onSeek: (Long) -> Unit,
    onOpenStationSelect: () -> Unit,
    modifier: Modifier = Modifier,
    onTiredTrack: () -> Unit = {},
    playPauseFocusRequester: FocusRequester? = null,
    onRemoteKeyEvent: ((androidx.compose.ui.input.key.KeyEvent) -> Boolean)? = null,
) {
    val track = state.currentTrack
    val isLoved = track != null && state.lovedTrackIds.contains(track.id)
    val isBanned = track != null && state.bannedTrackIds.contains(track.id)
    val isBookmarked = track != null && state.bookmarkedTrackIds.contains(track.id)
    val isSlop = isAiSlopTheme
    val isTv = LocalIsTv.current

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .then(
                if (isSlop) {
                    Modifier.border(1.5.dp, AiSlopGradients.borderBrush, RoundedCornerShape(24.dp))
                } else {
                    Modifier.border(1.dp, PianoSurfaceBorder, RoundedCornerShape(24.dp))
                }
            ),
        color = if (isSlop) PianoSurface.copy(alpha = 0.76f) else PianoSurface,
        tonalElevation = 4.dp
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val useLandscapeLayout = isTv || maxWidth >= 600.dp

            if (useLandscapeLayout) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 18.dp),
                    horizontalArrangement = Arrangement.spacedBy(28.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    NowPlayingArtwork(
                        state = state,
                        isSlop = isSlop,
                        modifier = Modifier
                            .weight(0.38f)
                            .widthIn(max = 268.dp)
                    )

                    Column(
                        modifier = Modifier.weight(0.62f),
                        horizontalAlignment = Alignment.Start
                    ) {
                        NowPlayingStationChip(
                            state = state,
                            isSlop = isSlop,
                            onOpenStationSelect = onOpenStationSelect
                        )

                        Spacer(modifier = Modifier.height(10.dp))

                        NowPlayingMetadata(
                            state = state,
                            isSlop = isSlop,
                            alignment = Alignment.Start
                        )

                        Spacer(modifier = Modifier.height(10.dp))

                        NowPlayingProgressSection(
                            state = state,
                            currentPositionMs = currentPositionMs,
                            onSeek = onSeek
                        )

                        Spacer(modifier = Modifier.height(10.dp))

                        NowPlayingTransportRow(
                            state = state,
                            isSlop = isSlop,
                            isLoved = isLoved,
                            isBanned = isBanned,
                            onTogglePlayPause = onTogglePlayPause,
                            onSkipNext = onSkipNext,
                            onLoveTrack = onLoveTrack,
                            onBanTrack = onBanTrack,
                            onTiredTrack = onTiredTrack,
                            playPauseFocusRequester = playPauseFocusRequester,
                            onRemoteKeyEvent = onRemoteKeyEvent
                        )

                        Spacer(modifier = Modifier.height(10.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            NowPlayingExplainButton(
                                enabled = track != null,
                                isSlop = isSlop,
                                onClick = onExplainTrack,
                                modifier = Modifier.weight(1f)
                            )
                            NowPlayingBookmarkButton(
                                enabled = track != null,
                                isBookmarked = isBookmarked,
                                isSlop = isSlop,
                                onClick = onBookmarkTrack,
                                modifier = Modifier.weight(1f)
                            )
                        }

                        if (isSlop) {
                            AiSlopBentoStrip()
                        }
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    NowPlayingStationChip(
                        state = state,
                        isSlop = isSlop,
                        onOpenStationSelect = onOpenStationSelect
                    )

                    Spacer(modifier = Modifier.height(18.dp))

                    NowPlayingArtwork(
                        state = state,
                        isSlop = isSlop,
                        modifier = Modifier.fillMaxWidth(0.82f)
                    )

                    Spacer(modifier = Modifier.height(20.dp))

                    NowPlayingMetadata(
                        state = state,
                        isSlop = isSlop,
                        alignment = Alignment.CenterHorizontally
                    )

                    Spacer(modifier = Modifier.height(14.dp))

                    NowPlayingProgressSection(
                        state = state,
                        currentPositionMs = currentPositionMs,
                        onSeek = onSeek
                    )

                    Spacer(modifier = Modifier.height(16.dp))

                    NowPlayingTransportRow(
                        state = state,
                        isSlop = isSlop,
                        isLoved = isLoved,
                        isBanned = isBanned,
                        onTogglePlayPause = onTogglePlayPause,
                        onSkipNext = onSkipNext,
                        onLoveTrack = onLoveTrack,
                        onBanTrack = onBanTrack,
                        onTiredTrack = onTiredTrack,
                        playPauseFocusRequester = playPauseFocusRequester,
                        onRemoteKeyEvent = onRemoteKeyEvent
                    )

                    Spacer(modifier = Modifier.height(14.dp))

                    NowPlayingExplainButton(
                        enabled = track != null,
                        isSlop = isSlop,
                        onClick = onExplainTrack,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    NowPlayingBookmarkButton(
                        enabled = track != null,
                        isBookmarked = isBookmarked,
                        isSlop = isSlop,
                        onClick = onBookmarkTrack,
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (isSlop) {
                        AiSlopBentoStrip()
                    }
                }
            }
        }
    }
}
