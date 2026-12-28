package dev.itzzzdaniel.turtletester.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.itzzzdaniel.turtletester.Modules;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(MouseHandler.class)
public abstract class MouseHandlerMixin {
    @WrapOperation(method = "turnPlayer(D)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/player/LocalPlayer;turn(DD)V"))
    private void turtletester$look(LocalPlayer player, double yaw, double pitch, Operation<Void> original) {
        if (Modules.FREECAM.active()) Modules.FREECAM.turn(yaw, pitch);
        else original.call(player, yaw, pitch);
    }
}
