package dev.itzzzdaniel.turtletester.mixin;

import dev.itzzzdaniel.turtletester.TurtleTester;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.input.KeyEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Gets the menu key before other mods and launchers do. A higher priority puts this in front of theirs. */
@Mixin(value = KeyboardHandler.class, priority = 5000)
public abstract class KeyboardHandlerMixin {
    @Inject(method = "keyPress(JILnet/minecraft/client/input/KeyEvent;)V", at = @At("HEAD"), cancellable = true)
    private void turtletester$menuKey(long window, int action, KeyEvent event, CallbackInfo ci) {
        if (TurtleTester.takeKey(action, event.key())) ci.cancel();
    }
}
