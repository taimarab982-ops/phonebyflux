package io.github.flux.phonebyflux.client

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.mojang.authlib.GameProfile
import com.mojang.serialization.JsonOps
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphics
import net.minecraft.client.gui.screens.inventory.InventoryScreen
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.RemotePlayer
import net.minecraft.client.resources.DefaultPlayerSkin
import net.minecraft.core.RegistryAccess
import net.minecraft.resources.RegistryOps
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.Pose
import net.minecraft.world.entity.player.PlayerSkin
import net.minecraft.world.item.ItemStack
import org.slf4j.LoggerFactory
import java.util.UUID

object PhoneSelfieRenderer {
	private val logger = LoggerFactory.getLogger("phonebyflux/selfie")
	private val armorSlots = listOf(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)
	private var remotePlayer: RelayRemotePlayer? = null
	private var remoteLevel: ClientLevel? = null
	private var remoteUuid: UUID? = null
	private var lastMainHand = ""
	private var lastOffHand = ""
	private var lastArmor = ""
	private var lastPoseTimestamp = Long.MIN_VALUE
	private var usingHand: InteractionHand? = null
	private var previousSwing = 0f

	fun renderRemote(
		graphics: GuiGraphics,
		pose: JsonObject?,
		left: Int,
		top: Int,
		right: Int,
		bottom: Int,
		scale: Int
	): Boolean {
		val avatar = updateRemotePlayer(pose) ?: return false
		graphics.enableScissor(left, top, right, bottom)
		try {
			InventoryScreen.renderEntityInInventoryFollowsMouse(
				graphics,
				left,
				top,
				right,
				bottom,
				scale,
				0.0f,
				(left + right) / 2.0f,
				(top + bottom) / 2.0f,
				avatar
			)
		} finally {
			graphics.disableScissor()
		}
		return true
	}

	fun renderLocal(
		graphics: GuiGraphics,
		left: Int,
		top: Int,
		right: Int,
		bottom: Int,
		scale: Int
	): Boolean {
		val player = Minecraft.getInstance().player ?: return false
		graphics.enableScissor(left, top, right, bottom)
		try {
			InventoryScreen.renderEntityInInventoryFollowsMouse(
				graphics,
				left,
				top,
				right,
				bottom,
				scale,
				0.0f,
				(left + right) / 2.0f,
				(top + bottom) / 2.0f,
				player
			)
		} finally {
			graphics.disableScissor()
		}
		return true
	}

	fun clearRemotePlayer() {
		remotePlayer = null
		remoteLevel = null
		remoteUuid = null
		lastMainHand = ""
		lastOffHand = ""
		lastArmor = ""
		lastPoseTimestamp = Long.MIN_VALUE
		usingHand = null
		previousSwing = 0f
	}

