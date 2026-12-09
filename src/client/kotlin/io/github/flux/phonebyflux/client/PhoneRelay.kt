package io.github.flux.phonebyflux.client

import com.google.gson.JsonObject
import com.google.gson.JsonNull
import com.google.gson.JsonParser
import com.mojang.serialization.JsonOps
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.resources.RegistryOps
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.item.ItemStack
import org.slf4j.LoggerFactory
import java.net.URI
import java.net.http.HttpClient
import java.net.http.WebSocket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import java.util.Base64
import java.util.UUID
import java.util.concurrent.CompletionException
import java.util.concurrent.CompletionStage

object PhoneRelay {
	private val logger = LoggerFactory.getLogger("phonebyflux/relay")
	private val configPath: Path = FabricLoader.getInstance().configDir.resolve("phonebyflux.json")
	private val friendsById = linkedMapOf<String, PhoneFriend>()
	private val messageLog = mutableListOf<PhoneMessage>()
	private val httpClient = HttpClient.newBuilder().connectTimeout(java.time.Duration.ofSeconds(8)).build()
	private var webSocket: WebSocket? = null
	private var textBuffer = StringBuilder()
	private var lastPoseSentAt = 0L
	private var lastPresenceSentAt = 0L

	@Volatile
	var relayUrl: String = ""
		private set

	@Volatile
	var authToken: String = ""
		private set

	@Volatile
	var connectionState: String = "Not connected"
		private set

	@Volatile
	var activeCallId: String? = null
		private set

	@Volatile
	var activeFriend: String? = null
		private set

	@Volatile
	var activeVideoCall: Boolean = false
		private set

	@Volatile
	var muted: Boolean = false
		private set

	@Volatile
	var remotePose: JsonObject? = null
		private set

	@Volatile
	var callStartedAtMillis: Long = 0L
		private set

	@Volatile
	var incomingInvite: PhoneCallInvite? = null
		private set

	val friends: List<PhoneFriend>
		get() = friendsById.values.toList()

	val messages: List<PhoneMessage>
		get() = messageLog.toList()

	init {
		loadConfig()
	}

	fun connect(url: String = relayUrl) {
		if (authToken.isBlank()) {
			setConnectionState("Set a relay access token in Settings")
			return
		}
		val uri = try {
			URI(url.trim())
		} catch (exception: Exception) {
			setConnectionState("Invalid relay URL")
			logger.warn("Could not parse relay URL", exception)
			return
		}
		val secure = uri.scheme?.equals("wss", ignoreCase = true) == true
		val localDevelopmentEndpoint = uri.scheme?.equals("ws", ignoreCase = true) == true &&
			(uri.host?.equals("localhost", ignoreCase = true) == true || uri.host == "127.0.0.1" || uri.host == "::1")
		if (uri.host.isNullOrBlank() || uri.userInfo != null || uri.fragment != null || (!secure && !localDevelopmentEndpoint)) {
			setConnectionState("Use wss:// (ws:// is allowed only for localhost)")
			return
		}
		relayUrl = uri.toString()
		saveConfig()
		disconnect()
		setConnectionState("Connecting…")
		httpClient.newWebSocketBuilder()
			.header("Authorization", "Bearer $authToken")
			.connectTimeout(java.time.Duration.ofSeconds(10))
			.buildAsync(uri, RelayListener())
			.whenComplete { socket, error ->
				if (error != null) {
					logger.warn("Relay connection failed", unwrap(error))
					setConnectionState("Connection failed")
				} else {
					webSocket = socket
				}
			}
	}

	fun disconnect() {
		val current = webSocket
		webSocket = null
		if (current != null) current.sendClose(WebSocket.NORMAL_CLOSURE, "Phone disconnected")
		if (activeCallId != null) endCall()
		setConnectionState("Not connected")
	}

	fun addFriend(rawId: String) {
		val id = rawId.trim()
		if (id.isEmpty()) return
		val key = id.lowercase()
		if (key !in friendsById) {
			friendsById[key] = PhoneFriend(key, id, false, "Offline")
			saveConfig()
		}
		send(JsonObject().apply {
			addProperty("type", "friend_add")
			addProperty("friend", id)
		})
	}

