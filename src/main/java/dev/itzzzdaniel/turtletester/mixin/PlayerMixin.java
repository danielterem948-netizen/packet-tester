package dev.itzzzdaniel.turtletester.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.itzzzdaniel.turtletester.Modules;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(Player.class)
public abstract class PlayerMixin {
    @ModifyReturnValue(method = "entityInteractionRange()D", at = @At("RETURN"))
    private double turtletester$reach(double original) {
        if ((Object) this != Minecraft.getInstance().player || !Modules.REACH.active()) return original;
        return Math.max(original, Modules.REACH.distance.value);
    }
}
