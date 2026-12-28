package dev.itzzzdaniel.turtletester;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.DepthTestFunction;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Draws boxes you can see through walls. */
public final class Boxes {
    private static final RenderType THROUGH_WALLS = RenderType.create("turtletester:boxes",
            RenderSetup.builder(RenderPipelines.register(RenderPipeline.builder(RenderPipelines.DEBUG_FILLED_SNIPPET)
                    .withLocation(Identifier.parse("turtletester:pipeline/boxes"))
                    .withCull(false)
                    .withDepthTestFunction(DepthTestFunction.NO_DEPTH_TEST)
                    .build())).createRenderSetup());

    private final PoseStack.Pose pose;
    private final VertexConsumer buffer;
    private final Vec3 camera;

    private Boxes(PoseStack.Pose pose, VertexConsumer buffer, Vec3 camera) {
        this.pose = pose;
        this.buffer = buffer;
        this.camera = camera;
    }

    public static void render(PoseStack matrices, float partialTicks) {
        if (!Guard.allowedHere() || !Modules.anyBoxes()) return;
        Minecraft mc = Minecraft.getInstance();
        MultiBufferSource.BufferSource source = mc.renderBuffers().bufferSource();
        Boxes boxes = new Boxes(matrices.last(), source.getBuffer(THROUGH_WALLS),
                mc.gameRenderer.getMainCamera().position());
        Modules.drawBoxes(boxes, partialTicks);
        source.endBatch(THROUGH_WALLS);
    }

    /** An outline made of thin bars, plus a light fill. */
    public void box(AABB world, int rgb) {
        AABB b = world.move(-camera.x, -camera.y, -camera.z);
        fill(b, 0x28000000 | rgb);
        double distance = b.getCenter().length();
        double t = Math.max(0.01, Math.min(0.25, distance * 0.0016));
        int line = 0xE0000000 | rgb;
        for (int i = 0; i < 4; i++) {
            double y = (i & 1) == 0 ? b.minY : b.maxY;
            double z = (i & 2) == 0 ? b.minZ : b.maxZ;
            double x = (i & 1) == 0 ? b.minX : b.maxX;
            double y2 = (i & 2) == 0 ? b.minY : b.maxY;
            fill(new AABB(b.minX, y - t, z - t, b.maxX, y + t, z + t), line);
            fill(new AABB(x - t, b.minY, z - t, x + t, b.maxY, z + t), line);
            fill(new AABB(x - t, y2 - t, b.minZ, x + t, y2 + t, b.maxZ), line);
        }
    }

    private void fill(AABB b, int color) {
        float x1 = (float) b.minX, y1 = (float) b.minY, z1 = (float) b.minZ;
        float x2 = (float) b.maxX, y2 = (float) b.maxY, z2 = (float) b.maxZ;
        quad(color, x1, y1, z1, x2, y1, z1, x2, y1, z2, x1, y1, z2);
        quad(color, x1, y2, z1, x1, y2, z2, x2, y2, z2, x2, y2, z1);
        quad(color, x1, y1, z1, x1, y2, z1, x2, y2, z1, x2, y1, z1);
        quad(color, x1, y1, z2, x2, y1, z2, x2, y2, z2, x1, y2, z2);
        quad(color, x1, y1, z1, x1, y1, z2, x1, y2, z2, x1, y2, z1);
        quad(color, x2, y1, z1, x2, y2, z1, x2, y2, z2, x2, y1, z2);
    }

    private void quad(int color, float... p) {
        for (int i = 0; i < 12; i += 3) buffer.addVertex(pose, p[i], p[i + 1], p[i + 2]).setColor(color);
    }
}
