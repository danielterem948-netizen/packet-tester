package dev.itzzzdaniel.packettester.mixin;

import dev.itzzzdaniel.packettester.PacketControl;
import net.minecraft.client.multiplayer.ClientCommonPacketListenerImpl;
import net.minecraft.network.protocol.Packet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientCommonPacketListenerImpl.class)
public class PacketListenerMixin {
    @Inject(method = "send(Lnet/minecraft/network/protocol/Packet;)V", at = @At("HEAD"), cancellable = true)
    private void packettester$onSend(Packet<?> packet, CallbackInfo ci) {
        if (PacketControl.intercept(packet)) {
            ci.cancel();
        }
    }
}