	private fun updateRemotePlayer(pose: JsonObject?): RelayRemotePlayer? {
		val minecraft = Minecraft.getInstance()
		val level = minecraft.level ?: return null
		pose ?: return null
		val uuid = pose.get("uuid")?.asString?.let {
			try {
				UUID.fromString(it)
			} catch (exception: IllegalArgumentException) {
				logger.warn("Ignoring invalid remote player UUID {}", it)
				return null
			}
		} ?: return null
		val name = pose.get("name")?.asString?.take(16).orEmpty().ifBlank { "Friend" }
		if (remotePlayer == null || remoteUuid != uuid || remoteLevel !== level) {
			val profile = GameProfile(uuid, name)
			val avatar = RelayRemotePlayer(level, profile)
			avatar.setPos(0.0, 0.0, 0.0)
			remotePlayer = avatar
			remoteUuid = uuid
			remoteLevel = level
			lastMainHand = ""
			lastOffHand = ""
			lastArmor = ""
			lastPoseTimestamp = Long.MIN_VALUE
			usingHand = null
			previousSwing = 0f
			minecraft.skinManager.get(profile).whenComplete { skin, error ->
				if (error != null) {
					logger.warn("Could not load the skin for remote player {}", name, error)
				} else {
					skin.ifPresent(avatar::setLoadedSkin)
				}
			}
		}

		val avatar = remotePlayer ?: return null
		val yaw = pose.number("yaw")
		val headYaw = pose.number("headYaw", yaw)
		val bodyYaw = pose.number("bodyYaw", yaw)
		val pitch = pose.number("pitch")
		avatar.setYRot(bodyYaw)
		avatar.setYHeadRot(headYaw)
		avatar.setYBodyRot(bodyYaw)
		avatar.setXRot(pitch)
		val sneaking = pose.boolean("sneaking")
		val walking = pose.boolean("walking")
		val running = pose.boolean("running")
		val jumping = pose.boolean("jumping")
		avatar.setSprinting(running)
		avatar.setShiftKeyDown(sneaking)
		val renderedPose = pose.get("pose")?.asString
			?.let { name -> Pose.values().firstOrNull { it.name == name } }
			?: if (sneaking) Pose.CROUCHING else Pose.STANDING
		avatar.setPose(renderedPose)
		avatar.setOnGround(pose.boolean("onGround", !jumping))
		avatar.setDeltaMovement(
			pose.number("velocityX").toDouble(),
			pose.number("velocityY", if (jumping) 0.25f else 0.0f).toDouble(),
			pose.number("velocityZ").toDouble()
		)
		val timestamp = pose.get("timestamp")?.takeUnless(JsonElement::isJsonNull)?.asLong ?: 0L
		if (timestamp != lastPoseTimestamp) {
			val walkSpeed = pose.number("walkSpeed", if (walking) if (running) 1.0f else 0.62f else 0.0f)
				.coerceIn(0.0f, 1.0f)
			avatar.walkAnimation.update(walkSpeed, 1.0f, 1.0f)
			lastPoseTimestamp = timestamp
		}
		val isUsingItem = pose.boolean("usingItem")
		val requestedHand = pose.get("usedHand")?.asString?.let { name ->
			InteractionHand.entries.firstOrNull { it.name == name }
		}
		val nextUsingHand = requestedHand.takeIf { isUsingItem } ?: usingHand.takeIf { isUsingItem }
		if (nextUsingHand != usingHand) {
			avatar.stopUsingItem()
			nextUsingHand?.let(avatar::startUsingItem)
			usingHand = nextUsingHand
		} else if (!isUsingItem && usingHand != null) {
			avatar.stopUsingItem()
			usingHand = null
		}
		val armSwing = pose.number("armSwing").coerceIn(0.0f, 1.0f)
		if (armSwing > 0.08f && previousSwing <= 0.08f) {
			val swingHand = pose.get("swingHand")?.asString?.let { name ->
				InteractionHand.entries.firstOrNull { it.name == name }
			} ?: InteractionHand.MAIN_HAND
			avatar.swing(swingHand)
		}
		avatar.swinging = pose.boolean("swinging")
		avatar.swingingArm = pose.get("swingHand")?.asString?.let { name ->
			InteractionHand.entries.firstOrNull { it.name == name }
		} ?: InteractionHand.MAIN_HAND
		avatar.attackAnim = armSwing
		previousSwing = armSwing

		val mainHand = pose.getAsJsonObject("mainHand")
		val offHand = pose.getAsJsonObject("offHand")
		val mainHandData = mainHand?.toString().orEmpty()
		val offHandData = offHand?.toString().orEmpty()
		if (mainHandData != lastMainHand) {
			avatar.setItemSlot(EquipmentSlot.MAINHAND, decodeItem(mainHand, level.registryAccess()))
			lastMainHand = mainHandData
		}
		if (offHandData != lastOffHand) {
			avatar.setItemSlot(EquipmentSlot.OFFHAND, decodeItem(offHand, level.registryAccess()))
			lastOffHand = offHandData
		}
		val armor = pose.getAsJsonArray("armor")
		val armorData = armor?.toString().orEmpty()
		if (armorData != lastArmor) {
			armorSlots.forEachIndexed { index, slot ->
				val encodedItem = armor?.takeIf { it.size() > index }?.get(index)?.takeIf { it.isJsonObject }?.asJsonObject
				avatar.setItemSlot(slot, decodeItem(encodedItem, level.registryAccess()))
			}
			lastArmor = armorData
		}
		return avatar
	}

	private fun decodeItem(payload: JsonObject?, registryAccess: RegistryAccess): ItemStack {
		val stackData = payload?.get("stack")?.takeUnless(JsonElement::isJsonNull) ?: return ItemStack.EMPTY
		return ItemStack.CODEC
			.parse(RegistryOps.create(JsonOps.INSTANCE, registryAccess), stackData)
			.resultOrPartial { message -> logger.warn("Could not decode remote held item: {}", message) }
			.orElse(ItemStack.EMPTY)
	}

	private fun JsonObject.number(name: String, default: Float = 0.0f): Float =
		get(name)?.takeUnless(JsonElement::isJsonNull)?.asFloat ?: default

	private fun JsonObject.boolean(name: String, default: Boolean = false): Boolean =
		get(name)?.takeUnless(JsonElement::isJsonNull)?.asBoolean ?: default

	private class RelayRemotePlayer(level: ClientLevel, profile: GameProfile) : RemotePlayer(level, profile) {
		@Volatile
		private var loadedSkin: PlayerSkin = DefaultPlayerSkin.get(profile)

		override fun getSkin(): PlayerSkin = loadedSkin

		fun setLoadedSkin(skin: PlayerSkin) {
			loadedSkin = skin
		}
	}
}
