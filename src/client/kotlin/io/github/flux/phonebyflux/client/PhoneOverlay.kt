package io.github.flux.phonebyflux.client

import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphics
import net.minecraft.resources.Identifier
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

object PhoneOverlay {
	@Volatile
	var raised = false

	@Volatile
	var raiseProgress = 0f
		private set
	private val clockFormat = DateTimeFormatter.ofPattern("HH:mm")

	fun register() {
		HudElementRegistry.attachElementAfter(
			VanillaHudElements.HOTBAR,
			Identifier.fromNamespaceAndPath("phonebyflux", "phone_overlay"),
			HudElement { context, _ -> render(context) }
		)
	}

	private fun render(graphics: GuiGraphics) {
		val minecraft = Minecraft.getInstance()
		if (minecraft.screen == null) {
			raiseProgress = (raiseProgress + if (raised) 0.12f else -0.12f).coerceIn(0f, 1f)
		}
		if (minecraft.options.hideGui || minecraft.player == null || minecraft.screen != null || raiseProgress <= 0f) return
		val alpha = (raiseProgress * 255).roundToInt().coerceIn(0, 255)
		val x = (graphics.guiWidth() / 4 - 39).coerceAtLeast(14)
		val y = graphics.guiHeight() - 153 - (raiseProgress * 18).roundToInt()
		renderIncomingCall(graphics, alpha)
		drawPhone(graphics, x, y, alpha)
	}

	private fun renderIncomingCall(graphics: GuiGraphics, alpha: Int) {
		val invite = PhoneRelay.incomingInvite ?: return
		fun color(value: Int) = (value and 0x00FFFFFF) or (alpha shl 24)
		val centerX = graphics.guiWidth() / 2
		val left = centerX - 132
		val right = centerX + 132
		val top = 76
		val bottom = 126
		graphics.fill(left - 2, top - 2, right + 2, bottom + 2, color(0xFFFFFFFF.toInt()))
		graphics.fill(left, top, right, bottom, color(0xFFF7F7F7.toInt()))
		graphics.fill(left + 10, top + 12, left + 46, top + 48, color(0xFF9B0000.toInt()))
		graphics.drawString(Minecraft.getInstance().font, "SF", left + 19, top + 26, color(0xFFFFFFFF.toInt()), false)
		graphics.drawString(Minecraft.getInstance().font, invite.from.take(18), left + 54, top + 14, color(0xFF111111.toInt()), false)
		graphics.drawString(
			Minecraft.getInstance().font,
			"FaceTime ${if (invite.video) "Video" else "Voice"}",
			left + 54,
			top + 31,
			color(0xFF777777.toInt()),
			false
		)
		graphics.fill(right - 86, top + 10, right - 48, bottom - 10, color(0xFFFF453A.toInt()))
		graphics.fill(right - 40, top + 10, right - 2, bottom - 10, color(0xFF34C759.toInt()))
		graphics.drawString(Minecraft.getInstance().font, "END", right - 78, top + 20, color(0xFFFFFFFF.toInt()), false)
		graphics.drawString(Minecraft.getInstance().font, "ANS", right - 32, top + 20, color(0xFFFFFFFF.toInt()), false)
	}

	private fun drawPhone(graphics: GuiGraphics, x: Int, y: Int, alpha: Int) {
		fun color(value: Int) = (value and 0x00FFFFFF) or (alpha shl 24)
		graphics.fill(x - 6, y - 4, x + 84, y + 150, color(0xFF9B0000.toInt()))
		graphics.fill(x - 2, y, x + 80, y + 146, color(0xFF050505.toInt()))
		graphics.fill(x + 2, y + 4, x + 76, y + 142, color(0xFF111827.toInt()))
		val index = when {
			PhoneRelay.incomingInvite != null -> 8
			PhoneRelay.activeCallId != null && PhoneRelay.activeVideoCall -> 6
			PhoneRelay.activeCallId != null -> 5
			else -> 0
		}
		graphics.blit(
			Identifier.fromNamespaceAndPath("phonebyflux", "textures/reference/reference_$index.png"),
			x + 2,
			y + 4,
			74,
			138,
			0f,
			0f,
			1f,
			1f
		)
		graphics.fill(x + 27, y + 142, x + 51, y + 144, color(0xFFFFFFFF.toInt()))
	}
}
