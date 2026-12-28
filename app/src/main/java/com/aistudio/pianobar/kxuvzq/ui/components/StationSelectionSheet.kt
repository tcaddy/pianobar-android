package com.aistudio.pianobar.kxuvzq.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SheetState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aistudio.pianobar.kxuvzq.R
import com.aistudio.pianobar.kxuvzq.model.Station
import com.aistudio.pianobar.kxuvzq.ui.tvFocusHighlight
import com.aistudio.pianobar.kxuvzq.ui.theme.PianoCyan
import com.aistudio.pianobar.kxuvzq.ui.theme.PianoDarkBg
import com.aistudio.pianobar.kxuvzq.ui.theme.PianoDragHandle
import com.aistudio.pianobar.kxuvzq.ui.theme.PianoGreen
import com.aistudio.pianobar.kxuvzq.ui.theme.PianoMutedSurface
import com.aistudio.pianobar.kxuvzq.ui.theme.PianoOnAccent
import com.aistudio.pianobar.kxuvzq.ui.theme.PianoOnAccentAlt
import com.aistudio.pianobar.kxuvzq.ui.theme.PianoPurple
import com.aistudio.pianobar.kxuvzq.ui.theme.PianoRed
import com.aistudio.pianobar.kxuvzq.ui.theme.PianoSurface
import com.aistudio.pianobar.kxuvzq.ui.theme.PianoSurfaceBorder
import com.aistudio.pianobar.kxuvzq.ui.theme.PianoSurfaceElevated
import com.aistudio.pianobar.kxuvzq.ui.theme.TextPrimary
import com.aistudio.pianobar.kxuvzq.ui.theme.TextSecondary

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StationSelectionSheet(
    sheetState: SheetState,
    stations: List<Station>,
    currentStationId: String?,
    isPlaying: Boolean,
    onDismiss: () -> Unit,
    onSelectStation: (Station) -> Unit,
    onCreateStation: (name: String, seed: String) -> Unit,
    onDeleteStation: (String) -> Unit,
    onToggleQuickMix: (String) -> Unit
) {
    var showCreateForm by remember { mutableStateOf(false) }
    var showImportDialog by remember { mutableStateOf(false) }
    var importText by remember { mutableStateOf("") }
    var newStationName by remember { mutableStateOf("") }
    var newStationSeed by remember { mutableStateOf("") }
    var searchQuery by remember { mutableStateOf("") }
    val radioSuffix = stringResource(R.string.station_radio_suffix)

    // Alphabetize stations (case-insensitive) and filter by searchQuery
    val filteredStations = remember(stations, searchQuery) {
        val sorted = stations.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
        if (searchQuery.isBlank()) {
            sorted
        } else {
            val q = searchQuery.trim().lowercase()
            sorted.filter {
                it.name.lowercase().contains(q) ||
                        it.genre.lowercase().contains(q) ||
                        it.description.lowercase().contains(q)
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = PianoDarkBg,
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(vertical = 12.dp)
                    .width(44.dp)
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(PianoDragHandle)
            )
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = stringResource(R.string.stations_title),
                        color = TextPrimary,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = stringResource(R.string.stations_count, stations.size),
                        color = TextSecondary,
                        fontSize = 13.sp
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { showImportDialog = !showImportDialog },
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = PianoCyan),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.tvFocusHighlight(shape = RoundedCornerShape(12.dp))
                    ) {
                        Text(stringResource(if (showImportDialog) R.string.action_close else R.string.action_import))
                    }

                    Button(
                        onClick = {
                            showCreateForm = !showCreateForm
                            if (showCreateForm) showImportDialog = false
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (showCreateForm) PianoSurfaceElevated else PianoCyan,
                            contentColor = if (showCreateForm) TextPrimary else PianoOnAccent
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .tvFocusHighlight(shape = RoundedCornerShape(12.dp))
                            .testTag("add_station_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = stringResource(R.string.cd_create_station),
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(if (showCreateForm) R.string.action_cancel else R.string.action_create))
                    }
                }
            }

            // Quick Batch Import Stations Form
            AnimatedVisibility(visible = showImportDialog) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 16.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .border(1.dp, PianoPurple.copy(alpha = 0.5f), RoundedCornerShape(16.dp)),
                    color = PianoSurface
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = stringResource(R.string.import_title),
                            color = PianoPurple,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = stringResource(R.string.import_desc),
                            color = TextSecondary,
                            fontSize = 12.sp
                        )
                        Spacer(modifier = Modifier.height(10.dp))

                        OutlinedTextField(
                            value = importText,
                            onValueChange = { importText = it },
                            placeholder = { Text(stringResource(R.string.import_placeholder)) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(110.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = PianoPurple,
                                unfocusedBorderColor = PianoSurfaceBorder
                            )
                        )

                        Spacer(modifier = Modifier.height(10.dp))

                        Button(
                            onClick = {
                                val seeds = importText.split(',', '\n').map { it.trim() }.filter { it.isNotBlank() }
                                seeds.forEach { seed ->
                                    val stationName = if (seed.endsWith(radioSuffix, ignoreCase = true)) seed else "$seed $radioSuffix"
                                    onCreateStation(stationName, seed)
                                }
                                importText = ""
                                showImportDialog = false
                            },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = PianoPurple, contentColor = PianoOnAccentAlt),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text(stringResource(R.string.import_submit), fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            // Inline Create Station Seed Form
            AnimatedVisibility(visible = showCreateForm) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 16.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .border(1.dp, PianoCyan.copy(alpha = 0.4f), RoundedCornerShape(16.dp)),
                    color = PianoSurface
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = stringResource(R.string.create_station_title),
                            color = PianoCyan,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(10.dp))

                        OutlinedTextField(
                            value = newStationSeed,
                            onValueChange = {
                                newStationSeed = it
                                if (newStationName.isBlank() || newStationName.endsWith(radioSuffix)) {
                                    newStationName = if (it.isNotBlank()) "$it $radioSuffix" else ""
                                }
                            },
                            label = { Text(stringResource(R.string.create_station_seed_label)) },
                            placeholder = { Text(stringResource(R.string.create_station_seed_placeholder)) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("station_seed_input"),
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = PianoCyan,
                                unfocusedBorderColor = PianoSurfaceBorder
                            )
                        )

                        Spacer(modifier = Modifier.height(8.dp))

                        OutlinedTextField(
                            value = newStationName,
                            onValueChange = { newStationName = it },
                            label = { Text(stringResource(R.string.create_station_label)) },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = PianoCyan,
                                unfocusedBorderColor = PianoSurfaceBorder
                            )
                        )

                        Spacer(modifier = Modifier.height(8.dp))

                        Spacer(modifier = Modifier.height(4.dp))

                        Button(
                            onClick = {
                                if (newStationSeed.isNotBlank()) {
                                    onCreateStation(
                                        newStationName.ifBlank { "${newStationSeed.trim()} $radioSuffix" },
                                        newStationSeed.trim()
                                    )
                                    newStationName = ""
                                    newStationSeed = ""
                                    showCreateForm = false
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("create_station_submit"),
                            colors = ButtonDefaults.buttonColors(containerColor = PianoCyan, contentColor = PianoOnAccent),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text(stringResource(R.string.create_station_submit), fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Station Search Bar
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("station_search_input"),
                placeholder = { Text(stringResource(R.string.stations_search_placeholder), color = TextSecondary, fontSize = 14.sp) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = stringResource(R.string.cd_search_stations),
                        tint = TextSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = stringResource(R.string.cd_clear_search),
                                tint = TextSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(10.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = PianoGreen,
                    unfocusedBorderColor = PianoSurfaceBorder,
                    focusedContainerColor = PianoSurfaceElevated,
                    unfocusedContainerColor = PianoSurfaceElevated,
                    focusedTextColor = TextPrimary,
                    unfocusedTextColor = TextPrimary
                )
            )

            Spacer(modifier = Modifier.height(12.dp))

            // Station List
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (filteredStations.isEmpty()) {
                    item {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .border(1.dp, PianoSurfaceBorder, RoundedCornerShape(12.dp)),
                            color = PianoSurface
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    text = stringResource(R.string.stations_search_empty, searchQuery),
                                    color = TextSecondary,
                                    fontSize = 14.sp
                                )
                            }
                        }
                    }
                }

                items(
                    count = filteredStations.size,
                    key = { index -> "${filteredStations[index].id}_$index" }
                ) { index ->
                    val station = filteredStations[index]
                    val isSelected = station.id == currentStationId
                    val quickMixDescription = stringResource(R.string.cd_include_in_quickmix, station.name)

                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .tvFocusHighlight(shape = RoundedCornerShape(16.dp), scaleOnFocus = 1.01f)
                            .clip(RoundedCornerShape(16.dp))
                            .border(
                                width = if (isSelected) 1.5.dp else 1.dp,
                                color = if (isSelected) PianoCyan else PianoSurfaceBorder,
                                shape = RoundedCornerShape(16.dp)
                            )
                            .clickable {
                                onSelectStation(station)
                                onDismiss()
                            }
                            .testTag("station_card_${station.id}"),
                        color = if (isSelected) PianoSurfaceElevated else PianoSurface
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(
                                        if (isSelected) PianoCyan.copy(alpha = 0.2f) else PianoMutedSurface
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = ImageVector.vectorResource(
                                        if (station.isQuickMix) R.drawable.ic_icon_shuffle else R.drawable.ic_icon_radio
                                    ),
                                    contentDescription = null,
                                    tint = if (isSelected) PianoCyan else TextSecondary,
                                    modifier = Modifier.size(24.dp)
                                )
                            }

                            Spacer(modifier = Modifier.width(14.dp))

                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = station.name,
                                        color = if (isSelected) PianoCyan else TextPrimary,
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    if (station.isQuickMix) {
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = stringResource(R.string.stations_quickmix_badge),
                                            color = PianoPurple,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }

                                Text(
                                    text = station.description,
                                    color = TextSecondary,
                                    fontSize = 12.sp,
                                    maxLines = 1
                                )
                            }

                            // Visualizer indicator if playing this station
                            if (isSelected) {
                                VisualizerBars(
                                    isPlaying = isPlaying,
                                    barCount = 6,
                                    maxHeight = 20.dp
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                            }

                            if (!station.isQuickMix) {
                                Switch(
                                    checked = station.isInQuickMix,
                                    onCheckedChange = { onToggleQuickMix(station.id) },
                                    modifier = Modifier
                                        .testTag("station_quickmix_${station.id}")
                                        .semantics {
                                            contentDescription = quickMixDescription
                                        },
                                    colors = SwitchDefaults.colors(
                                        checkedTrackColor = PianoPurple,
                                        checkedThumbColor = PianoOnAccentAlt
                                    )
                                )
                            }

                            if (station.isCustom) {
                                IconButton(
                                    onClick = { onDeleteStation(station.id) },
                                    modifier = Modifier
                                        .size(48.dp)
                                        .tvFocusHighlight(shape = CircleShape, scaleOnFocus = 1.1f)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Delete,
                                        contentDescription = stringResource(R.string.cd_delete_station),
                                        tint = PianoRed.copy(alpha = 0.8f),
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