	fun sendMessage(friend: String, text: String) {
		val message = text.trim()
		if (friend.isBlank() || message.isBlank()) return
		send(JsonObject().apply {
			addProperty("type", "message")
			addProperty("to", friend)
			addProperty("text", message)
		})
		messageLog += PhoneMessage(friend, message, true)
	}

	fun beginCall(friend: String, video: Boolean): String? {
		if (!PhonebyfluxVoicechatPlugin.isAvailable) return "Install and enable Simple Voice Chat to place calls."
		if (webSocket == null || connectionState != "Connected") return "Connect to a relay in Settings before calling."
		if (friend.isBlank()) return "Add a friend before starting a call."
		if (activeCallId != null) endCall()
		activeFriend = friend
		activeVideoCall = video
		activeCallId = UUID.randomUUID().toString()
		callStartedAtMillis = System.currentTimeMillis()
		remotePose = null
		PhoneSelfieRenderer.clearRemotePlayer()
		muted = false
		send(JsonObject().apply {
			addProperty("type", "call_start")
			addProperty("callId", activeCallId)
			addProperty("to", friend)
			addProperty("mode", if (video) "video" else "voice")
			addProperty("audioFormat", "pcm_s16le_48000_mono")
		})
		return null
	}

	fun acceptIncomingCall() {
		val invite = incomingInvite ?: return
		if (!PhonebyfluxVoicechatPlugin.isAvailable) return
		incomingInvite = null
		activeCallId = invite.callId
		activeFriend = invite.from
		activeVideoCall = invite.video
		callStartedAtMillis = System.currentTimeMillis()
		muted = false
		remotePose = null
		PhoneSelfieRenderer.clearRemotePlayer()
		send(JsonObject().apply {
			addProperty("type", "call_response")
			addProperty("callId", invite.callId)
			addProperty("accept", true)
		})
		if (invite.video) sendLocalPoseFrame(Minecraft.getInstance().level)
	}

	fun declineIncomingCall() {
		val invite = incomingInvite ?: return
		send(JsonObject().apply {
			addProperty("type", "call_response")
			addProperty("callId", invite.callId)
			addProperty("accept", false)
		})
		incomingInvite = null
	}

	fun endCall() {
		val callId = activeCallId
		if (callId != null) {
			send(JsonObject().apply {
				addProperty("type", "call_end")
				addProperty("callId", callId)
				addProperty("to", activeFriend)
			})
		}
		activeCallId = null
		activeFriend = null
		activeVideoCall = false
		muted = false
		callStartedAtMillis = 0L
		remotePose = null
		PhonebyfluxVoicechatPlugin.endRemoteAudio()
		PhoneSelfieRenderer.clearRemotePlayer()
	}

	fun toggleMute() {
		muted = !muted
		send(JsonObject().apply {
			addProperty("type", "call_mute")
			addProperty("callId", activeCallId)
			addProperty("muted", muted)
		})
	}

	fun onClientTick(level: ClientLevel?) {
		val now = System.nanoTime()
		if (now - lastPresenceSentAt >= 5_000_000_000L) {
			lastPresenceSentAt = now
			val currentServer = Minecraft.getInstance().currentServer
			val displayName = currentServer?.name?.trim().orEmpty()
			send(JsonObject().apply {
				addProperty("type", "presence")
				addProperty("server", displayName.ifBlank { "Singleplayer" })
			})
		}
		if (activeCallId == null || !activeVideoCall || level == null) return
		if (now - lastPoseSentAt < 33_333_333L) return
		lastPoseSentAt = now
		sendLocalPoseFrame(level)
	}

