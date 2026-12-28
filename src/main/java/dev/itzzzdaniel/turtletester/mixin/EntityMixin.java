package dev.itzzzdaniel.turtletester.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.itzzzdaniel.turtletester.Modules;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(Entity.class)
public abstract class EntityMixin {
    @ModifyVariable(method = "lerpMotion(Lnet/minecraft/world/phys/Vec3;)V", at = @At("HEAD"), argsOnly = true)
    private Vec3 turtletester$knockback(Vec3 original) {
        if ((Object) this != Minecraft.getInstance().player) return original;
        return Modules.NO_KNOCKBACK.change(original);
    }

    @ModifyReturnValue(method = "getPickRadius()F", at = @At("RETURN"))
    private float turtletester$hitbox(float original) {
        if (!((Object) this instanceof Player) || (Object) this == Minecraft.getInstance().player) return original;
        return Modules.HITBOX.active() ? original + (float) Modules.HITBOX.extra.value : original;
    }
}
