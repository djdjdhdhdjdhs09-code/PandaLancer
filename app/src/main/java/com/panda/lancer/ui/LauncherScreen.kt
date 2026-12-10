package com.panda.lancer.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.panda.lancer.R
import com.panda.lancer.data.Loader
import com.panda.lancer.runtime.LaunchPhase
import com.panda.lancer.runtime.LauncherViewModel
import com.panda.lancer.runtime.Renderer
import com.panda.lancer.runtime.UiState
import com.panda.lancer.ui.components.GhostButton
import com.panda.lancer.ui.components.PandaCard
import com.panda.lancer.ui.components.PlayButton
import com.panda.lancer.ui.components.SegmentedChoice
import com.panda.lancer.ui.components.SkinPreview
import com.panda.lancer.ui.components.StatusPill
import com.panda.lancer.ui.theme.PandaColors

@Composable
fun LauncherScreen(vm: LauncherViewModel) {
    val s by vm.state.collectAsStateWithLifecycle()
    Box(
        Modifier
            .fillMaxSize()
            .background(PandaColors.Ink)
            .background(Brush.radialGradient(listOf(Color(0xFF0E2A22), Color.Transparent), radius = 1100f)),
    ) {
        Row(
            Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                IdentityCard(s, vm)
                ProfileCard(s, vm)
            }
            HeroPanel(s, vm, Modifier.weight(1.15f).fillMaxHeight())
            Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                RamCard(s, vm)
                RendererCard(s, vm)
                ServerCard(s, vm)
            }
        }
        LogDrawer(s, vm)
        if (s.showVersionPicker) VersionPicker(s, vm)
    }
}

@Composable
private fun fieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = PandaColors.Jade,
    unfocusedBorderColor = PandaColors.Hairline,
    focusedTextColor = PandaColors.PandaWhite,
    unfocusedTextColor = PandaColors.PandaWhite,
    cursorColor = PandaColors.Jade,
    focusedLabelColor = PandaColors.Jade,
    unfocusedLabelColor = PandaColors.Muted,
)

@Composable
private fun IdentityCard(s: UiState, vm: LauncherViewModel) {
    PandaCard(
        Modifier.fillMaxWidth(), title = "Player",
        trailing = {
            if (s.microsoftLinked) StatusPill("MICROSOFT", PandaColors.Jade) else StatusPill("OFFLINE", PandaColors.Warning)
        },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SkinPreview(s.uuid, Modifier.size(56.dp))
            Column(Modifier.weight(1f)) {
                Text(s.username.ifBlank { "Player" }, style = MaterialTheme.typography.titleMedium, color = PandaColors.PandaWhite, maxLines = 1)
                Text(s.uuid, style = MaterialTheme.typography.bodySmall, color = PandaColors.Muted, maxLines = 1, fontFamily = FontFamily.Monospace, fontSize = 9.sp)
            }
        }
        if (!s.microsoftLinked) {
            OutlinedTextField(
                value = s.username, onValueChange = vm::setUsername, singleLine = true,
                label = { Text("Player name") }, colors = fieldColors(), modifier = Modifier.fillMaxWidth(),
            )
        }
        val dc = s.msDeviceCode
        if (dc != null) {
            Text("Open ${dc.verificationUri}\nand enter code:", color = PandaColors.Muted, style = MaterialTheme.typography.bodySmall)
            Text(dc.userCode, color = PandaColors.JadeLight, style = MaterialTheme.typography.headlineSmall, fontFamily = FontFamily.Monospace)
        }
        if (s.microsoftLinked) GhostButton("Sign out", vm::signOutMicrosoft, Modifier.fillMaxWidth())
        else GhostButton("Sign in with Microsoft", vm::startMicrosoftLogin, Modifier.fillMaxWidth())
    }
}

@Composable
private fun ProfileCard(s: UiState, vm: LauncherViewModel) {
    PandaCard(Modifier.fillMaxWidth(), title = "Profile") {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(PandaColors.Ink)
                .border(1.dp, PandaColors.Hairline, RoundedCornerShape(12.dp))
                .clickable { vm.setVersionPicker(true) }.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Minecraft", style = MaterialTheme.typography.labelSmall, color = PandaColors.Muted)
                Text(s.selectedVersion, style = MaterialTheme.typography.titleMedium, color = PandaColors.PandaWhite)
            }
            Text("CHANGE", style = MaterialTheme.typography.labelSmall, color = PandaColors.JadeLight)
        }
        SegmentedChoice(Loader.values().toList(), s.loader, { it.label }, vm::setLoader, Modifier.fillMaxWidth())
    }
}

