package com.nathaniel.tvhome.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Air
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import androidx.compose.ui.window.Dialog
import com.nathaniel.tvhome.media.MediaState
import com.nathaniel.tvhome.ui.LocalContainer
import com.nathaniel.tvhome.ui.components.GlassSurface
import com.nathaniel.tvhome.ui.components.tvClickable
import com.nathaniel.tvhome.ui.home.OWNER_NAME
import com.nathaniel.tvhome.ui.navigation.LocalNavigator
import com.nathaniel.tvhome.ui.theme.Scenic
import com.nathaniel.tvhome.smarthome.HomeAssistantEntity
import com.nathaniel.tvhome.smarthome.HomeAssistantState
import com.nathaniel.tvhome.smarthome.HomeAssistantStatus

private val DashboardGold = Color(0xFFF2C94C)
private val HomeAssistantStatus.dashboardLabel: String
    get() = when (this) {
        HomeAssistantStatus.NotConfigured -> "NOT CONNECTED"
        HomeAssistantStatus.Connecting -> "CONNECTING"
        HomeAssistantStatus.Connected -> "CONNECTED"
        HomeAssistantStatus.Error -> "ACTION NEEDED"
    }

@Composable
fun HomeDashboardScreen() {
    val container = LocalContainer.current
    val navigator = LocalNavigator.current
    val media by container.media.state.collectAsStateWithLifecycle()
    val homeState by container.homeAssistant.state.collectAsStateWithLifecycle()
    val homeConnected = homeState.status == HomeAssistantStatus.Connected
    val securityEntities = homeState.entities.filter { it.domain in setOf("camera", "binary_sensor", "lock", "alarm_control_panel") }
    val cameraEntities = homeState.entities.filter { it.domain == "camera" }
    val networkEntities = homeState.entities.filter {
        it.domain == "device_tracker" || it.entityId.contains("wifi", ignoreCase = true) || it.entityId.contains("network", ignoreCase = true)
    }
    val lightEntities = homeState.entities.filter { it.domain in setOf("light", "switch", "fan", "input_boolean") }
    val climateEntity = homeState.entities.firstOrNull { it.domain == "climate" }
    var showConnectionSetup by remember { mutableStateOf(false) }
    var selectedNavigation by remember { mutableIntStateOf(0) }
    val connectHome = { showConnectionSetup = true }

    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.horizontalGradient(
                        listOf(Color.Black.copy(alpha = 0.52f), Color.Black.copy(alpha = 0.24f), Color.Black.copy(alpha = 0.44f)),
                    ),
                ),
        )
        Row(
            Modifier.fillMaxSize().padding(horizontal = 28.dp, vertical = 22.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            DashboardRail(
                selected = selectedNavigation,
                onSelect = { index ->
                    selectedNavigation = index
                    if (index == 0) navigator.back()
                },
            )
            Column(
                Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                DashboardHeader(
                    homeState = homeState,
                    onConnect = connectHome,
                )
                Row(
                    Modifier.weight(1.08f).fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    ActivityPanel(homeState, Modifier.weight(0.92f), container.homeAssistant::toggle)
                    ClimatePanel(
                        climateEntity,
                        homeConnected,
                        Modifier.weight(1.12f),
                        onConnect = connectHome,
                        onAdjust = container.homeAssistant::adjustClimate,
                    )
                    Column(
                        Modifier.weight(0.82f).fillMaxHeight(),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        DevicePanel("CCTV", "Camera devices", Icons.Rounded.CameraAlt, cameraEntities, homeConnected, container.homeAssistant::toggle, Modifier.weight(1f), connectHome)
                        DevicePanel("Security", "Security devices", Icons.Rounded.Security, securityEntities, homeConnected, container.homeAssistant::toggle, Modifier.weight(1f), connectHome)
                    }
                }
                Row(
                    Modifier.weight(0.74f).fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    DevicePanel("Wi-Fi", "Network status", Icons.Rounded.Wifi, networkEntities, homeConnected, container.homeAssistant::toggle, Modifier.weight(0.72f), connectHome)
                    DevicePanel("Lighting", "Light and switch entities", Icons.Rounded.Lightbulb, lightEntities, homeConnected, container.homeAssistant::toggle, Modifier.weight(0.72f), connectHome)
                    MusicPanel(media, Modifier.weight(1.0f))
                    EnergyPanel(Modifier.weight(1.62f))
                }
            }
        }
        if (showConnectionSetup) {
            HomeAssistantSetupDialog(
                state = homeState,
                onConnect = container.homeAssistant::connect,
                onReconnect = container.homeAssistant::reconnectSaved,
                onDisconnect = container.homeAssistant::disconnect,
                onClose = { showConnectionSetup = false },
            )
        }
    }
}

