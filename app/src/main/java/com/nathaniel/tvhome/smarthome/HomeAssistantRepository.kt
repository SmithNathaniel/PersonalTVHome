package com.nathaniel.tvhome.smarthome

import android.content.Context
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class HomeAssistantStatus { NotConfigured, Connecting, Connected, Error }

data class HomeAssistantEntity(
    val entityId: String,
    val name: String,
    val domain: String,
    val state: String,
    val detail: String?,
    val canToggle: Boolean,
    val targetTemperature: Double? = null,
    val currentTemperature: Double? = null,
    val temperatureUnit: String = "°C",
)

data class HomeAssistantState(
    val status: HomeAssistantStatus = HomeAssistantStatus.NotConfigured,
    val baseUrl: String? = null,
    val entities: List<HomeAssistantEntity> = emptyList(),
    val message: String? = null,
)

class HomeAssistantRepository(context: Context, private val scope: CoroutineScope) {
    private val credentialStore = HomeAssistantCredentialStore(context.applicationContext)
    private val client = OkHttpClient.Builder()
        .pingInterval(30, TimeUnit.SECONDS)
        .build()
    private val mutableState = MutableStateFlow(HomeAssistantState())
    private var socket: WebSocket? = null
    private var nextMessageId = 1
    private val entities = linkedMapOf<String, HomeAssistantEntity>()

    val state: StateFlow<HomeAssistantState> = mutableState.asStateFlow()

    init {
        val saved = runCatching { credentialStore.read() }.getOrNull()
        if (saved != null) openSocket(saved.baseUrl, saved.token)
    }

    fun connect(baseUrlInput: String, tokenInput: String) {
        val parsed = baseUrlInput.trim().trimEnd('/').toHttpUrlOrNull()
        if (parsed == null || parsed.scheme != "https" || parsed.host.isBlank()) {
            mutableState.update {
                it.copy(status = HomeAssistantStatus.Error, message = "Enter a valid HTTPS Home Assistant URL")
            }
            return
        }
        val token = tokenInput.trim()
        if (token.isEmpty()) {
            mutableState.update {
                it.copy(status = HomeAssistantStatus.Error, message = "Enter a Home Assistant long-lived access token")
            }
            return
        }
        val baseUrl = parsed.newBuilder().encodedPath("/").query(null).build().toString().trimEnd('/')
        runCatching { credentialStore.write(baseUrl, token) }.onFailure { error ->
            mutableState.update {
                it.copy(status = HomeAssistantStatus.Error, message = error.message ?: "Could not securely save the token")
            }
            return
        }
        openSocket(baseUrl, token)
    }

    fun reconnectSaved() {
        val saved = runCatching { credentialStore.read() }.getOrNull()
        if (saved == null) {
            mutableState.update {
                it.copy(status = HomeAssistantStatus.Error, message = "No saved Home Assistant token; enter it again")
            }
            return
        }
        openSocket(saved.baseUrl, saved.token)
    }

    private fun openSocket(baseUrl: String, token: String) {
        socket?.close(1000, "Reconnect")
        synchronized(entities) { entities.clear() }
        synchronized(this) { nextMessageId = 1 }
        mutableState.value = HomeAssistantState(
            status = HomeAssistantStatus.Connecting,
            baseUrl = baseUrl,
            message = "Connecting to Home Assistant",
        )
        val base = baseUrl.toHttpUrlOrNull() ?: return fail("Invalid Home Assistant URL")
        val webSocketUrl = base.newBuilder().encodedPath("/api/websocket").query(null).build()
        socket = client.newWebSocket(Request.Builder().url(webSocketUrl).build(), listener(token, baseUrl))
    }

    fun disconnect() {
        socket?.close(1000, "User disconnected")
        socket = null
        synchronized(entities) { entities.clear() }
        runCatching { credentialStore.clear() }
        mutableState.value = HomeAssistantState(message = "Home Assistant disconnected")
    }

    fun toggle(entityId: String) {
        val entity = synchronized(entities) { entities[entityId] } ?: return
        if (!entity.canToggle) return
        sendService("homeassistant", "toggle", JSONObject().put("entity_id", entityId))
    }

    fun adjustClimate(entityId: String, delta: Double) {
        val entity = synchronized(entities) { entities[entityId] } ?: return
        if (entity.domain != "climate") return
        val target = entity.targetTemperature ?: return
        val nextTarget = (target + delta).coerceIn(5.0, 35.0)
        sendService("climate", "set_temperature", JSONObject().put("entity_id", entityId).put("temperature", nextTarget))
    }

    private fun sendService(domain: String, service: String, serviceData: JSONObject) {
        val command = JSONObject()
            .put("id", nextId())
            .put("type", "call_service")
            .put("domain", domain)
            .put("service", service)
            .put("service_data", serviceData)
        socket?.send(command.toString())
    }

