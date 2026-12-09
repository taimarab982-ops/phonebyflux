package io.github.flux.phonebyflux.client

import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphics
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.network.chat.Component
import org.lwjgl.glfw.GLFW
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.ArrayDeque
import java.util.Random

class IosPhoneScreen : Screen(Component.literal("Phone")) {
	private enum class App {
		HOME,
		PHONE,
		MESSAGES,
		FACETIME,
		SNAKE,
		SETTINGS
	}

	private enum class InputTarget {
		NONE,
		FRIEND,
		MESSAGE,
		RELAY,
		TOKEN
	}

	private val phoneWidth = 260
	private val phoneHeight = 440
	private var uiScale = 1f
	private var app = App.HOME
	private var inputTarget = InputTarget.NONE
	private var friendDraft = ""
	private var messageDraft = ""
	private var relayDraft = ""
	private var tokenDraft = ""
	private var selectedFriend = ""
	private var alert = ""
	private var snakeHighScore = 0
	private val snake = ArrayDeque<Pair<Int, Int>>()
	private val random = Random()
	private var snakeDirection = 1 to 0
	private var nextSnakeDirection = 1 to 0
	private var snakeFood = 8 to 5
	private var snakeScore = 0
	private var snakeGameOver = false
	private var lastSnakeStep = 0L

	override fun isPauseScreen() = false

	override fun render(graphics: GuiGraphics, mouseX: Int, mouseY: Int, delta: Float) {
		graphics.fill(0, 0, width, height, 0x70080C18.toInt())

		uiScale = minOf(1f, (width - 24f) / phoneWidth, (height - 24f) / phoneHeight).coerceAtLeast(0.1f)
		graphics.pose().pushMatrix()
		try {
			graphics.pose().translate(width / 2f, height / 2f)
			graphics.pose().scale(uiScale, uiScale)
			graphics.pose().translate(-width / 2f, -height / 2f)

			val x = (width - phoneWidth) / 2
			val y = (height - phoneHeight) / 2
			graphics.fill(x - 4, y - 4, x + phoneWidth + 4, y + phoneHeight + 4, 0xFF9B0000.toInt())
			graphics.fill(x, y, x + phoneWidth, y + phoneHeight, 0xFF050505.toInt())
			graphics.fill(x + 4, y + 4, x + phoneWidth - 4, y + phoneHeight - 4, 0xFF111827.toInt())
			if (PhoneRelay.incomingInvite != null) {
				app = App.PHONE
				drawLiveCallWallpaper(graphics, x, y)
				renderStatusBar(graphics, x, y)
				renderPhone(graphics, x, y)
			} else if (PhoneRelay.activeCallId == null) {
				drawWallpaper(graphics, x, y)
				renderStatusBar(graphics, x, y)
				if (app == App.HOME) renderHome(graphics, x, y) else renderApp(graphics, x, y)
			} else {
				drawLiveCallWallpaper(graphics, x, y)
				renderStatusBar(graphics, x, y)
				app = App.FACETIME
				renderApp(graphics, x, y)
			}
			graphics.fill(x + phoneWidth / 2 - 26, y + phoneHeight - 18, x + phoneWidth / 2 + 26, y + phoneHeight - 14, 0xFFFFFFFF.toInt())
		} finally {
			graphics.pose().popMatrix()
		}
	}

	private fun drawWallpaper(graphics: GuiGraphics, x: Int, y: Int) {
		graphics.fill(x + 5, y + 31, x + phoneWidth - 5, y + phoneHeight - 5, 0xFF10182A.toInt())
		for (row in 0 until 8) {
			val top = y + 70 + row * 43
			graphics.fill(x + 5, top, x + phoneWidth - 5, top + 32, if (row % 2 == 0) 0xFF17243B.toInt() else 0xFF121D31.toInt())
		}
		for (row in 0 until 7) {
			val top = y + 78 + row * 46
			for (column in 0 until 5) {
				val left = x + 18 + column * 52 + (row % 2) * 12
				val color = if ((row + column) % 3 == 0) 0xFF2A3D57.toInt() else 0xFF1E3150.toInt()
				graphics.fill(left, top, left + 28, top + 20, color)
			}
		}
	}