	fun sendLocalPoseFrame(level: ClientLevel?) {
		if (activeCallId == null || !activeVideoCall || level == null) return
		val player = Minecraft.getInstance().player ?: return
		send(JsonObject().apply {
			addProperty("type", "call_pose")
			addProperty("callId", activeCallId)
			addProperty("uuid", player.uuid.toString())
			addProperty("name", player.name.string)
			addProperty("yaw", player.yRot)
			addProperty("pitch", player.xRot)
			addProperty("headYaw", player.yHeadRot)
			addProperty("bodyYaw", player.yBodyRot)
			addProperty("walking", player.deltaMovement.horizontalDistanceSqr() > 0.0004)
			addProperty("walkSpeed", player.walkAnimation.speed())
			addProperty("running", player.isSprinting)
			addProperty("jumping", !player.onGround() && player.deltaMovement.y > 0.08)
			addProperty("sneaking", player.isShiftKeyDown)
			addProperty("onGround", player.onGround())
			addProperty("velocityX", player.deltaMovement.x)
			addProperty("velocityY", player.deltaMovement.y)
			addProperty("velocityZ", player.deltaMovement.z)
			addProperty("pose", player.pose.name)
			addProperty("usingItem", player.isUsingItem)
			addProperty("usedHand", player.usedItemHand.name)
			addProperty("swinging", player.swinging)
			addProperty("swingHand", player.swingingArm.name)
			addProperty("armSwing", player.attackAnim)
			addProperty("selectedSlot", player.inventory.selectedSlot)
			add("mainHand", itemPayload(player.mainHandItem, player.registryAccess()))
			add("offHand", itemPayload(player.offhandItem, player.registryAccess()))
			add("armor", com.google.gson.JsonArray().apply {
				listOf(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)
					.forEach { add(itemPayload(player.getItemBySlot(it), player.registryAccess())) }
			})
			addProperty("timestamp", System.currentTimeMillis())
		})
	}

	fun sendAudioFrame(samples: ShortArray) {
		if (activeCallId == null || muted || samples.isEmpty()) return
		val bytes = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
		samples.forEach(bytes::putShort)
		send(JsonObject().apply {
			addProperty("type", "call_audio")
			addProperty("callId", activeCallId)
			addProperty("format", "pcm_s16le_48000_mono")
			addProperty("data", Base64.getEncoder().encodeToString(bytes.array()))
		})
	}

	fun storeRelayUrl(value: String) {
		relayUrl = value.trim()
		saveConfig()
	}

	fun storeAuthToken(value: String) {
		authToken = value.trim()
		saveConfig()
	}

	private fun itemPayload(stack: ItemStack, registryAccess: net.minecraft.core.RegistryAccess): JsonObject {
		val encodedStack = ItemStack.CODEC
			.encodeStart(RegistryOps.create(JsonOps.INSTANCE, registryAccess), stack)
			.resultOrPartial { message -> logger.warn("Could not encode local held item: {}", message) }
			.orElse(JsonNull.INSTANCE)
		return JsonObject().apply {
			add("stack", encodedStack)
			addProperty("item", stack.item.toString())
			addProperty("count", stack.count)
		}
	}

	private fun send(message: JsonObject) {
		val socket = webSocket ?: return
		socket.sendText(message.toString(), true).exceptionally { error ->
			logger.warn("Could not send relay message", unwrap(error))
			setConnectionState("Connection error")
			null
		}
	}

	private fun handleMessage(raw: String) {
		val message = try {
			JsonParser.parseString(raw).asJsonObject
		} catch (exception: Exception) {
			logger.warn("Ignoring malformed relay message", exception)
			return
		}
		Minecraft.getInstance().execute {
			when (message.get("type")?.asString) {
				"ready" -> {
					setConnectionState("Connected")
					friends.forEach { addFriend(it.displayName) }
				}
				"call_accepted" -> {
					if (message.get("callId")?.asString == activeCallId) {
						sendLocalPoseFrame(Minecraft.getInstance().level)
					}
				}
				"friend_status" -> {
					val id = message.get("friend")?.asString ?: return@execute
					val key = id.lowercase()
					val old = friendsById[key] ?: PhoneFriend(key, id, false, "Offline")
					friendsById[key] = old.copy(
						online = message.get("online")?.asBoolean ?: false,
						server = message.get("server")?.asString ?: "Online"
					)
					saveConfig()
				}
				"message" -> {
					val from = message.get("from")?.asString ?: "Friend"
					val text = message.get("text")?.asString ?: return@execute
					messageLog += PhoneMessage(from, text, false)
				}
				"call_invite" -> {
					val callId = message.get("callId")?.asString ?: return@execute
					val from = message.get("from")?.asString ?: return@execute
					incomingInvite = PhoneCallInvite(
						callId,
						from,
						message.get("mode")?.asString == "video"
					)
				}
				"call_pose" -> if (message.get("callId")?.asString == activeCallId) remotePose = message
				"call_audio" -> {
					if (message.get("callId")?.asString == activeCallId) {
						message.get("data")?.asString?.let(PhonebyfluxVoicechatPlugin::playRemoteAudio)
					}
				}
				"call_end" -> if (message.get("callId")?.asString == activeCallId) endCall()
				"error" -> {
					val reason = message.get("message")?.asString ?: "Relay rejected the request"
					setConnectionState(reason.take(48))
				}
			}
		}
	}

