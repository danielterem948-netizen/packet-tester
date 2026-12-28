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

    /** A thin line from the middle of your screen to a spot in the world. */
    public void tracer(Vec3 target, int rgb) {
        var view = Minecraft.getInstance().gameRenderer.getMainCamera();
        Vec3 from = Vec3.directionFromRotation(view.xRot(), view.yRot()).scale(10);
        Vec3 to = target.subtract(camera);
        Vec3 side = to.subtract(from).cross(from);
        if (side.lengthSqr() < 1.0E-6) return;
        side = side.normalize();
        // Wider when farther away, so it looks the same width the whole way.
        Vec3 a = side.scale(from.length() * 0.0011);
        Vec3 b = side.scale(Math.max(0.002, to.length() * 0.0011));
        quad(0xD0000000 | rgb,
                (float) (from.x - a.x), (float) (from.y - a.y), (float) (from.z - a.z),
                (float) (from.x + a.x), (float) (from.y + a.y), (float) (from.z + a.z),
                (float) (to.x + b.x), (float) (to.y + b.y), (float) (to.z + b.z),
                (float) (to.x - b.x), (float) (to.y - b.y), (float) (to.z - b.z));
    }

    /** Just the letters the chunk markers need: 4 wide, 5 tall, one number per row. */
    private static int[] letter(char c) {
        return switch (c) {
            case 'L' -> new int[] {0b1000, 0b1000, 0b1000, 0b1000, 0b1111};
            case 'O' -> new int[] {0b0110, 0b1001, 0b1001, 0b1001, 0b0110};
            case 'A' -> new int[] {0b0110, 0b1001, 0b1111, 0b1001, 0b1001};
            case 'D' -> new int[] {0b1110, 0b1001, 0b1001, 0b1001, 0b1110};
            case 'E' -> new int[] {0b1111, 0b1000, 0b1110, 0b1000, 0b1111};
            case 'N' -> new int[] {0b1001, 0b1101, 0b1011, 0b1001, 0b1001};
            case 'T' -> new int[] {0b1110, 0b0100, 0b0100, 0b0100, 0b0100};
            case '?' -> new int[] {0b1110, 0b0010, 0b0100, 0b0000, 0b0100};
            default -> new int[5];
        };
    }

    /** A small sign that always faces you. */
    public void sign(Vec3 spot, String text, int rgb, double size) {
        var view = Minecraft.getInstance().gameRenderer.getMainCamera();
        Vec3 right = Vec3.directionFromRotation(0, view.yRot() + 90);
        Vec3 up = Vec3.directionFromRotation(view.xRot() - 90, view.yRot());
        Vec3 base = spot.subtract(camera);
        double pixel = Math.max(0.04, base.length() * 0.0022) * size;
        double half = (text.length() * 5 - 1) / 2.0;
        rect(base, right, up, -half - 3, -3, half + 3, 8, pixel, 0xE00D1117);
        rect(base, right, up, -half - 3, -4, half + 3, -3, pixel, 0xFF000000 | rgb);
        for (int i = 0; i < text.length(); i++) {
            int[] rows = letter(text.charAt(i));
            for (int row = 0; row < 5; row++) {
                for (int col = 0; col < 4; col++) {
                    if ((rows[row] >> (3 - col) & 1) == 0) continue;
                    double px = i * 5 + col - half;
                    rect(base, right, up, px, 4 - row, px + 1, 5 - row, pixel, 0xFF000000 | rgb);
                }
            }
        }
    }

    private void rect(Vec3 base, Vec3 right, Vec3 up, double x1, double y1, double x2, double y2, double pixel,
            int color) {
        Vec3 low = base.add(up.scale(y1 * pixel));
        Vec3 high = base.add(up.scale(y2 * pixel));
        Vec3 a = right.scale(x1 * pixel);
        Vec3 b = right.scale(x2 * pixel);
        quad(color,
                (float) (low.x + a.x), (float) (low.y + a.y), (float) (low.z + a.z),
                (float) (low.x + b.x), (float) (low.y + b.y), (float) (low.z + b.z),
                (float) (high.x + b.x), (float) (high.y + b.y), (float) (high.z + b.z),
                (float) (high.x + a.x), (float) (high.y + a.y), (float) (high.z + a.z));
    }

    /** Pixel hearts as {row, first column, column after the last}. */
    private static final int[][] HEART_EDGE = {{0, 2, 4}, {0, 5, 7}, {1, 1, 8}, {2, 0, 9}, {3, 0, 9}, {4, 1, 8},
            {5, 2, 7}, {6, 3, 6}, {7, 4, 5}};
    private static final int[][] HEART_FILL = {{1, 2, 4}, {1, 5, 7}, {2, 1, 8}, {3, 1, 8}, {4, 2, 7}, {5, 3, 6},
            {6, 4, 5}};
    private static final int HEART_STEP = 8;
    private static final int HEARTS_PER_ROW = 10;

    /** Rows of hearts that always face you. The spot is the bottom middle of the lowest row. */
    public void hearts(Vec3 spot, float health, float max, float extra, double size) {
        var view = Minecraft.getInstance().gameRenderer.getMainCamera();
        Vec3 right = Vec3.directionFromRotation(0, view.yRot() + 90);
        Vec3 up = Vec3.directionFromRotation(view.xRot() - 90, view.yRot());
        Vec3 base = spot.subtract(camera);
        // Stops shrinking after a while so you can still read it from far away.
        double pixel = Math.max(0.014, base.length() * 0.0016) * size;
        int normal = Math.min(30, (int) Math.ceil(Math.max(max, health) / 2));
        int gold = Math.min(10, (int) Math.ceil(extra / 2));
        int total = normal + gold;
        for (int i = 0; i < total; i++) {
            int row = i / HEARTS_PER_ROW;
            int inRow = Math.min(HEARTS_PER_ROW, total - row * HEARTS_PER_ROW);
            double left = i % HEARTS_PER_ROW * HEART_STEP - (inRow * HEART_STEP + 1) / 2.0;
            double bottom = row * 9;
            float amount = i < normal ? health - i * 2 : extra - (i - normal) * 2;
            heart(HEART_EDGE, base, right, up, left, bottom, pixel, 9, 0xFF14090C);
            heart(HEART_FILL, base, right, up, left, bottom, pixel, 9, 0xFF45282C);
            // Anything over one point fills the heart, like the normal health bar.
            if (amount > 0) {
                heart(HEART_FILL, base, right, up, left, bottom, pixel, amount > 1 ? 9 : 5,
                        i < normal ? 0xFFFF2B2B : 0xFFFFC72B);
            }
        }
    }

    private void heart(int[][] runs, Vec3 base, Vec3 right, Vec3 up, double left, double bottom, double pixel,
            int cut, int color) {
        for (int[] run : runs) {
            int end = Math.min(run[2], cut);
            if (end <= run[1]) continue;
            Vec3 low = base.add(up.scale((bottom + 7 - run[0]) * pixel));
            Vec3 high = low.add(up.scale(pixel));
            Vec3 a = right.scale((left + run[1]) * pixel);
            Vec3 b = right.scale((left + end) * pixel);
            quad(color,
                    (float) (low.x + a.x), (float) (low.y + a.y), (float) (low.z + a.z),
                    (float) (low.x + b.x), (float) (low.y + b.y), (float) (low.z + b.z),
                    (float) (high.x + b.x), (float) (high.y + b.y), (float) (high.z + b.z),
                    (float) (high.x + a.x), (float) (high.y + a.y), (float) (high.z + a.z));
        }
    }

    /** An outline made of thin bars, plus a light fill if you want it. */
    public void box(AABB world, int rgb, boolean filled) {
        AABB b = world.move(-camera.x, -camera.y, -camera.z);
        if (filled) fill(b, 0x28000000 | rgb);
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
