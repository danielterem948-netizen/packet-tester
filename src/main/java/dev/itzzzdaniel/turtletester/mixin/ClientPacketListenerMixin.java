package dev.itzzzdaniel.turtletester.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.itzzzdaniel.turtletester.Modules;
import java.util.Optional;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ClientPacketListener.class)
public abstract class ClientPacketListenerMixin {
    @ModifyExpressionValue(
            method = "handleExplosion(Lnet/minecraft/network/protocol/game/ClientboundExplodePacket;)V",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/network/protocol/game/ClientboundExplodePacket;playerKnockback()Ljava/util/Optional;"))
    private Optional<Vec3> turtletester$explosion(Optional<Vec3> original) {
        return original.map(Modules.NO_KNOCKBACK::change);
    }
}