	private fun loadConfig() {
		if (!Files.exists(configPath)) return
		try {
			val config = JsonParser.parseString(Files.readString(configPath)).asJsonObject
			relayUrl = config.get("relayUrl")?.asString.orEmpty()
			authToken = config.get("authToken")?.asString.orEmpty()
			config.getAsJsonArray("friends")?.forEach { element ->
				val displayName = element.asString
				val key = displayName.lowercase()
				friendsById[key] = PhoneFriend(key, displayName, false, "Offline")
			}
		} catch (exception: Exception) {
			logger.warn("Could not load phonebyflux settings from {}", configPath, exception)
		}
	}

	private fun saveConfig() {
		try {
			Files.createDirectories(configPath.parent)
			val config = JsonObject().apply {
				addProperty("relayUrl", relayUrl)
				addProperty("authToken", authToken)
				add("friends", com.google.gson.JsonArray().apply {
					friendsById.values.forEach { add(it.displayName) }
				})
			}
			Files.writeString(configPath, config.toString())
		} catch (exception: Exception) {
			logger.warn("Could not save phonebyflux settings to {}", configPath, exception)
		}
	}

	private fun setConnectionState(value: String) {
		Minecraft.getInstance().execute { connectionState = value }
	}

	private fun unwrap(error: Throwable): Throwable =
		(error as? CompletionException)?.cause ?: error

	private class RelayListener : WebSocket.Listener {
		override fun onOpen(webSocket: WebSocket) {
			PhoneRelay.webSocket = webSocket
			webSocket.request(1)
			webSocket.sendText(
				JsonObject().apply {
					addProperty("type", "hello")
					addProperty("protocol", 1)
					addProperty("playerId", Minecraft.getInstance().user.profileId.toString())
					addProperty("username", Minecraft.getInstance().user.name)
					addProperty("server", Minecraft.getInstance().currentServer?.name ?: "Singleplayer")
				}.toString(),
				true
			)
			setConnectionState("Connected")
		}

		override fun onText(webSocket: WebSocket, data: CharSequence, last: Boolean): CompletionStage<*>? {
			if (textBuffer.length + data.length > 65_536) {
				logger.warn("Relay sent a text frame larger than the 64 KiB limit")
				webSocket.sendClose(1009, "Message too large")
				textBuffer = StringBuilder()
				return null
			}
			textBuffer.append(data)
			if (last) {
				handleMessage(textBuffer.toString())
				textBuffer = StringBuilder()
			}
			webSocket.request(1)
			return null
		}

		override fun onClose(webSocket: WebSocket, statusCode: Int, reason: String): CompletionStage<*>? {
			PhoneRelay.webSocket = null
			setConnectionState("Disconnected")
			return null
		}

		override fun onError(webSocket: WebSocket, error: Throwable) {
			logger.warn("Relay WebSocket error", error)
			PhoneRelay.webSocket = null
			setConnectionState("Connection error")
		}
	}
}

data class PhoneFriend(val id: String, val displayName: String, val online: Boolean, val server: String)
data class PhoneMessage(val sender: String, val text: String, val outgoing: Boolean)
data class PhoneCallInvite(val callId: String, val from: String, val video: Boolean)
