package dev.itzzzdaniel.turtletester.mixin;

import dev.itzzzdaniel.turtletester.Modules;
import net.minecraft.client.player.ClientInput;
import net.minecraft.client.player.KeyboardInput;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.Vec2;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** While the camera flies around, the real player only keeps crouching or walking if they already were. */
@Mixin(KeyboardInput.class)
public abstract class KeyboardInputMixin extends ClientInput {
    @Inject(method = "tick()V", at = @At("TAIL"))
    private void turtletester$standStill(CallbackInfo ci) {
        if (!Modules.FREECAM.active()) return;
        boolean walk = Modules.FREECAM.bodyWalks();
        this.keyPresses = new Input(walk, false, false, false, false, Modules.FREECAM.bodyCrouches(), false);
        this.moveVector = walk ? new Vec2(0, 1) : Vec2.ZERO;
    }
}
