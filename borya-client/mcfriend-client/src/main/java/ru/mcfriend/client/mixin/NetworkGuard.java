package ru.mcfriend.client.mixin;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.network.ClientCommonNetworkHandler;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.c2s.common.CustomPayloadC2SPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Страховка: оригинальный мод общается с сервером своими пакетами (колесо R, окно H и т. д.).
 * Чужой сервер таких пакетов не знает, а античиты не любят неизвестные каналы.
 * Поэтому, если сервер сам не объявил этот канал, пакеты мода «mcfriend» не уходят в сеть.
 */
@Mixin(ClientCommonNetworkHandler.class)
public abstract class NetworkGuard {
	@Inject(method = "sendPacket", at = @At("HEAD"), cancellable = true)
	private void mcfriendClient$dropUnknownChannel(Packet<?> packet, CallbackInfo ci) {
		if (packet instanceof CustomPayloadC2SPacket custom) {
			var id = custom.payload().getId();
			if ("mcfriend".equals(id.id().getNamespace()) && !ClientPlayNetworking.canSend(id)) {
				ci.cancel();
			}
		}
	}
}
