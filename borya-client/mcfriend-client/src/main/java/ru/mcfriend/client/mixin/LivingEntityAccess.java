package ru.mcfriend.client.mixin;

import net.minecraft.entity.LivingEntity;
import net.minecraft.fluid.Fluid;
import net.minecraft.registry.tag.TagKey;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Доступ к защищённым кускам ванильного движения: нужны, чтобы повторить на клиенте то, что сервер делает сам. */
@Mixin(LivingEntity.class)
public interface LivingEntityAccess {
	@Accessor("jumping")
	boolean mcfriendClient$jumping();

	@Invoker("jump")
	void mcfriendClient$jump();

	@Invoker("swimUpward")
	void mcfriendClient$swimUpward(TagKey<Fluid> fluid);
}