@Composable
private fun HeroPanel(s: UiState, vm: LauncherViewModel, modifier: Modifier) {
    val busy = s.phase.busy
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Image(painterResource(R.drawable.ic_panda_foreground), contentDescription = "Panda Lancer", modifier = Modifier.size(110.dp))
        Text("PANDA LANCER", style = MaterialTheme.typography.displaySmall, color = PandaColors.PandaWhite, textAlign = TextAlign.Center)
        Text("Minecraft Java • Android", style = MaterialTheme.typography.labelSmall, color = PandaColors.Muted)
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatusPill(s.selectedVersion, PandaColors.JadeLight)
            StatusPill(s.loader.label, PandaColors.Info)
            val (txt, col) = when (s.phase) {
                LaunchPhase.Idle -> "READY" to PandaColors.Jade
                LaunchPhase.Running -> "RUNNING" to PandaColors.Jade
                LaunchPhase.Blocked -> "RUNTIME NEEDED" to PandaColors.Warning
                LaunchPhase.Error -> "ERROR" to PandaColors.Error
                else -> "WORKING" to PandaColors.Info
            }
            StatusPill(txt, col)
        }
        Spacer(Modifier.height(18.dp))
        PlayButton(
            label = when (s.phase) {
                LaunchPhase.Idle -> "PLAY"
                LaunchPhase.Running -> "RUNNING"
                LaunchPhase.Blocked, LaunchPhase.Error -> "RETRY"
                else -> "PREPARING"
            },
            subtitle = s.statusText,
            progress = if (busy) s.progress else null,
            enabled = !busy,
            onClick = vm::launch,
            modifier = Modifier.fillMaxWidth(0.88f).height(84.dp),
        )
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            GhostButton("Logs (${s.logs.size})", { vm.setShowLogs(true) })
            if (busy) GhostButton("Cancel", vm::cancel, color = PandaColors.Error)
        }
    }
}

private fun ramTier(mb: Int): Pair<String, Color> = when {
    mb < 2048 -> "LITE" to PandaColors.Warning
    mb < 3072 -> "BALANCED" to PandaColors.Info
    mb < 4608 -> "PERFORMANCE" to PandaColors.Jade
    else -> "EXTREME" to PandaColors.Error
}

@Composable
private fun RamCard(s: UiState, vm: LauncherViewModel) {
    val (tier, col) = ramTier(s.ramMb)
    val steps = ((s.maxRamMb - s.minRamMb) / 256 - 1).coerceAtLeast(0)
    PandaCard(Modifier.fillMaxWidth(), title = "Memory", trailing = { StatusPill(tier, col) }) {
        Text("%.2f GB".format(s.ramMb / 1024f), style = MaterialTheme.typography.headlineSmall, color = PandaColors.PandaWhite)
        Slider(
            value = s.ramMb.toFloat(),
            onValueChange = { vm.setRam((it / 256).toInt() * 256) },
            valueRange = s.minRamMb.toFloat()..s.maxRamMb.toFloat(),
            steps = steps,
            colors = SliderDefaults.colors(
                thumbColor = PandaColors.JadeLight, activeTrackColor = PandaColors.Jade,
                inactiveTrackColor = PandaColors.Hairline, activeTickColor = Color.Transparent, inactiveTickColor = Color.Transparent,
            ),
        )
        Text(
            "Device ${"%.1f".format(s.deviceRamMb / 1024f)} GB • safe max ${"%.1f".format(s.maxRamMb / 1024f)} GB",
            style = MaterialTheme.typography.bodySmall, color = PandaColors.Muted,
        )
    }
}

@Composable
private fun RendererCard(s: UiState, vm: LauncherViewModel) {
    PandaCard(Modifier.fillMaxWidth(), title = "Renderer") {
        SegmentedChoice(Renderer.values().toList(), s.renderer, { it.short }, vm::setRenderer, Modifier.fillMaxWidth())
        Text(s.renderer.note, style = MaterialTheme.typography.bodySmall, color = PandaColors.Muted)
    }
}

