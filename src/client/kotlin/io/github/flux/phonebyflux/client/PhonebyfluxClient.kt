package io.github.flux.phonebyflux.client

import net.fabricmc.api.ClientModInitializer
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper
import net.minecraft.client.KeyMapping
import com.mojang.blaze3d.platform.InputConstants
import org.lwjgl.glfw.GLFW

object PhonebyfluxClient : ClientModInitializer {
	private val togglePhone = KeyMapping(
		"key.phonebyflux.toggle",
		GLFW.GLFW_KEY_Z,
		KeyMapping.Category.MISC
	)
	private val focusPhone = KeyMapping(
		"key.phonebyflux.focus",
		InputConstants.Type.MOUSE,
		GLFW.GLFW_MOUSE_BUTTON_MIDDLE,
		KeyMapping.Category.MISC
	)

	override fun onInitializeClient() {
		KeyBindingHelper.registerKeyBinding(togglePhone)
		KeyBindingHelper.registerKeyBinding(focusPhone)
		PhoneOverlay.register()
		ClientTickEvents.END_CLIENT_TICK.register { client ->
			while (togglePhone.consumeClick()) {
				if (client.screen == null) {
					PhoneOverlay.raised = !PhoneOverlay.raised
				}
			}
			while (focusPhone.consumeClick()) {
				if (PhoneOverlay.raised && client.screen == null) {
					client.setScreen(IosPhoneScreen())
				}
			}
			PhoneRelay.onClientTick(client.level)
		}
	}
}