	private fun drawLiveCallWallpaper(graphics: GuiGraphics, x: Int, y: Int) {
		graphics.fill(x + 5, y + 31, x + phoneWidth - 5, y + phoneHeight - 5, 0xFF080B12.toInt())
		graphics.fill(x + 5, y + 68, x + phoneWidth - 5, y + 326, 0xFF17243B.toInt())
	}

	private fun renderStatusBar(graphics: GuiGraphics, x: Int, y: Int) {
		val clock = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))
		drawText(graphics, clock, x + 19, y + 15, 0xFFFFFFFF.toInt())
		drawText(graphics, "VPN", x + phoneWidth - 62, y + 15, 0xFFFFFFFF.toInt())
		drawText(graphics, "5G", x + phoneWidth - 44, y + 15, 0xFFFFFFFF.toInt())
		drawText(graphics, "73", x + phoneWidth - 25, y + 15, 0xFFFFFFFF.toInt())
		graphics.fill(x + phoneWidth / 2 - 52, y + 8, x + phoneWidth / 2 + 52, y + 29, 0xFF050609.toInt())
		graphics.fill(x + phoneWidth / 2 - 20, y + 11, x + phoneWidth / 2 + 20, y + 16, 0xFF050609.toInt())
		if (PhoneRelay.activeCallId != null) {
			val elapsedSeconds = ((System.currentTimeMillis() - PhoneRelay.callStartedAtMillis) / 1000).coerceAtLeast(0)
			val timer = "%02d:%02d".format(java.util.Locale.ROOT, elapsedSeconds / 60, elapsedSeconds % 60)
			drawCentered(graphics, timer, x + phoneWidth / 2, y + 17, 0xFF9EFFA8.toInt())
		} else if (PhoneRelay.incomingInvite != null) {
			drawCentered(graphics, "CALL", x + phoneWidth / 2, y + 15, 0xFFFF453A.toInt())
		}
	}

	private fun renderHome(graphics: GuiGraphics, x: Int, y: Int) {
		val apps = listOf(App.PHONE, App.MESSAGES, App.FACETIME, App.SNAKE, App.SETTINGS)
		apps.forEachIndexed { index, item ->
			val column = index % 4
			val row = index / 4
			val tileX = x + 15 + column * 60
			val tileY = y + 101 + row * 82
			val color = when (item) {
				App.PHONE -> 0xFF34C759.toInt()
				App.MESSAGES -> 0xFF0A84FF.toInt()
				App.FACETIME -> 0xFF30D158.toInt()
				App.SNAKE -> 0xFFFF9F0A.toInt()
				App.SETTINGS -> 0xFF636366.toInt()
				App.HOME -> 0xFF636366.toInt()
			}
			graphics.fill(tileX, tileY, tileX + 46, tileY + 46, color)
			drawCentered(graphics, when (item) {
				App.PHONE -> "☎"
				App.MESSAGES -> "•••"
				App.FACETIME -> "▶"
				App.SNAKE -> "S"
				App.SETTINGS -> "⚙"
				App.HOME -> ""
			}, tileX + 23, tileY + 15, 0xFFFFFFFF.toInt())
			drawCentered(graphics, item.displayName(), tileX + 23, tileY + 49, 0xFFFFFFFF.toInt())
		}
		graphics.fill(x + 13, y + 348, x + phoneWidth - 13, y + 396, 0xCC0A0D15.toInt())
		listOf(App.PHONE, App.MESSAGES, App.FACETIME).forEachIndexed { index, item ->
			val tileX = x + 27 + index * 75
			val color = when (item) {
				App.PHONE -> 0xFF34C759.toInt()
				App.MESSAGES -> 0xFF0A84FF.toInt()
				else -> 0xFF30D158.toInt()
			}
			graphics.fill(tileX, y + 355, tileX + 38, y + 391, color)
			drawCentered(graphics, when (item) {
				App.PHONE -> "☎"
				App.MESSAGES -> "•••"
				else -> "◉"
			}, tileX + 19, y + 366, 0xFFFFFFFF.toInt())
		}
	}

	private fun renderApp(graphics: GuiGraphics, x: Int, y: Int) {
		graphics.fill(x + 12, y + 39, x + phoneWidth - 12, y + 68, 0xCC0A0D15.toInt())
		drawText(graphics, "‹ Home", x + 19, y + 49, 0xFF64B5FF.toInt())
		drawCentered(graphics, app.displayName(), x + phoneWidth / 2, y + 49, 0xFFFFFFFF.toInt())

		when (app) {
			App.PHONE -> renderPhone(graphics, x, y)
			App.MESSAGES -> renderMessages(graphics, x, y)
			App.FACETIME -> renderFaceTime(graphics, x, y)
			App.SNAKE -> renderSnake(graphics, x, y)
			App.SETTINGS -> renderSettings(graphics, x, y)
			App.HOME -> Unit
		}
	}

	private fun renderPhone(graphics: GuiGraphics, x: Int, y: Int) {
		val invite = PhoneRelay.incomingInvite
		if (invite != null) {
			graphics.fill(x + 12, y + 31, x + phoneWidth - 12, y + phoneHeight - 5, 0xFF111820.toInt())
			drawCentered(graphics, invite.from.take(18), x + phoneWidth / 2, y + 88, 0xFFFFFFFF.toInt())
			drawCentered(graphics, "FaceTime ${if (invite.video) "Video" else "Voice"}", x + phoneWidth / 2, y + 107, 0xFFB7C7E5.toInt())
			graphics.fill(x + phoneWidth / 2 - 27, y + 150, x + phoneWidth / 2 + 27, y + 204, 0xFF202C3E.toInt())
			graphics.fill(x + phoneWidth / 2 - 18, y + 157, x + phoneWidth / 2 + 18, y + 193, 0xFF8A9BB3.toInt())
			graphics.fill(x + phoneWidth / 2 - 8, y + 163, x + phoneWidth / 2 + 8, y + 179, 0xFFD8B18F.toInt())
			graphics.fill(x + phoneWidth / 2 - 15, y + 180, x + phoneWidth / 2 + 15, y + 191, 0xFF485D7A.toInt())
			drawCircleButton(graphics, x + 72, y + 330, 22, 0xFFFF453A.toInt(), "×")
			drawCircleButton(graphics, x + 188, y + 330, 22, 0xFF34C759.toInt(), "✓")
			drawCentered(graphics, "Decline", x + 72, y + 360, 0xFFFFFFFF.toInt())
			drawCentered(graphics, "Accept", x + 188, y + 360, 0xFFFFFFFF.toInt())
			if (alert.isNotEmpty()) drawCentered(graphics, alert.take(38), x + phoneWidth / 2, y + 394, 0xFFFFD60A.toInt())
			return
		}

		if (PhonebyfluxVoicechatPlugin.isAvailable) {
			drawText(graphics, "Friends · ${PhoneRelay.connectionState}", x + 21, y + 83, 0xFFFFFFFF.toInt())
		} else {
			graphics.fill(x + 18, y + 79, x + 242, y + 104, 0xD8321C1C.toInt())
			drawCentered(graphics, "Install Simple Voice Chat for calls.", x + phoneWidth / 2, y + 87, 0xFFFFFFFF.toInt())
		}
		button(graphics, x + 20, y + 108, 220, 32, if (inputTarget == InputTarget.FRIEND) "Type a name, then press Enter" else "Add by username or Flux ID")
		if (inputTarget == InputTarget.FRIEND) {
			drawText(graphics, friendDraft + "▏", x + 24, y + 118, 0xFFFFFFFF.toInt())
		}
		if (PhoneRelay.friends.isEmpty()) {
			drawText(graphics, "Add a friend to start a call.", x + 21, y + 157, 0xFFB7C7E5.toInt())
		} else {
			PhoneRelay.friends.take(4).forEachIndexed { index, friend ->
				val rowY = y + 151 + index * 58
				val statusColor = if (friend.online) 0xFF30D158.toInt() else 0xFF8E8E93.toInt()
				drawText(graphics, "●", x + 22, rowY, statusColor)
				drawText(graphics, friend.displayName.take(15), x + 36, rowY, 0xFFFFFFFF.toInt())
				drawText(graphics, if (friend.online) friend.server.take(20) else "Offline", x + 36, rowY + 13, 0xFFB7C7E5.toInt())
				button(graphics, x + 20, rowY + 28, 99, 22, "Voice")
				button(graphics, x + 127, rowY + 28, 113, 22, "Video")
			}
		}
		if (alert.isNotEmpty()) drawCentered(graphics, alert.take(38), x + phoneWidth / 2, y + 391, 0xFFFFD60A.toInt())
	}

	private fun renderMessages(graphics: GuiGraphics, x: Int, y: Int) {
		drawText(graphics, "Messages · ${selectedFriend.ifBlank { "Choose a friend" }}", x + 21, y + 84, 0xFFFFFFFF.toInt())
		PhoneRelay.messages.takeLast(8).forEachIndexed { index, message ->
			val bubbleY = y + 116 + index * 28
			val outgoing = message.outgoing
			val left = if (outgoing) x + 90 else x + 20
			val right = if (outgoing) x + 240 else x + 170
			graphics.fill(left, bubbleY, right, bubbleY + 24, if (outgoing) 0xFF0A84FF.toInt() else 0xFF393A3F.toInt())
			drawText(graphics, message.text.take(20), left + 6, bubbleY + 7, 0xFFFFFFFF.toInt())
		}
		button(graphics, x + 20, y + 355, 220, 34, if (inputTarget == InputTarget.MESSAGE) "Type a message, then press Enter" else "Compose message")
		if (inputTarget == InputTarget.MESSAGE) {
			drawText(graphics, messageDraft + "▏", x + 25, y + 365, 0xFFFFFFFF.toInt())
		}
	}

	private fun renderFaceTime(graphics: GuiGraphics, x: Int, y: Int) {
		val active = PhoneRelay.activeCallId != null
		if (active) {
			graphics.fill(x + 12, y + 31, x + phoneWidth - 12, y + phoneHeight - 12, 0xFF080B12.toInt())
			graphics.fill(x + 16, y + 66, x + phoneWidth - 16, y + 328, 0xFF1A2A49.toInt())
			val pose = PhoneRelay.remotePose
			drawText(graphics, "‹", x + 20, y + 48, 0xFF64B5FF.toInt())
			drawCentered(graphics, PhoneRelay.activeFriend ?: "Connecting…", x + phoneWidth / 2, y + 48, 0xFFFFFFFF.toInt())
			if (pose != null && PhoneRelay.activeVideoCall) {
				drawCentered(graphics, "FaceTime Video", x + phoneWidth / 2, y + 82, 0xFFFFFFFF.toInt())
				PhoneSelfieRenderer.renderRemote(graphics, pose, x + 18, y + 98, x + phoneWidth - 18, y + 326, 52)
			} else {
				drawCentered(graphics, PhoneRelay.activeFriend ?: "FaceTime", x + phoneWidth / 2, y + 170, 0xFFFFFFFF.toInt())
				drawCentered(graphics, if (PhoneRelay.activeVideoCall) "FaceTime Video" else "FaceTime Voice", x + phoneWidth / 2, y + 188, 0xFFB7C7E5.toInt())
				graphics.fill(x + phoneWidth / 2 - 26, y + 210, x + phoneWidth / 2 + 26, y + 262, 0xFF2A3E67.toInt())
				drawCentered(graphics, "🙂", x + phoneWidth / 2, y + 225, 0xFFFFFFFF.toInt())
			}
			graphics.fill(x + phoneWidth - 66, y + 268, x + phoneWidth - 18, y + 316, 0xFF080A10.toInt())
			graphics.fill(x + phoneWidth - 62, y + 272, x + phoneWidth - 22, y + 312, 0xFF34496B.toInt())
			if (PhoneRelay.activeVideoCall) {
				PhoneSelfieRenderer.renderLocal(graphics, x + phoneWidth - 62, y + 272, x + phoneWidth - 22, y + 312, 17)
			} else {
				drawCentered(graphics, "You", x + phoneWidth - 42, y + 286, 0xFFFFFFFF.toInt())
			}
			drawCircleButton(graphics, x + 70, y + 350, 28, if (PhoneRelay.muted) 0xFFB7C7E5.toInt() else 0xFF505050.toInt(), "M")
			drawCircleButton(graphics, x + 130, y + 350, 28, 0xFF505050.toInt(), "◉")
			drawCircleButton(graphics, x + 190, y + 350, 28, 0xFFFF453A.toInt(), "☎")
			drawCentered(graphics, "mute", x + 84, y + 382, 0xFFB7C7E5.toInt())
			drawCentered(graphics, "camera", x + 144, y + 382, 0xFFB7C7E5.toInt())
			drawCentered(graphics, "end", x + 204, y + 382, 0xFFB7C7E5.toInt())
		} else {
			drawCentered(graphics, "FaceTime", x + phoneWidth / 2, y + 112, 0xFFFFFFFF.toInt())
			drawCentered(graphics, "Start a call from Phone → Friends.", x + phoneWidth / 2, y + 163, 0xFFCFD8E8.toInt())
		}
		if (!PhonebyfluxVoicechatPlugin.isAvailable) {
			graphics.fill(x + 17, y + 293, x + phoneWidth - 17, y + 337, 0xE8321C1C.toInt())
			drawCentered(graphics, "Install and enable Simple Voice Chat", x + phoneWidth / 2, y + 302, 0xFFFFFFFF.toInt())
			drawCentered(graphics, "to place or receive calls.", x + phoneWidth / 2, y + 317, 0xFFFFFFFF.toInt())
		}
		if (alert.isNotEmpty()) drawCentered(graphics, alert.take(38), x + phoneWidth / 2, y + 393, 0xFFFFD60A.toInt())
	}

	private fun renderSnake(graphics: GuiGraphics, x: Int, y: Int) {
		advanceSnake()
		drawText(graphics, "Score: $snakeScore   Best: $snakeHighScore", x + 20, y + 83, 0xFFFFFFFF.toInt())
		val cell = 12
		val columns = 18
		val rows = 17
		val boardX = x + (phoneWidth - columns * cell) / 2
		val boardY = y + 112
		graphics.fill(boardX - 2, boardY - 2, boardX + columns * cell + 2, boardY + rows * cell + 2, 0xFF050609.toInt())
		graphics.fill(boardX, boardY, boardX + columns * cell, boardY + rows * cell, 0xFF14221D.toInt())
		for ((index, part) in snake.withIndex()) {
			val color = if (index == 0) 0xFF9EFFA8.toInt() else 0xFF30D158.toInt()
			graphics.fill(boardX + part.first * cell + 1, boardY + part.second * cell + 1, boardX + (part.first + 1) * cell - 1, boardY + (part.second + 1) * cell - 1, color)
		}
		graphics.fill(boardX + snakeFood.first * cell + 2, boardY + snakeFood.second * cell + 2, boardX + (snakeFood.first + 1) * cell - 2, boardY + (snakeFood.second + 1) * cell - 2, 0xFFFF453A.toInt())
		drawCentered(graphics, if (snakeGameOver) "Game over · Press Enter" else "Arrow keys to steer", x + phoneWidth / 2, boardY + rows * cell + 18, 0xFFFFFFFF.toInt())
	}

	private fun renderSettings(graphics: GuiGraphics, x: Int, y: Int) {
		drawText(graphics, "Profile", x + 21, y + 88, 0xFFB7C7E5.toInt())
		drawText(graphics, "Player ID: ${Minecraft.getInstance().user.profileId.toString().take(17)}…", x + 21, y + 108, 0xFFFFFFFF.toInt())
		button(graphics, x + 20, y + 121, 220, 28, "Copy player ID")
		drawText(graphics, "Relay URL", x + 21, y + 158, 0xFFB7C7E5.toInt())
		button(graphics, x + 20, y + 173, 220, 30, if (inputTarget == InputTarget.RELAY) relayDraft.take(28) + "▏" else PhoneRelay.relayUrl.ifBlank { "Set secure wss:// relay URL" }.take(30))
		drawText(graphics, "Shared relay token", x + 21, y + 210, 0xFFB7C7E5.toInt())
		val tokenLabel = if (inputTarget == InputTarget.TOKEN) "•".repeat(tokenDraft.length.coerceAtMost(32)) + "▏" else if (PhoneRelay.authToken.isBlank()) "Enter the server's shared token" else "•".repeat(20)
		button(graphics, x + 20, y + 225, 220, 30, tokenLabel)
		button(graphics, x + 20, y + 265, 105, 28, "Connect")
		button(graphics, x + 135, y + 265, 105, 28, "Disconnect")
		drawText(graphics, "Relay: ${PhoneRelay.connectionState.take(22)}", x + 21, y + 301, 0xFFFFFFFF.toInt())
		drawText(graphics, "Voice chat: ${if (PhonebyfluxVoicechatPlugin.isAvailable) "Ready" else "Not installed"}", x + 21, y + 325, if (PhonebyfluxVoicechatPlugin.isAvailable) 0xFF30D158.toInt() else 0xFFFFD60A.toInt())
		drawText(graphics, "Audio and pose data are shared", x + 21, y + 352, 0xFFCFD8E8.toInt())
		drawText(graphics, "only while a call is active.", x + 21, y + 368, 0xFFCFD8E8.toInt())
	}

	private fun button(graphics: GuiGraphics, x: Int, y: Int, buttonWidth: Int, buttonHeight: Int, label: String) {
		graphics.fill(x, y, x + buttonWidth, y + buttonHeight, 0xCC27374F.toInt())
		drawCentered(graphics, label, x + buttonWidth / 2, y + (buttonHeight - font.lineHeight) / 2, 0xFFFFFFFF.toInt())
	}

	private fun drawCircleButton(graphics: GuiGraphics, centerX: Int, centerY: Int, radius: Int, color: Int, label: String) {
		graphics.fill(centerX - radius, centerY - radius, centerX + radius, centerY + radius, color)
		drawCentered(graphics, label, centerX, centerY - font.lineHeight / 2, 0xFFFFFFFF.toInt())
	}

	private fun drawText(graphics: GuiGraphics, text: String, x: Int, y: Int, color: Int) {
		graphics.drawString(font, text, x, y, color, false)
	}

	private fun drawCentered(graphics: GuiGraphics, text: String, centerX: Int, y: Int, color: Int) {
		drawText(graphics, text, centerX - font.width(text) / 2, y, color)
	}

	private fun App.displayName() = when (this) {
		App.HOME -> "Home"
		App.PHONE -> "Phone"
		App.MESSAGES -> "Messages"
		App.FACETIME -> "FaceTime"
		App.SNAKE -> "Snake"
		App.SETTINGS -> "Settings"
	}

	private fun renderHomeAppIndex(index: Int, x: Int, y: Int, mouseX: Int, mouseY: Int): Boolean {
		val column = index % 4
		val row = index / 4
		val tileX = x + 15 + column * 60
		val tileY = y + 101 + row * 82
		return mouseX in tileX..tileX + 46 && mouseY in tileY..tileY + 66
	}

	override fun mouseClicked(mouseButtonEvent: MouseButtonEvent, doubleClick: Boolean): Boolean {
		if (mouseButtonEvent.button() == GLFW.GLFW_MOUSE_BUTTON_MIDDLE) {
			PhoneOverlay.raised = true
			onClose()
			return true
		}
		if (mouseButtonEvent.button() != GLFW.GLFW_MOUSE_BUTTON_LEFT) {
			return super.mouseClicked(mouseButtonEvent, doubleClick)
		}

		val x = (width - phoneWidth) / 2
		val y = (height - phoneHeight) / 2
		val mouseXInt = ((mouseButtonEvent.x() - width / 2.0) / uiScale + width / 2.0).toInt()
		val mouseYInt = ((mouseButtonEvent.y() - height / 2.0) / uiScale + height / 2.0).toInt()
		if (app == App.HOME) {
			val apps = listOf(App.PHONE, App.MESSAGES, App.FACETIME, App.SNAKE, App.SETTINGS)
			apps.forEachIndexed { index, target ->
				if (renderHomeAppIndex(index, x, y, mouseXInt, mouseYInt)) {
					app = target
					if (target == App.SNAKE) resetSnake()
					return true
				}
			}
			if (mouseYInt in y + 355..y + 391) {
				val dockApps = listOf(App.PHONE, App.MESSAGES, App.FACETIME)
				dockApps.forEachIndexed { index, target ->
					val tileX = x + 27 + index * 75
					if (mouseXInt in tileX..tileX + 38) {
						app = target
						return true
					}
				}
			}
		} else {
			if (mouseYInt in y + 39..y + 68 && mouseXInt in x + 12..x + 82) {
				app = App.HOME
				inputTarget = InputTarget.NONE
				return true
			}
			when (app) {
				App.PHONE -> {
					if (PhoneRelay.incomingInvite == null && mouseXInt in x + 20..x + 240 && mouseYInt in y + 108..y + 140) {
						inputTarget = InputTarget.FRIEND
						friendDraft = ""
						return true
					}
					if (PhoneRelay.incomingInvite != null) {
						if (mouseYInt in y + 308..y + 352 && mouseXInt in x + 45..x + 99) {
							if (PhonebyfluxVoicechatPlugin.isAvailable) {
								PhoneRelay.acceptIncomingCall()
								app = App.FACETIME
							} else {
								alert = "Install Simple Voice Chat to answer calls."
							}
							return true
						}
						if (mouseYInt in y + 308..y + 352 && mouseXInt in x + 161..x + 215) {
							PhoneRelay.declineIncomingCall()
							return true
						}
					}
					PhoneRelay.friends.take(4).forEachIndexed { index, friend ->
						val rowY = y + 151 + index * 58
						if (mouseYInt in rowY..rowY + 25 && mouseXInt in x + 20..x + 240) {
							selectedFriend = friend.displayName
							return true
						}
						if (mouseYInt in rowY + 28..rowY + 50 && mouseXInt in x + 20..x + 119) {
							selectedFriend = friend.displayName
							alert = PhoneRelay.beginCall(friend.displayName, false).orEmpty()
							if (alert.isEmpty()) app = App.FACETIME
							return true
						}
						if (mouseYInt in rowY + 28..rowY + 50 && mouseXInt in x + 127..x + 240) {
							selectedFriend = friend.displayName
							alert = PhoneRelay.beginCall(friend.displayName, true).orEmpty()
							if (alert.isEmpty()) app = App.FACETIME
							return true
						}
					}
				}
				App.MESSAGES -> {
					if (mouseXInt in x + 20..x + 240 && mouseYInt in y + 355..y + 389) {
						inputTarget = InputTarget.MESSAGE
						return true
					}
				}
				App.FACETIME -> if (PhoneRelay.activeCallId != null) {
					if (mouseYInt in y + 350..y + 378 && mouseXInt in x + 56..x + 112) {
						PhoneRelay.toggleMute()
						return true
					}
					if (mouseYInt in y + 350..y + 378 && mouseXInt in x + 176..x + 232) {
						PhoneRelay.endCall()
						alert = ""
						return true
					}
				} else if (PhoneRelay.incomingInvite != null) {
					if (mouseYInt in y + 198..y + 230 && mouseXInt in x + 20..x + 122) {
						if (PhonebyfluxVoicechatPlugin.isAvailable) PhoneRelay.acceptIncomingCall()
						else alert = "Install Simple Voice Chat to answer calls."
						return true
					}
					if (mouseYInt in y + 198..y + 230 && mouseXInt in x + 131..x + 240) {
						PhoneRelay.declineIncomingCall()
						return true
					}
				}
				App.SETTINGS -> {
					if (mouseXInt in x + 20..x + 240 && mouseYInt in y + 121..y + 149) {
						Minecraft.getInstance().keyboardHandler.setClipboard(Minecraft.getInstance().user.profileId.toString())
						return true
					}
					if (mouseXInt in x + 20..x + 240 && mouseYInt in y + 173..y + 203) {
						inputTarget = InputTarget.RELAY
						relayDraft = PhoneRelay.relayUrl
						return true
					}
					if (mouseXInt in x + 20..x + 240 && mouseYInt in y + 225..y + 255) {
						inputTarget = InputTarget.TOKEN
						tokenDraft = PhoneRelay.authToken
						return true
					}
					if (mouseYInt in y + 265..y + 293 && mouseXInt in x + 20..x + 125) {
						if (inputTarget == InputTarget.RELAY) PhoneRelay.storeRelayUrl(relayDraft)
						if (inputTarget == InputTarget.TOKEN) PhoneRelay.storeAuthToken(tokenDraft)
						inputTarget = InputTarget.NONE
						PhoneRelay.connect()
						return true
					}
					if (mouseYInt in y + 265..y + 293 && mouseXInt in x + 135..x + 240) {
						PhoneRelay.disconnect()
						return true
					}
				}
				else -> Unit
			}
		}
		return super.mouseClicked(mouseButtonEvent, doubleClick)
	}

	override fun charTyped(characterEvent: CharacterEvent): Boolean {
		val codePoint = characterEvent.codepoint()
		val allowed = Character.isLetterOrDigit(codePoint) ||
			(inputTarget == InputTarget.RELAY && String(Character.toChars(codePoint)) in "._-:/?=&%+@") ||
			(inputTarget == InputTarget.TOKEN && codePoint in 33..126) ||
			(inputTarget != InputTarget.RELAY && codePoint in listOf(' '.code, '_'.code, '-'.code, '#'.code, '.'.code))
		if (inputTarget != InputTarget.NONE && allowed) {
			val character = String(Character.toChars(codePoint))
			when (inputTarget) {
				InputTarget.FRIEND -> if (friendDraft.length < 24) friendDraft += character
				InputTarget.MESSAGE -> if (messageDraft.length < 60) messageDraft += character
				InputTarget.RELAY -> if (relayDraft.length < 200) relayDraft += character
				InputTarget.TOKEN -> if (tokenDraft.length < 128) tokenDraft += character
				InputTarget.NONE -> Unit
			}
			return true
		}
		return super.charTyped(characterEvent)
	}

	override fun keyPressed(keyEvent: KeyEvent): Boolean {
		val keyCode = keyEvent.key()
		if (inputTarget != InputTarget.NONE) {
			when (keyCode) {
				GLFW.GLFW_KEY_ESCAPE -> {
					inputTarget = InputTarget.NONE
					onClose()
					return true
				}
				GLFW.GLFW_KEY_BACKSPACE -> {
					when (inputTarget) {
						InputTarget.FRIEND -> friendDraft = friendDraft.dropLast(1)
						InputTarget.MESSAGE -> messageDraft = messageDraft.dropLast(1)
						InputTarget.RELAY -> relayDraft = relayDraft.dropLast(1)
						InputTarget.TOKEN -> tokenDraft = tokenDraft.dropLast(1)
						InputTarget.NONE -> Unit
					}
					return true
				}
				GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER -> {
					if (inputTarget == InputTarget.FRIEND && friendDraft.isNotBlank()) {
						PhoneRelay.addFriend(friendDraft)
						selectedFriend = friendDraft.trim()
						friendDraft = ""
					} else if (inputTarget == InputTarget.MESSAGE && messageDraft.isNotBlank()) {
						val recipient = selectedFriend.ifBlank { PhoneRelay.friends.firstOrNull()?.displayName.orEmpty() }
						PhoneRelay.sendMessage(recipient, messageDraft)
						messageDraft = ""
					} else if (inputTarget == InputTarget.RELAY) {
						PhoneRelay.storeRelayUrl(relayDraft)
					} else if (inputTarget == InputTarget.TOKEN) {
						PhoneRelay.storeAuthToken(tokenDraft)
					}
					inputTarget = InputTarget.NONE
					return true
				}
			}
		}
		if (app == App.SNAKE) {
			when (keyCode) {
				GLFW.GLFW_KEY_UP -> setSnakeDirection(0 to -1)
				GLFW.GLFW_KEY_DOWN -> setSnakeDirection(0 to 1)
				GLFW.GLFW_KEY_LEFT -> setSnakeDirection(-1 to 0)
				GLFW.GLFW_KEY_RIGHT -> setSnakeDirection(1 to 0)
				GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER -> if (snakeGameOver) resetSnake()
			}
		}
		return super.keyPressed(keyEvent)
	}

	private fun setSnakeDirection(direction: Pair<Int, Int>) {
		if (direction.first != -snakeDirection.first || direction.second != -snakeDirection.second) {
			nextSnakeDirection = direction
		}
	}

	private fun resetSnake() {
		snake.clear()
		snake.add(5 to 8)
		snake.add(4 to 8)
		snake.add(3 to 8)
		snakeDirection = 1 to 0
		nextSnakeDirection = snakeDirection
		snakeFood = 12 to 8
		snakeScore = 0
		snakeGameOver = false
		lastSnakeStep = System.nanoTime()
	}

	private fun advanceSnake() {
		if (snake.isEmpty()) resetSnake()
		if (snakeGameOver) return
		val now = System.nanoTime()
		if (now - lastSnakeStep < 170_000_000L) return
		lastSnakeStep = now
		snakeDirection = nextSnakeDirection
		val head = snake.first()
		val next = (head.first + snakeDirection.first) to (head.second + snakeDirection.second)
		val ateFood = next == snakeFood
		if (next.first !in 0 until 18 || next.second !in 0 until 17 || (next in snake && (ateFood || next != snake.last()))) {
			snakeGameOver = true
			return
		}
		snake.addFirst(next)
		if (ateFood) {
			snakeScore++
			snakeHighScore = maxOf(snakeHighScore, snakeScore)
			do {
				snakeFood = random.nextInt(18) to random.nextInt(17)
			} while (snakeFood in snake)
		} else {
			snake.removeLast()
		}
	}
}