@Composable
private fun ServerCard(s: UiState, vm: LauncherViewModel) {
    PandaCard(Modifier.fillMaxWidth(), title = "Server quick-connect") {
        OutlinedTextField(
            value = s.server, onValueChange = vm::setServer, singleLine = true,
            label = { Text("host:port") }, colors = fieldColors(), modifier = Modifier.fillMaxWidth(),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Join on launch", Modifier.weight(1f), color = PandaColors.PandaWhite, style = MaterialTheme.typography.bodyMedium)
            Switch(
                checked = s.autoConnect, onCheckedChange = vm::setAutoConnect,
                colors = SwitchDefaults.colors(
                    checkedTrackColor = PandaColors.Jade, checkedThumbColor = PandaColors.Ink,
                    uncheckedTrackColor = PandaColors.Hairline, uncheckedThumbColor = PandaColors.Muted, uncheckedBorderColor = Color.Transparent,
                ),
            )
        }
    }
}

@Composable
private fun BoxScope.LogDrawer(s: UiState, vm: LauncherViewModel) {
    val clipboard = LocalClipboardManager.current
    val listState = rememberLazyListState()
    LaunchedEffect(s.logs.size, s.showLogs) {
        if (s.showLogs && s.logs.isNotEmpty()) listState.scrollToItem(s.logs.size - 1)
    }
    AnimatedVisibility(
        visible = s.showLogs,
        modifier = Modifier.align(Alignment.BottomCenter),
        enter = slideInVertically { it } + fadeIn(),
        exit = slideOutVertically { it } + fadeOut(),
    ) {
        Column(
            Modifier.fillMaxWidth().fillMaxHeight(0.62f).windowInsetsPadding(WindowInsets.safeDrawing).padding(12.dp)
                .clip(RoundedCornerShape(20.dp)).background(PandaColors.Obsidian)
                .border(1.dp, PandaColors.Jade.copy(alpha = 0.4f), RoundedCornerShape(20.dp)).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("LIVE LOG", Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, color = PandaColors.JadeLight)
                GhostButton("Copy", { clipboard.setText(AnnotatedString(s.logs.joinToString("\n"))) })
                GhostButton("Clear", vm::clearLogs)
                GhostButton("Close", { vm.setShowLogs(false) })
            }
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = listState) {
                items(s.logs.size) { i ->
                    val line = s.logs[i]
                    val c = when {
                        line.contains("[E]") -> PandaColors.Error
                        line.contains("[W]") -> PandaColors.Warning
                        line.contains("[OK]") -> PandaColors.JadeLight
                        else -> PandaColors.PandaWhite.copy(alpha = 0.85f)
                    }
                    Text(line, color = c, fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 15.sp)
                }
            }
        }
    }
}

@Composable
private fun VersionPicker(s: UiState, vm: LauncherViewModel) {
    Dialog(onDismissRequest = { vm.setVersionPicker(false) }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.fillMaxWidth(0.6f).fillMaxHeight(0.85f).clip(RoundedCornerShape(20.dp)).background(PandaColors.Obsidian)
                .border(1.dp, PandaColors.Hairline, RoundedCornerShape(20.dp)).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("SELECT VERSION", Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, color = PandaColors.Muted)
                Text("Snapshots", color = PandaColors.Muted, style = MaterialTheme.typography.bodySmall)
                Switch(
                    checked = s.showSnapshots, onCheckedChange = vm::setShowSnapshots,
                    colors = SwitchDefaults.colors(checkedTrackColor = PandaColors.Jade, checkedThumbColor = PandaColors.Ink),
                )
            }
            val list = if (s.showSnapshots) s.versions else s.versions.filter { it.type == "release" }
            if (list.isEmpty()) {
                Text("Version list not loaded yet.", color = PandaColors.Muted)
                GhostButton("Reload from Mojang", vm::refreshVersions)
            } else {
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(list, key = { it.id }) { v ->
                        val sel = v.id == s.selectedVersion
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                .background(if (sel) PandaColors.Jade.copy(alpha = 0.16f) else PandaColors.Slate)
                                .clickable { vm.setVersion(v.id) }.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(v.id, Modifier.weight(1f), color = if (sel) PandaColors.JadeLight else PandaColors.PandaWhite, fontWeight = FontWeight.SemiBold)
                            Text(v.type, color = PandaColors.Muted, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            GhostButton("Close", { vm.setVersionPicker(false) }, Modifier.fillMaxWidth())
        }
    }
}