@Composable
private fun DashboardRail(selected: Int, onSelect: (Int) -> Unit) {
    Column(
        Modifier.width(58.dp).fillMaxHeight(),
        verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        listOf(
            Icons.Rounded.Home,
            Icons.Rounded.Bolt,
            Icons.Rounded.CameraAlt,
            Icons.Rounded.Security,
        ).forEachIndexed { index, icon ->
            DashboardRailButton(icon, index == selected) { onSelect(index) }
        }
        Spacer(Modifier.weight(1f))
        DashboardRailButton(Icons.AutoMirrored.Rounded.ArrowBack, false) { onSelect(0) }
    }
}

@Composable
private fun DashboardRailButton(icon: androidx.compose.ui.graphics.vector.ImageVector, selected: Boolean, onClick: () -> Unit) {
    val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Box(
        Modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(if (selected) Color.White.copy(alpha = 0.9f) else Color.White.copy(alpha = 0.10f))
            .tvClickable(interaction, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = if (selected) Color(0xFF222222) else Color.White.copy(alpha = 0.85f), modifier = Modifier.size(22.dp))
    }
}

@Composable
private fun DashboardHeader(homeState: HomeAssistantState, onConnect: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(82.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text("Hey, $OWNER_NAME!", style = Scenic.ScreenTitle.copy(fontSize = 32.sp, color = Color.White))
            Text("Ready to control your smart home?", style = Scenic.BodySecondary.copy(fontSize = 16.sp, color = Color.White.copy(alpha = 0.78f)))
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(horizontalAlignment = Alignment.End) {
                Text("HOME ASSISTANT", style = Scenic.Title.copy(fontSize = 15.sp, color = Color.White))
                Text(homeState.baseUrl?.removePrefix("https://")?.takeWhile { it != '/' } ?: "Add a server", style = Scenic.Caption.copy(color = Color.White.copy(alpha = 0.66f)), maxLines = 1)
            }
            Box(
                Modifier
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.12f))
                    .border(1.dp, Color.White.copy(alpha = 0.16f), CircleShape)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                Text(
                    "HOME ASSISTANT  |  ${homeState.status.dashboardLabel}",
                    style = Scenic.Caption.copy(fontSize = 10.sp, color = if (homeState.status == HomeAssistantStatus.Connected) Color(0xFF9DE3BA) else DashboardGold, fontWeight = FontWeight.Bold),
                    maxLines = 1,
                )
            }
            DashboardActionButton(
                text = "Connection",
                icon = Icons.Rounded.Link,
                onClick = onConnect,
            )
        }
    }
}

@Composable
private fun HomeAssistantSetupDialog(
    state: HomeAssistantState,
    onConnect: (String, String) -> Unit,
    onReconnect: () -> Unit,
    onDisconnect: () -> Unit,
    onClose: () -> Unit,
) {
    var baseUrl by remember(state.baseUrl) { mutableStateOf(state.baseUrl.orEmpty()) }
    var token by remember { mutableStateOf("") }
    Dialog(onDismissRequest = onClose) {
        GlassSurface(
            shape = RoundedCornerShape(22.dp),
            modifier = Modifier.fillMaxWidth(0.82f).widthIn(max = 720.dp),
            elevation = 28.dp,
            tintBoost = 0.22f,
            strongBlur = true,
        ) {
            Column(Modifier.fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Connect Home Assistant", style = Scenic.Title.copy(fontSize = 23.sp, color = Color.White))
                Text(
                    "Use your Home Assistant HTTPS address and a long-lived access token.",
                    style = Scenic.Body.copy(color = Color.White.copy(alpha = 0.86f)),
                )
                DashboardTextField("Server URL", baseUrl, { baseUrl = it }, "https://home.example.com", password = false)
                DashboardTextField("Long-lived access token", token, { token = it }, "Enter token on this TV", password = true)
                Text(state.message ?: "The token is encrypted and stored only on this TV. HTTPS is required.", style = Scenic.Caption.copy(color = DashboardGold))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    DashboardActionButton("Connect", Icons.Rounded.Link, onClick = {
                        if (token.isBlank() && baseUrl == state.baseUrl) onReconnect() else onConnect(baseUrl, token)
                        token = ""
                    })
                    if (state.baseUrl != null) {
                        DashboardActionButton("Forget connection", Icons.Rounded.PowerSettingsNew, onDisconnect)
                    }
                    DashboardActionButton("Close", Icons.AutoMirrored.Rounded.ArrowBack, onClose)
                }
            }
        }
    }
}

