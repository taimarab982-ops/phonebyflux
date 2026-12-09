package io.github.flux.phonebyflux.client.mixin;

import io.github.flux.phonebyflux.client.PhoneOverlay;
import io.github.flux.phonebyflux.PhoneItems;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.util.Mth;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(net.minecraft.client.model.player.PlayerModel.class)
public abstract class PhonePlayerModelMixin {
	@Inject(method = "setupAnim(Lnet/minecraft/client/renderer/entity/state/AvatarRenderState;)V", at = @At("TAIL"))
	private void phonebyflux$raisePhone(AvatarRenderState state, CallbackInfo callbackInfo) {
		var player = Minecraft.getInstance().player;
		float progress = PhoneOverlay.INSTANCE.getRaiseProgress();
		if (
			player == null
				|| state.id != player.getId()
				|| progress <= 0.0F
				|| (!player.getOffhandItem().isEmpty() && !player.getOffhandItem().is(PhoneItems.FLUX_PHONE))
		) {
			return;
		}
		ModelPart leftArm = ((HumanoidModel<?>) (Object) this).leftArm;
		leftArm.xRot = Mth.lerp(progress, leftArm.xRot, -1.05F);
		leftArm.yRot = Mth.lerp(progress, leftArm.yRot, -0.22F);
		leftArm.zRot = Mth.lerp(progress, leftArm.zRot, 0.16F);
	}
}