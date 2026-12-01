package ru.mcfriend.client.mixin;

import net.minecraft.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import ru.mcfriend.client.Companion;

/**
 * Ванильный шаг (гравитация, ходьба, трение, анимация ног) выполняется только если игра считает эту сторону
 * «главной» для сущности. Для мобов на клиенте это не так: они двигаются по пакетам сервера.
 * Наш клиентский Боря двигается сам, поэтому для него говорим «да, мы главные».
 */
@Mixin(Entity.class)
public abstract class EntityAuthority {
	@Inject(method = "isLogicalSideForUpdatingMovement", at = @At("HEAD"), cancellable = true)
	private void mcfriendClient$ours(CallbackInfoReturnable<Boolean> cir) {
		if (Companion.isOurs((Entity) (Object) this)) {
			cir.setReturnValue(true);
		}
	}
}
