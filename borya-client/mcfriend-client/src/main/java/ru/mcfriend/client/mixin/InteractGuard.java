package ru.mcfriend.client.mixin;

import net.minecraft.client.network.ClientPlayerInteractionManager;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.EntityHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import ru.mcfriend.client.BoryaOnServers;
import ru.mcfriend.client.Companion;
import ru.mcfriend.client.Session;

/**
 * Клиентского Борю нельзя бить и использовать «по-настоящему»: сервер о нём не знает,
 * и пакет с чужим номером сущности выглядел бы подозрительно. Вместо пакета Боря просто реагирует репликой.
 */
@Mixin(ClientPlayerInteractionManager.class)
public abstract class InteractGuard {
	@Inject(method = "attackEntity", at = @At("HEAD"), cancellable = true)
	private void mcfriendClient$attack(PlayerEntity player, Entity target, CallbackInfo ci) {
		if (Companion.isOurs(target)) {
			Session s = BoryaOnServers.session();
			if (s != null) {
				s.poke(true);
			}
			ci.cancel();
		}
	}

	@Inject(method = "interactEntity", at = @At("HEAD"), cancellable = true)
	private void mcfriendClient$interact(PlayerEntity player, Entity entity, Hand hand, CallbackInfoReturnable<ActionResult> cir) {
		if (Companion.isOurs(entity)) {
			Session s = BoryaOnServers.session();
			if (s != null) {
				s.poke(false);
			}
			cir.setReturnValue(ActionResult.SUCCESS);
		}
	}

	@Inject(method = "interactEntityAtLocation", at = @At("HEAD"), cancellable = true)
	private void mcfriendClient$interactAt(PlayerEntity player, Entity entity, EntityHitResult hit, Hand hand,
			CallbackInfoReturnable<ActionResult> cir) {
		if (Companion.isOurs(entity)) {
			cir.setReturnValue(ActionResult.SUCCESS);
		}
	}
}
