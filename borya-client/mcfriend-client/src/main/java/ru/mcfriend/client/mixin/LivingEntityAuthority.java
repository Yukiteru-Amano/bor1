package ru.mcfriend.client.mixin;

import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import ru.mcfriend.client.Companion;

/** То же самое на случай, если LivingEntity переопределяет этот метод сам (если нет, миксин просто не применяется). */
@Mixin(LivingEntity.class)
public abstract class LivingEntityAuthority {
	@Inject(method = "isLogicalSideForUpdatingMovement", at = @At("HEAD"), cancellable = true, require = 0)
	private void mcfriendClient$ours(CallbackInfoReturnable<Boolean> cir) {
		if (Companion.isOurs((Entity) (Object) this)) {
			cir.setReturnValue(true);
		}
	}
}