    private fun listener(token: String, baseUrl: String) = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) = Unit

        override fun onMessage(webSocket: WebSocket, text: String) {
            runCatching {
                val message = JSONObject(text)
                when (message.optString("type")) {
                    "auth_required" -> webSocket.send(JSONObject().put("type", "auth").put("access_token", token).toString())
                    "auth_ok" -> {
                        mutableState.update { it.copy(status = HomeAssistantStatus.Connected, baseUrl = baseUrl, message = null) }
                        webSocket.send(JSONObject().put("id", nextId()).put("type", "subscribe_events").put("event_type", "state_changed").toString())
                        webSocket.send(JSONObject().put("id", INITIAL_STATES_ID).put("type", "get_states").toString())
                    }
                    "auth_invalid" -> fail("Home Assistant rejected the token")
                    "result" -> if (message.optInt("id") == INITIAL_STATES_ID && message.optBoolean("success")) {
                        readInitialStates(message.optJSONArray("result"))
                    }
                    "event" -> {
                        val data = message.optJSONObject("event")?.optJSONObject("data")
                        val state = data?.optJSONObject("new_state")
                        if (state != null) updateEntity(state)
                        else data?.optString("entity_id")?.takeIf { it.isNotBlank() }?.let(::removeEntity)
                    }
                }
            }.onFailure { error -> fail(error.message ?: "Could not read Home Assistant response") }
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) = Unit

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            fail(t.message ?: "Could not connect to Home Assistant")
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            if (mutableState.value.status == HomeAssistantStatus.Connected) {
                mutableState.update { it.copy(status = HomeAssistantStatus.Error, message = "Home Assistant disconnected: $reason") }
            }
        }
    }

    private fun readInitialStates(states: JSONArray?) {
        if (states == null) return
        synchronized(entities) {
            entities.clear()
            for (index in 0 until states.length()) {
                states.optJSONObject(index)?.let { state -> parseEntity(state)?.let { entities[it.entityId] = it } }
            }
        }
        publishEntities()
    }

    private fun updateEntity(state: JSONObject) {
        val entity = parseEntity(state) ?: return
        synchronized(entities) { entities[entity.entityId] = entity }
        publishEntities()
    }

    private fun removeEntity(entityId: String) {
        synchronized(entities) { entities.remove(entityId) }
        publishEntities()
    }

    private fun parseEntity(state: JSONObject): HomeAssistantEntity? {
        val entityId = state.optString("entity_id").takeIf { it.contains('.') } ?: return null
        val domain = entityId.substringBefore('.')
        val attributes = state.optJSONObject("attributes") ?: JSONObject()
        val value = state.optString("state", "unknown")
        val targetTemperature = attributes.opt("temperature")?.toString()?.toDoubleOrNull()
        val currentTemperature = attributes.opt("current_temperature")?.toString()?.toDoubleOrNull()
        val temperatureUnit = attributes.optString("temperature_unit").ifBlank { "°C" }
        val detail = when (domain) {
            "climate" -> when {
                currentTemperature != null && targetTemperature != null -> "Current $currentTemperature$temperatureUnit · Target $targetTemperature$temperatureUnit"
                currentTemperature != null -> "Current $currentTemperature$temperatureUnit"
                targetTemperature != null -> "Target $targetTemperature$temperatureUnit"
                else -> value.replaceFirstChar { it.uppercase() }
            }
            "sensor" -> attributes.opt("unit_of_measurement")?.let { "$value $it" } ?: value
            else -> value.replaceFirstChar { it.uppercase() }
        }
        val canToggle = domain in TOGGLE_DOMAINS && value in setOf("on", "off")
        return HomeAssistantEntity(
            entityId = entityId,
            name = attributes.optString("friendly_name").ifBlank { entityId },
            domain = domain,
            state = value,
            detail = detail,
            canToggle = canToggle,
            targetTemperature = targetTemperature,
            currentTemperature = currentTemperature,
            temperatureUnit = temperatureUnit,
        )
    }

    private fun publishEntities() {
        val snapshot = synchronized(entities) { entities.values.toList() }
        mutableState.update { it.copy(entities = snapshot, status = HomeAssistantStatus.Connected, message = null) }
    }

    private fun fail(message: String) {
        mutableState.update { it.copy(status = HomeAssistantStatus.Error, message = message) }
    }

    private fun nextId() = synchronized(this) { nextMessageId++ }

    private fun String.toHttpUrlOrNull(): HttpUrl? = runCatching { toHttpUrl() }.getOrNull()

    private companion object {
        const val INITIAL_STATES_ID = 2
        val TOGGLE_DOMAINS = setOf("light", "switch", "fan", "input_boolean", "automation", "script")
    }
}