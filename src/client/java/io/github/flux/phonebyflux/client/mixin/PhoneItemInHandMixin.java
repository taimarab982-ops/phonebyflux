package io.github.flux.phonebyflux.client.mixin;

import io.github.flux.phonebyflux.PhoneItems;
import io.github.flux.phonebyflux.client.PhoneOverlay;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import com.mojang.blaze3d.vertex.PoseStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(ItemInHandRenderer.class)
public abstract class PhoneItemInHandMixin {
	@Shadow
	private void renderArmWithItem(
		AbstractClientPlayer player,
		float partialTick,
		float pitch,
		InteractionHand hand,
		float swingProgress,
		ItemStack itemStack,
		float equipProgress,
		PoseStack poseStack,
		SubmitNodeCollector buffers,
		int packedLight
	) {
	}

	@Redirect(
		method = "renderHandsWithItems",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/client/renderer/ItemInHandRenderer;renderArmWithItem(Lnet/minecraft/client/player/AbstractClientPlayer;FFLnet/minecraft/world/InteractionHand;FLnet/minecraft/world/item/ItemStack;FLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;I)V"
		)
	)
	private void phonebyflux$renderFluxPhoneInOffhand(
		ItemInHandRenderer renderer,
		AbstractClientPlayer player,
		float partialTick,
		float pitch,
		InteractionHand hand,
		float swingProgress,
		ItemStack itemStack,
		float equipProgress,
		PoseStack poseStack,
		SubmitNodeCollector buffers,
		int packedLight
	) {
		if (
			player == Minecraft.getInstance().player
				&& PhoneOverlay.INSTANCE.getRaised()
				&& hand == InteractionHand.OFF_HAND
				&& (itemStack.isEmpty() || itemStack.is(PhoneItems.FLUX_PHONE))
		) {
			itemStack = new ItemStack(PhoneItems.FLUX_PHONE);
		}
		renderArmWithItem(player, partialTick, pitch, hand, swingProgress, itemStack, equipProgress, poseStack, buffers, packedLight);
	}
}
