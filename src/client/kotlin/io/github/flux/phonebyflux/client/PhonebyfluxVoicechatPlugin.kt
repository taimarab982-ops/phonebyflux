package io.github.flux.phonebyflux.client

import de.maxhenkel.voicechat.api.VoicechatApi
import de.maxhenkel.voicechat.api.VoicechatClientApi
import de.maxhenkel.voicechat.api.VoicechatPlugin
import de.maxhenkel.voicechat.api.events.ClientSoundEvent
import de.maxhenkel.voicechat.api.events.EventRegistration
import de.maxhenkel.voicechat.api.events.VoicechatDisableEvent
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.client.Minecraft
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

class PhonebyfluxVoicechatPlugin : VoicechatPlugin {
	override fun getPluginId() = "phonebyflux"

	override fun initialize(api: VoicechatApi) {
		clientApi.set(api as? VoicechatClientApi)
		isAvailable = api is VoicechatClientApi && !api.isDisabled()
	}

	override fun registerEvents(registration: EventRegistration) {
		registration.registerEvent(VoicechatDisableEvent::class.java) { event ->
			val disabled = event.isDisabled
			Minecraft.getInstance().execute {
				isAvailable = !disabled
				if (disabled) PhoneRelay.endCall()
			}
		}
		registration.registerEvent(ClientSoundEvent::class.java) { event ->
			val api = clientApi.get()
			if (api != null && !api.isMuted() && !api.isDisabled() && event.rawAudio.size == 960) {
				PhoneRelay.sendAudioFrame(event.rawAudio)
			}
		}
	}

	companion object {
		private val clientApi = AtomicReference<VoicechatClientApi?>()
		private val remoteAudioId = UUID.nameUUIDFromBytes("phonebyflux:call".toByteArray())

		@Volatile
		var isAvailable = FabricLoader.getInstance().isModLoaded("voicechat") ||
			FabricLoader.getInstance().isModLoaded("voicechat_api")
			private set

		private var audioChannel: de.maxhenkel.voicechat.api.audiochannel.ClientStaticAudioChannel? = null

		fun playRemoteAudio(encoded: String) {
			val api = clientApi.get() ?: return
			val bytes = try {
				Base64.getDecoder().decode(encoded)
			} catch (_: IllegalArgumentException) {
				return
			}
			if (bytes.size != 1_920) return
			val samples = ShortArray(bytes.size / 2)
			ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(samples)
			Minecraft.getInstance().execute {
				if (PhoneRelay.activeCallId == null || !isAvailable) return@execute
				val channel = audioChannel ?: api.createStaticAudioChannel(remoteAudioId).also {
					audioChannel = it
				}
				channel.play(samples)
			}
		}

		fun endRemoteAudio() {
			Minecraft.getInstance().execute {
				audioChannel?.play(shortArrayOf())
				audioChannel = null
			}
		}
	}
}