@Composable
private fun DashboardTextField(label: String, value: String, onValueChange: (String) -> Unit, placeholder: String, password: Boolean) {
    val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(label, style = Scenic.Caption.copy(color = Color.White.copy(alpha = 0.76f)))
        Box(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(Color.White.copy(alpha = 0.10f))
                .border(1.dp, Color.White.copy(alpha = if (focused) 0.82f else 0.22f), RoundedCornerShape(12.dp))
                .padding(horizontal = 14.dp, vertical = 13.dp),
        ) {
            if (value.isEmpty()) Text(placeholder, style = Scenic.Body.copy(color = Color.White.copy(alpha = 0.48f)))
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = Scenic.Body.copy(color = Color.White),
                visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
                keyboardOptions = KeyboardOptions(keyboardType = if (password) KeyboardType.Password else KeyboardType.Uri),
                interactionSource = interaction,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun ActivityPanel(homeState: HomeAssistantState, modifier: Modifier = Modifier, onToggle: (String) -> Unit) {
    DashboardPanel(modifier) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Activity", style = Scenic.Title.copy(fontSize = 19.sp, color = Color.White))
                Text(
                    if (homeState.status == HomeAssistantStatus.Connected) "${homeState.entities.size} live entities" else "Preview timeline",
                    style = Scenic.Caption.copy(color = Color.White.copy(alpha = 0.58f)),
                )
            }
            Text("TODAY", style = Scenic.Caption.copy(fontSize = 10.sp, color = DashboardGold, fontWeight = FontWeight.Bold))
        }
        Spacer(Modifier.height(18.dp))
        if (homeState.status == HomeAssistantStatus.Connected && homeState.entities.isNotEmpty()) {
            homeState.entities.take(3).forEach { entity -> LiveDeviceEntry(entity, onToggle) }
        } else if (homeState.status == HomeAssistantStatus.Connected) {
            Text("No entities were returned by Home Assistant", style = Scenic.Body.copy(color = Color.White.copy(alpha = 0.72f)))
        } else {
            ActivityEntry("09:36", "Smart Lamp", "Turned on automatically", true)
            ActivityEntry("09:04", "Air Conditioner", "Set to 22 C", false)
        }
        Spacer(Modifier.weight(1f))
        Text(
            homeState.message ?: if (homeState.status == HomeAssistantStatus.Connected) "Live Home Assistant entities" else "Connect Home Assistant to load live devices",
            style = Scenic.Caption.copy(color = Color.White.copy(alpha = 0.58f)),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun LiveDeviceEntry(device: HomeAssistantEntity, onToggle: (String) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(if (device.state == "on") DashboardGold else Color.White.copy(alpha = 0.36f)))
        Text(device.name, modifier = Modifier.weight(1f), style = Scenic.Body.copy(fontSize = 14.sp, color = Color.White), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            device.detail ?: device.state.replaceFirstChar { it.uppercase() },
            style = Scenic.Caption.copy(color = Color.White.copy(alpha = 0.65f)),
        )
        if (device.canToggle) DashboardRoundButton(Icons.Rounded.PowerSettingsNew, "Toggle ${device.name}") { onToggle(device.entityId) }
    }
}

