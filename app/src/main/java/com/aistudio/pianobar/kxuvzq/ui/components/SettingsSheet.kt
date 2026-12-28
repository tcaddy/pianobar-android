package com.aistudio.pianobar.kxuvzq.ui.components

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Settings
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.aistudio.pianobar.kxuvzq.R
import com.aistudio.pianobar.kxuvzq.player.PianobarPlayerManager
import com.aistudio.pianobar.kxuvzq.ui.tvFocusHighlight
import com.aistudio.pianobar.kxuvzq.ui.theme.PianoCyan
import com.aistudio.pianobar.kxuvzq.ui.theme.PianoDarkBg
import com.aistudio.pianobar.kxuvzq.ui.theme.PianoDragHandle
import com.aistudio.pianobar.kxuvzq.ui.theme.PianoGreen
import com.aistudio.pianobar.kxuvzq.ui.theme.PianoOnAccent
import com.aistudio.pianobar.kxuvzq.ui.theme.PianoOnSuccess
import com.aistudio.pianobar.kxuvzq.ui.theme.PianoPurple
import com.aistudio.pianobar.kxuvzq.ui.theme.PianoRed
import com.aistudio.pianobar.kxuvzq.ui.theme.PianoSurface
import com.aistudio.pianobar.kxuvzq.ui.theme.PianoSurfaceBorder
import com.aistudio.pianobar.kxuvzq.ui.theme.PianoSurfaceElevated
import com.aistudio.pianobar.kxuvzq.ui.theme.AiSlopGradients
import com.aistudio.pianobar.kxuvzq.ui.theme.AiSlopPalette
import com.aistudio.pianobar.kxuvzq.ui.theme.BodyFontFamily
import com.aistudio.pianobar.kxuvzq.ui.theme.DisplayFontFamily
import com.aistudio.pianobar.kxuvzq.ui.theme.MonoFontFamily
import com.aistudio.pianobar.kxuvzq.ui.theme.PianobarPalette
import com.aistudio.pianobar.kxuvzq.ui.theme.PianobarThemes
import com.aistudio.pianobar.kxuvzq.ui.theme.TextPrimary
import com.aistudio.pianobar.kxuvzq.ui.theme.TextSecondary
import com.aistudio.pianobar.kxuvzq.ui.theme.displayFontFor

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsSheet(
    sheetState: SheetState,
    onDismiss: () -> Unit,
    onShowSavedToast: () -> Unit
) {
    val playerManager = PianobarPlayerManager.getInstance()
    val state by playerManager.state.collectAsState()
    val prefs = playerManager.getPreferences()

    var pandoraUser by remember {
        mutableStateOf(prefs?.username ?: state.userEmail)
    }
    var pandoraPass by remember {
        mutableStateOf(prefs?.password ?: "")
    }
    var passwordVisible by remember { mutableStateOf(false) }

    var highQualityAudio by remember {
        mutableStateOf(prefs?.isHighQualityAudio ?: state.isHighQualityAudio)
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
                .verticalScroll(rememberScrollState())
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(PianoSurfaceElevated)
                        .border(1.dp, PianoSurfaceBorder, RoundedCornerShape(6.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Settings,
                        contentDescription = null,
                        tint = TextSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Text(
                        text = stringResource(R.string.settings_title),
                        fontFamily = DisplayFontFamily,
                        color = TextPrimary,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = stringResource(R.string.settings_subtitle),
                        fontFamily = BodyFontFamily,
                        color = TextSecondary,
                        fontSize = 12.sp
                    )
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            // Active Account Status Card
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .border(
                        1.dp,
                        if (state.isUserLoggedIn) PianoGreen.copy(alpha = 0.5f) else PianoSurfaceBorder,
                        RoundedCornerShape(16.dp)
                    ),
                color = PianoSurface
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = if (state.isUserLoggedIn) Icons.Default.CheckCircle else Icons.Default.Person,
                                contentDescription = null,
                                tint = if (state.isUserLoggedIn) PianoGreen else TextSecondary,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(if (state.isUserLoggedIn) R.string.account_active else R.string.account_not_signed_in),
                                color = if (state.isUserLoggedIn) PianoGreen else TextSecondary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        if (state.isUserLoggedIn) {
                            OutlinedButton(
                                onClick = {
                                    playerManager.logoutAccount()
                                    pandoraUser = ""
                                    pandoraPass = ""
                                },
                                shape = RoundedCornerShape(8.dp),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = PianoRed),
                                modifier = Modifier.tvFocusHighlight(shape = RoundedCornerShape(8.dp))
                            ) {
                                Icon(
                                    imageVector = ImageVector.vectorResource(R.drawable.ic_icon_logout),
                                    contentDescription = null,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(stringResource(R.string.action_sign_out), fontSize = 12.sp)
                            }
                        }
                    }

                    if (state.isUserLoggedIn) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = stringResource(R.string.account_logged_in_as, state.userEmail),
                            color = PianoCyan,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                    } else {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = stringResource(R.string.account_sign_in_prompt),
                            color = TextSecondary,
                            fontSize = 12.sp
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Pandora Credentials Form
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .border(1.dp, PianoSurfaceBorder, RoundedCornerShape(16.dp)),
                color = PianoSurface
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = stringResource(R.string.credentials_title),
                        color = PianoCyan,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = stringResource(R.string.credentials_desc),
                        color = TextSecondary,
                        fontSize = 12.sp
                    )

                    Spacer(modifier = Modifier.height(14.dp))

                    // Username / Email input
                    OutlinedTextField(
                        value = pandoraUser,
                        onValueChange = { pandoraUser = it },
                        label = { Text(stringResource(R.string.credentials_email_label)) },
                        placeholder = { Text(stringResource(R.string.credentials_email_placeholder)) },
                        leadingIcon = {
                            Icon(Icons.Default.Person, contentDescription = null, tint = TextSecondary)
                        },
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Email,
                            imeAction = ImeAction.Next,
                            autoCorrectEnabled = false
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("pandora_email_input"),
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = PianoCyan,
                            unfocusedBorderColor = PianoSurfaceBorder
                        )
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    // Password input with visibility toggle and dictionary predictions disabled
                    OutlinedTextField(
                        value = pandoraPass,
                        onValueChange = { pandoraPass = it },
                        label = { Text(stringResource(R.string.credentials_password_label)) },
                        placeholder = { Text(stringResource(R.string.credentials_password_placeholder)) },
                        leadingIcon = {
                            Icon(
                                imageVector = ImageVector.vectorResource(R.drawable.ic_icon_key),
                                contentDescription = null,
                                tint = TextSecondary
                            )
                        },
                        trailingIcon = {
                            val icon = ImageVector.vectorResource(
                                if (passwordVisible) R.drawable.ic_icon_visibility else R.drawable.ic_icon_visibility_off
                            )
                            val description = stringResource(
                                if (passwordVisible) R.string.login_password_hide else R.string.login_password_show
                            )
                            IconButton(
                                onClick = { passwordVisible = !passwordVisible },
                                modifier = Modifier.testTag("toggle_password_visibility_btn")
                            ) {
                                Icon(
                                    imageVector = icon,
                                    contentDescription = description,
                                    tint = if (passwordVisible) PianoCyan else TextSecondary
                                )
                            }
                        },
                        visualTransformation = if (passwordVisible) {
                            VisualTransformation.None
                        } else {
                            PasswordVisualTransformation('\u2022')
                        },
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            imeAction = ImeAction.Done,
                            autoCorrectEnabled = false
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("pandora_password_input"),
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = PianoCyan,
                            unfocusedBorderColor = PianoSurfaceBorder
                        )
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(start = 2.dp)
                    ) {
                        Icon(
                            imageVector = ImageVector.vectorResource(R.drawable.ic_icon_security),
                            contentDescription = stringResource(R.string.cd_hardware_security),
                            tint = PianoGreen,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.credentials_encryption_note),
                            color = PianoGreen,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Audio & Playback Options
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .border(1.dp, PianoSurfaceBorder, RoundedCornerShape(16.dp)),
                color = PianoSurface
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = stringResource(R.string.playback_quality_title),
                        color = TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                stringResource(R.string.playback_quality_label),
                                color = if (state.isSubscriber) TextPrimary else TextSecondary,
                                fontSize = 14.sp
                            )
                            Text(
                                stringResource(
                                    if (state.isSubscriber) R.string.playback_quality_desc_subscriber
                                    else R.string.playback_quality_desc_free
                                ),
                                color = TextSecondary,
                                fontSize = 12.sp
                            )
                        }
                        Switch(
                            checked = state.isSubscriber && highQualityAudio,
                            onCheckedChange = { if (state.isSubscriber) highQualityAudio = it },
                            enabled = state.isSubscriber,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = PianoOnSuccess,
                                checkedTrackColor = PianoGreen,
                                uncheckedThumbColor = TextSecondary,
                                uncheckedTrackColor = PianoSurfaceElevated
                            )
                        )
                    }

                }
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val context = LocalContext.current
                var notificationsGranted by remember {
                    mutableStateOf(
                        ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.POST_NOTIFICATIONS
                        ) == PackageManager.PERMISSION_GRANTED
                    )
                }
                val permissionLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestPermission()
                ) { granted ->
                    notificationsGranted = granted
                    // The system stops showing the dialog after two denials; send the user to app settings instead.
                    if (!granted) {
                        context.startActivity(
                            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .border(1.dp, PianoSurfaceBorder, RoundedCornerShape(16.dp)),
                    color = PianoSurface
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = stringResource(R.string.settings_notifications_title),
                            color = TextPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = stringResource(R.string.settings_notifications_desc),
                            color = TextSecondary,
                            fontSize = 12.sp
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        if (notificationsGranted) {
                            Text(
                                text = stringResource(R.string.settings_notifications_on),
                                color = PianoGreen,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium
                            )
                        } else {
                            OutlinedButton(
                                onClick = { permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) },
                                shape = RoundedCornerShape(8.dp),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = PianoCyan)
                            ) {
                                Text(stringResource(R.string.settings_notifications_allow), fontSize = 12.sp)
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Appearance
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .border(1.dp, PianoSurfaceBorder, RoundedCornerShape(16.dp))
                    .testTag("theme_selector"),
                color = PianoSurface
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = stringResource(R.string.appearance_title),
                        fontFamily = DisplayFontFamily,
                        color = TextPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = stringResource(R.string.appearance_subtitle),
                        fontFamily = BodyFontFamily,
                        color = TextSecondary,
                        fontSize = 12.sp
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        PianobarThemes.all.forEach { palette ->
                            ThemeSwatch(
                                palette = palette,
                                selected = palette.id == state.themeId,
                                onClick = { playerManager.setTheme(palette.id) }
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Sleep Timer Card
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .border(
                        1.dp,
                        if (state.isSleepTimerActive) PianoCyan.copy(alpha = 0.6f) else PianoSurfaceBorder,
                        RoundedCornerShape(12.dp)
                    ),
                color = PianoSurface
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = stringResource(R.string.sleep_timer_title),
                                color = if (state.isSleepTimerActive) PianoCyan else TextPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = if (state.isSleepTimerActive) {
                                    val remainingMins = state.sleepTimerRemainingSeconds / 60
                                    val remainingSecs = state.sleepTimerRemainingSeconds % 60
                                    stringResource(
                                        R.string.sleep_timer_stopping,
                                        String.format(java.util.Locale.US, "%02d:%02d", remainingMins, remainingSecs)
                                    )
                                } else {
                                    stringResource(R.string.sleep_timer_desc)
                                },
                                color = if (state.isSleepTimerActive) PianoCyan else TextSecondary,
                                fontSize = 12.sp,
                                fontWeight = if (state.isSleepTimerActive) FontWeight.SemiBold else FontWeight.Normal
                            )
                        }

                        if (state.isSleepTimerActive) {
                            OutlinedButton(
                                onClick = { playerManager.cancelSleepTimer() },
                                shape = RoundedCornerShape(8.dp),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = PianoRed)
                            ) {
                                Text(stringResource(R.string.action_cancel), fontSize = 12.sp)
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    // Preset buttons
                    val timerPresets = listOf(15, 30, 45, 60)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        timerPresets.forEach { minutes ->
                            val isSelected = state.isSleepTimerActive &&
                                    (state.sleepTimerRemainingSeconds <= minutes * 60L &&
                                     state.sleepTimerRemainingSeconds > (minutes - 15) * 60L)
                            Button(
                                onClick = { playerManager.startSleepTimer(minutes) },
                                modifier = Modifier
                                    .weight(1f)
                                    .tvFocusHighlight(shape = RoundedCornerShape(8.dp)),
                                shape = RoundedCornerShape(8.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (isSelected) PianoCyan else PianoSurfaceElevated,
                                    contentColor = if (isSelected) PianoOnAccent else TextPrimary
                                )
                            ) {
                                Text(
                                    text = stringResource(R.string.sleep_timer_preset_minutes, minutes),
                                    fontSize = 12.sp,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // CLI Shortcuts Reference Guide
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .border(1.dp, PianoSurfaceBorder, RoundedCornerShape(12.dp)),
                color = PianoSurface
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = stringResource(R.string.shortcuts_title),
                        color = PianoGreen,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    val shortcuts = listOf(
                        "p" to stringResource(R.string.shortcut_play_pause),
                        "n" to stringResource(R.string.shortcut_next),
                        "+" to stringResource(R.string.shortcut_love),
                        "-" to stringResource(R.string.shortcut_ban),
                        "t" to stringResource(R.string.shortcut_tired),
                        "b" to stringResource(R.string.shortcut_bookmark),
                        "e" to stringResource(R.string.shortcut_explain),
                        "s" to stringResource(R.string.shortcut_stations),
                        "h" to stringResource(R.string.shortcut_history),
                        "sleep" to stringResource(R.string.shortcut_sleep),
                        "q" to stringResource(R.string.shortcut_quit)
                    )
                    shortcuts.forEach { (cmd, desc) ->
                        Row(modifier = Modifier.padding(vertical = 2.dp)) {
                            Text(
                                text = stringResource(R.string.shortcut_cmd_format, cmd),
                                fontFamily = MonoFontFamily,
                                color = PianoGreen,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = desc,
                                color = TextSecondary,
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }

        Spacer(modifier = Modifier.height(18.dp))

        // Save & Load Account Button
        Button(
            onClick = {
                playerManager.saveAndLoginAccount(
                    user = pandoraUser,
                    pass = pandoraPass,
                    highQuality = highQualityAudio
                )
                onShowSavedToast()
                onDismiss()
            },
            modifier = Modifier
                .fillMaxWidth()
                .tvFocusHighlight(shape = RoundedCornerShape(8.dp), scaleOnFocus = 1.02f)
                .testTag("save_settings_button"),
            colors = ButtonDefaults.buttonColors(
                containerColor = PianoGreen,
                contentColor = PianoOnSuccess
            ),
            shape = RoundedCornerShape(8.dp)
        ) {
            Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = stringResource(
                    if (pandoraUser.isNotBlank()) R.string.save_connect_account else R.string.save_settings
                ),
                fontWeight = FontWeight.Bold
            )
        }

            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
private fun ThemeSwatch(
    palette: PianobarPalette,
    selected: Boolean,
    onClick: () -> Unit
) {
    val isSlopSwatch = palette.id == AiSlopPalette.id
    val specimenFont = displayFontFor(palette.typographyStyle)
    val themeName = stringResource(themeNameRes(palette.id))
    val themeCaption = stringResource(themeCaptionRes(palette.id))
    val themeDescription = stringResource(R.string.theme_cd_format, themeName, themeCaption)
    Surface(
        onClick = onClick,
        modifier = Modifier
            .width(126.dp)
            .height(86.dp)
            .tvFocusHighlight(shape = RoundedCornerShape(12.dp), scaleOnFocus = 1.04f)
            .testTag("theme_option_${palette.id}")
            .semantics { contentDescription = themeDescription },
        shape = RoundedCornerShape(12.dp),
        color = if (selected) palette.surfaceElevated else palette.surface,
        contentColor = palette.textPrimary,
        border = when {
            isSlopSwatch -> BorderStroke(
                width = if (selected) 2.dp else 1.2.dp,
                brush = AiSlopGradients.borderBrush
            )
            selected -> BorderStroke(2.dp, palette.accent)
            else -> BorderStroke(1.dp, palette.border)
        }
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(palette.background, palette.surfaceElevated, palette.accent, palette.success)
                        .forEach { swatch ->
                            Box(
                                modifier = Modifier
                                    .size(11.dp)
                                    .clip(CircleShape)
                                    .background(swatch)
                                    .border(0.8.dp, palette.border, CircleShape)
                            )
                        }
                }
                Text(
                    text = stringResource(R.string.theme_swatch_sample),
                    fontFamily = specimenFont,
                    color = palette.accent,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Column {
                Text(
                    text = if (isSlopSwatch) {
                        stringResource(R.string.theme_ai_slop_name_prefixed, themeName)
                    } else {
                        themeName
                    },
                    fontFamily = specimenFont,
                    color = if (selected) palette.accent else palette.textPrimary,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
                Text(
                    text = themeCaption.substringBefore(" ·"),
                    color = palette.textSecondary,
                    fontSize = 10.sp,
                    maxLines = 1
                )
            }
        }
    }
}

private fun themeNameRes(themeId: String): Int = when (themeId) {
    "amber-crt" -> R.string.theme_amber_crt_name
    "ice" -> R.string.theme_ice_name
    "solarized" -> R.string.theme_solarized_name
    "newsprint" -> R.string.theme_newsprint_name
    "ai-slop" -> R.string.theme_ai_slop_name
    else -> R.string.theme_midnight_name
}

private fun themeCaptionRes(themeId: String): Int = when (themeId) {
    "amber-crt" -> R.string.theme_amber_crt_caption
    "ice" -> R.string.theme_ice_caption
    "solarized" -> R.string.theme_solarized_caption
    "newsprint" -> R.string.theme_newsprint_caption
    "ai-slop" -> R.string.theme_ai_slop_caption
    else -> R.string.theme_midnight_caption
}
