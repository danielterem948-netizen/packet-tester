package dev.itzzzdaniel.turtletester.mixin;

import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.resource.GraphicsResourceAllocator;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.itzzzdaniel.turtletester.Boxes;
import dev.itzzzdaniel.turtletester.Modules;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.renderer.LevelRenderer;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LevelRenderer.class)
public abstract class LevelRendererMixin {
    @Inject(method = "renderLevel(Lcom/mojang/blaze3d/resource/GraphicsResourceAllocator;Lnet/minecraft/client/DeltaTracker;ZLnet/minecraft/client/Camera;Lorg/joml/Matrix4f;Lorg/joml/Matrix4f;Lorg/joml/Matrix4f;Lcom/mojang/blaze3d/buffers/GpuBufferSlice;Lorg/joml/Vector4f;Z)V",
            at = @At("RETURN"))
    private void turtletester$boxes(GraphicsResourceAllocator allocator, DeltaTracker delta, boolean outline,
            Camera camera, Matrix4f view, Matrix4f projection, Matrix4f culling, GpuBufferSlice fog,
            Vector4f fogColor, boolean sky, CallbackInfo ci) {
        Modules.frame();
        PoseStack matrices = new PoseStack();
        matrices.mulPose(view);
        Boxes.render(matrices, delta.getGameTimeDeltaPartialTick(false));
    }
}