@Composable
private fun ActivityEntry(time: String, title: String, detail: String, active: Boolean) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(time, style = Scenic.Tabular.copy(fontSize = 12.sp, color = Color.White.copy(alpha = 0.66f)))
        Box(Modifier.size(8.dp).clip(CircleShape).background(if (active) DashboardGold else Color.White.copy(alpha = 0.36f)))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = Scenic.Body.copy(fontSize = 14.sp, color = Color.White, fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(detail, style = Scenic.Caption.copy(fontSize = 11.sp, color = Color.White.copy(alpha = 0.6f)), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun ClimatePanel(
    entity: HomeAssistantEntity?,
    connected: Boolean,
    modifier: Modifier = Modifier,
    onConnect: () -> Unit,
    onAdjust: (String, Double) -> Unit,
) {
    DashboardPanel(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Rounded.Air, contentDescription = null, tint = Color.White.copy(alpha = 0.76f), modifier = Modifier.size(20.dp))
            Column(Modifier.weight(1f)) {
                Text(entity?.name ?: "Climate", style = Scenic.Title.copy(fontSize = 18.sp, color = Color.White), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(if (entity != null) "Home Assistant  |  Live" else if (connected) "No climate entity found" else "Preview only", style = Scenic.Caption.copy(color = Color.White.copy(alpha = 0.6f)))
            }
            Text(entity?.state?.uppercase() ?: "--", style = Scenic.Caption.copy(fontSize = 10.sp, color = DashboardGold, fontWeight = FontWeight.Bold), maxLines = 1)
        }
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(176.dp)) {
                val stroke = Stroke(width = 7.dp.toPx(), cap = StrokeCap.Round)
                drawArc(Color.White.copy(alpha = 0.2f), 135f, 270f, false, style = stroke)
                if (entity != null) drawArc(DashboardGold, 135f, 178f, false, style = stroke)
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(entity?.detail ?: if (connected) "No climate data" else "--", style = Scenic.ScreenTitle.copy(fontSize = 29.sp, color = Color.White), maxLines = 1)
                Text(if (entity != null) "Live climate state" else if (connected) "No live climate data" else "Preview only", style = Scenic.Caption.copy(color = Color.White.copy(alpha = 0.62f)))
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(entity?.detail ?: if (connected) "No climate entity" else "Fan speed  |  Timer  |  Auto", modifier = Modifier.weight(1f), style = Scenic.Caption.copy(color = Color.White.copy(alpha = 0.65f)), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (entity?.targetTemperature != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    DashboardRoundButton(Icons.Rounded.Remove, "Lower temperature") { onAdjust(entity.entityId, -0.5) }
                    DashboardRoundButton(Icons.Rounded.Add, "Raise temperature") { onAdjust(entity.entityId, 0.5) }
                }
            } else if (entity == null) {
                DashboardRoundButton(Icons.Rounded.Link, "Configure Home Assistant", onConnect)
            }
        }
    }
}

@Composable
private fun DevicePanel(
    title: String,
    detail: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    entities: List<HomeAssistantEntity>,
    connected: Boolean,
    onToggle: (String) -> Unit,
    modifier: Modifier = Modifier,
    onConnect: () -> Unit,
) {
    DashboardPanel(modifier) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            Box(Modifier.size(34.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.15f)), contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
            }
            Text(if (connected) "LIVE" else "PREVIEW", style = Scenic.Caption.copy(fontSize = 9.sp, color = DashboardGold, fontWeight = FontWeight.Bold), maxLines = 1)
        }
        Spacer(Modifier.height(6.dp))
        Text(title, style = Scenic.Title.copy(fontSize = 17.sp, color = Color.White), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (connected) {
            if (entities.isEmpty()) {
                Text("No matching entities", style = Scenic.Caption.copy(color = Color.White.copy(alpha = 0.62f)), maxLines = 2, overflow = TextOverflow.Ellipsis)
            } else {
                entities.take(2).forEach { entity -> CompactEntityRow(entity, onToggle) }
                Spacer(Modifier.weight(1f))
            }
            if (entities.isEmpty()) Spacer(Modifier.weight(1f))
        } else {
            Text(detail, style = Scenic.Caption.copy(color = Color.White.copy(alpha = 0.62f)), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.weight(1f))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Preview only", style = Scenic.Caption.copy(color = Color.White.copy(alpha = 0.58f)))
                DashboardRoundButton(Icons.Rounded.Link, "Connect Home Assistant", onConnect)
            }
        }
    }
}

@Composable
private fun CompactEntityRow(entity: HomeAssistantEntity, onToggle: (String) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(entity.name, modifier = Modifier.weight(1f), style = Scenic.Caption.copy(fontSize = 10.sp, color = Color.White), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(entity.detail ?: entity.state, style = Scenic.Caption.copy(fontSize = 9.sp, color = Color.White.copy(alpha = 0.65f)), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (entity.canToggle) DashboardRoundButton(Icons.Rounded.PowerSettingsNew, "Toggle ${entity.name}") { onToggle(entity.entityId) }
    }
}

@Composable
private fun MusicPanel(media: MediaState, modifier: Modifier = Modifier) {
    val nowPlaying = (media as? MediaState.Active)?.nowPlaying
    DashboardPanel(modifier) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = DashboardGold, modifier = Modifier.size(20.dp))
            Column(Modifier.weight(1f)) {
                Text("Now Playing", style = Scenic.Title.copy(fontSize = 16.sp, color = Color.White))
                Text(nowPlaying?.platform ?: "No active player", style = Scenic.Caption.copy(color = Color.White.copy(alpha = 0.6f)), maxLines = 1)
            }
        }
        Spacer(Modifier.weight(1f))
        Text(nowPlaying?.title ?: "Connect a smart speaker", style = Scenic.Body.copy(fontSize = 13.sp, color = Color.White), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(nowPlaying?.artist ?: "Google Home preview", style = Scenic.Caption.copy(color = Color.White.copy(alpha = 0.62f)), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(8.dp))
        Text(if (nowPlaying?.isPlaying == true) "PLAYING" else "PREVIEW", style = Scenic.Caption.copy(fontSize = 10.sp, color = DashboardGold, fontWeight = FontWeight.Bold))
    }
}

@Composable
private fun EnergyPanel(modifier: Modifier = Modifier) {
    DashboardPanel(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Energy consumption", style = Scenic.Title.copy(fontSize = 17.sp, color = Color.White))
                Text("Preview data", style = Scenic.Caption.copy(color = Color.White.copy(alpha = 0.58f)))
            }
            Text("11.2 kWh", style = Scenic.Body.copy(fontSize = 13.sp, color = DashboardGold, fontWeight = FontWeight.Bold))
        }
        Spacer(Modifier.height(4.dp))
        Canvas(Modifier.fillMaxWidth().weight(1f)) {
            val values = listOf(0.38f, 0.48f, 0.34f, 0.58f, 0.5f, 0.72f, 0.61f, 0.43f, 0.56f, 0.35f, 0.64f, 0.76f, 0.45f, 0.6f, 0.37f, 0.52f, 0.7f, 0.48f, 0.62f, 0.4f)
            val line = Path()
            values.forEachIndexed { index, value ->
                val point = Offset(size.width * index / (values.lastIndex), size.height * (1f - value))
                if (index == 0) line.moveTo(point.x, point.y) else line.lineTo(point.x, point.y)
            }
            val area = Path().apply {
                addPath(line)
                lineTo(size.width, size.height)
                lineTo(0f, size.height)
                close()
            }
            drawPath(area, Brush.verticalGradient(listOf(DashboardGold.copy(alpha = 0.42f), DashboardGold.copy(alpha = 0.01f))))
            drawPath(line, DashboardGold, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("06:00", style = Scenic.Caption.copy(fontSize = 10.sp, color = Color.White.copy(alpha = 0.55f)))
            Text("12:00", style = Scenic.Caption.copy(fontSize = 10.sp, color = Color.White.copy(alpha = 0.55f)))
            Text("18:00", style = Scenic.Caption.copy(fontSize = 10.sp, color = Color.White.copy(alpha = 0.55f)))
        }
    }
}

@Composable
private fun DashboardPanel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    GlassSurface(
        shape = RoundedCornerShape(20.dp),
        modifier = modifier,
        elevation = 14.dp,
        tintBoost = 0.12f,
        background = Color.White.copy(alpha = 0.13f),
        borderAlpha = 0.3f,
        strongBlur = true,
        shadowAlpha = 0.3f,
    ) {
        Column(Modifier.fillMaxSize().padding(16.dp), content = content)
    }
}

@Composable
private fun DashboardActionButton(text: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Row(
        Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(if (focused) Color.White.copy(alpha = 0.92f) else DashboardGold.copy(alpha = 0.96f))
            .tvClickable(interaction, onClick = onClick)
            .padding(horizontal = 15.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(icon, contentDescription = null, tint = Color(0xFF1E1E1E), modifier = Modifier.size(18.dp))
        Text(text, style = Scenic.Label.copy(fontSize = 13.sp, color = Color(0xFF1E1E1E), fontWeight = FontWeight.Bold), maxLines = 1)
    }
}

@Composable
private fun DashboardRoundButton(icon: androidx.compose.ui.graphics.vector.ImageVector, description: String, onClick: () -> Unit) {
    val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Box(
        Modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(if (focused) Color.White else Color.White.copy(alpha = 0.16f))
            .tvClickable(interaction, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = description, tint = if (focused) Color(0xFF222222) else Color.White, modifier = Modifier.size(18.dp))
    }
}