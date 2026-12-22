package com.aeldrin.teleportblock.client;

import com.aeldrin.teleportblock.TeleportBlockMod;
import com.aeldrin.teleportblock.block.TeleportBlock;
import com.aeldrin.teleportblock.block.entity.TeleportBlockEntity;
import com.aeldrin.teleportblock.hub.HubStructure;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.InputStream;

// Прожилки рамки хаба (2.3): по плачущему обсидиану собранного хаба медленно, как у призмарина,
// пульсируют его же светлые прожилки - волной от краёв рамки к центру, будто сила стекает в хаб.
//
// Как это сделано:
//   - Маска прожилок строится из текстуры плачущего обсидиана, которая сейчас загружена в игре
//     (ванильной или из ресурспака): остаются только самые яркие пиксели, остальное чёрное.
//     Своей копии ванильной текстуры в моде нет, а с ресурспаком прожилки совпадут с его рисунком.
//     Маска пересобирается при перезагрузке ресурсов (F3+T, смена ресурспака).
//   - Рендерер центрального блока рисует поверх каждой видимой грани каждого блока рамки
//     светящийся слой (тип отрисовки "глаза паука": аддитивный и всегда яркий). Яркость
//     слоя - волна по времени и расстоянию до центра. Развёртка текстуры на гранях - та же, что у
//     ванильного куба, поэтому прожилки ложатся ровно на рисунок блока.
//   - Не больше 66 блоков x 6 граней на хаб, скрытые грани (вплотную к непрозрачному блоку)
//     пропускаются - это несколько сотен квадов, на производительности не сказывается.
public class HubVeinsRenderer implements BlockEntityRenderer<TeleportBlockEntity> {

    private static final ResourceLocation SOURCE =
            ResourceLocation.withDefaultNamespace("textures/block/crying_obsidian.png");
    private static final ResourceLocation MASK =
            ResourceLocation.fromNamespaceAndPath(TeleportBlockMod.MODID, "dynamic/hub_veins");

    // Яркость слоя: минимум и размах пульсации (0..1 от цвета прожилок)
    private static final float MIN_GLOW = 0.10f;
    private static final float GLOW_RANGE = 0.45f;
    // Скорость волны (радиан в секунду) и её "плотность" по расстоянию до центра
    private static final float WAVE_SPEED = 2.2f;
    private static final float WAVE_DENSITY = 1.1f;
    // Насколько слой отодвинут от грани, чтобы не мерцать с ней
    private static final float EPSILON = 0.002f;

    private static final Logger LOGGER = LoggerFactory.getLogger(HubVeinsRenderer.class);

    private static boolean maskDirty = true;
    private static boolean maskReady = false;

    // Углы и развёртка граней куба - как у ванильной модели блока (BlockElement.uvsByFace).
    // Порядок вершин выбран так, чтобы грань смотрела наружу (иначе её отсечёт отбраковка граней).
    private static final float[][][] FACE_VERTICES = new float[6][4][5];

    static {
        for (Direction direction : Direction.values()) {
            float[][] corners = corners(direction);
            float[] a = corners[0];
            float[] b = corners[1];
            float[] c = corners[2];
            // Нормаль по порядку вершин: (b - a) x (c - b); если смотрит внутрь - разворачиваем
            float nx = (b[1] - a[1]) * (c[2] - b[2]) - (b[2] - a[2]) * (c[1] - b[1]);
            float ny = (b[2] - a[2]) * (c[0] - b[0]) - (b[0] - a[0]) * (c[2] - b[2]);
            float nz = (b[0] - a[0]) * (c[1] - b[1]) - (b[1] - a[1]) * (c[0] - b[0]);
            boolean outward = nx * direction.getStepX() + ny * direction.getStepY() + nz * direction.getStepZ() > 0;
            for (int i = 0; i < 4; i++) {
                float[] corner = corners[outward ? i : 3 - i];
                float x = corner[0];
                float y = corner[1];
                float z = corner[2];
                float[] uv = uv(direction, x, y, z);
                FACE_VERTICES[direction.ordinal()][i] = new float[]{
                        x + direction.getStepX() * EPSILON,
                        y + direction.getStepY() * EPSILON,
                        z + direction.getStepZ() * EPSILON,
                        uv[0], uv[1]};
            }
        }
    }

    // 4 угла грани по кругу
    private static float[][] corners(Direction direction) {
        return switch (direction) {
            case DOWN -> new float[][]{{0, 0, 0}, {1, 0, 0}, {1, 0, 1}, {0, 0, 1}};
            case UP -> new float[][]{{0, 1, 0}, {1, 1, 0}, {1, 1, 1}, {0, 1, 1}};
            case NORTH -> new float[][]{{0, 0, 0}, {1, 0, 0}, {1, 1, 0}, {0, 1, 0}};
            case SOUTH -> new float[][]{{0, 0, 1}, {1, 0, 1}, {1, 1, 1}, {0, 1, 1}};
            case WEST -> new float[][]{{0, 0, 0}, {0, 0, 1}, {0, 1, 1}, {0, 1, 0}};
            case EAST -> new float[][]{{1, 0, 0}, {1, 0, 1}, {1, 1, 1}, {1, 1, 0}};
        };
    }

    // Развёртка ванильного куба: координата на грани -> u, v (0..1)
    private static float[] uv(Direction direction, float x, float y, float z) {
        return switch (direction) {
            case DOWN -> new float[]{x, 1 - z};
            case UP -> new float[]{x, z};
            case NORTH -> new float[]{1 - x, 1 - y};
            case SOUTH -> new float[]{x, 1 - y};
            case WEST -> new float[]{z, 1 - y};
            case EAST -> new float[]{1 - z, 1 - y};
        };
    }

    public HubVeinsRenderer(BlockEntityRendererProvider.Context context) {
    }

    // Перезагрузка ресурсов: маску пересоберём при следующей отрисовке
    public static ResourceManagerReloadListener reloadListener() {
        return (ResourceManager manager) -> maskDirty = true;
    }

    @Override
    public void render(TeleportBlockEntity be, float partialTick, PoseStack poseStack, MultiBufferSource buffers,
                       int packedLight, int packedOverlay) {
        BlockState state = be.getBlockState();
        Level level = be.getLevel();
        if (level == null || !state.hasProperty(TeleportBlock.HUB) || !state.getValue(TeleportBlock.HUB)) return;
        if (!ensureMask()) return;

        VertexConsumer consumer = buffers.getBuffer(RenderType.eyes(MASK));
        PoseStack.Pose pose = poseStack.last();
        BlockPos center = be.getBlockPos();
        float time = (level.getGameTime() + partialTick) / 20f;
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        BlockPos.MutableBlockPos neighbor = new BlockPos.MutableBlockPos();

        for (int i = 0; i < HubStructure.REQUIRED; i++) {
            BlockPos offset = HubStructure.offset(i);
            cursor.setWithOffset(center, offset);
            if (!level.getBlockState(cursor).is(Blocks.CRYING_OBSIDIAN)) continue;

            // Волна бежит от краёв к центру: фаза растёт с расстоянием
            float distance = Mth.sqrt((float) offset.distSqr(BlockPos.ZERO));
            float wave = 0.5f + 0.5f * Mth.sin(time * WAVE_SPEED + distance * WAVE_DENSITY);
            int glow = Mth.clamp(Math.round((MIN_GLOW + GLOW_RANGE * wave * wave) * 255f), 0, 255);

            for (Direction direction : Direction.values()) {
                neighbor.setWithOffset(cursor, direction);
                if (level.getBlockState(neighbor).isSolidRender(level, neighbor)) continue;
                float[][] face = FACE_VERTICES[direction.ordinal()];
                for (float[] v : face) {
                    consumer.addVertex(pose, offset.getX() + v[0], offset.getY() + v[1], offset.getZ() + v[2])
                            .setColor(glow, glow, glow, 255)
                            .setUv(v[3], v[4])
                            .setOverlay(OverlayTexture.NO_OVERLAY)
                            .setLight(LightTexture.FULL_BRIGHT)
                            .setNormal(pose, direction.getStepX(), direction.getStepY(), direction.getStepZ());
                }
            }
        }
    }

    // Рамка хаба выходит за блок на 3 во все стороны - иначе рендерер отсекался бы, как только сам
    // центральный блок уходит из поля зрения
    @Override
    public AABB getRenderBoundingBox(TeleportBlockEntity be) {
        BlockState state = be.getBlockState();
        if (state.hasProperty(TeleportBlock.HUB) && state.getValue(TeleportBlock.HUB)) {
            return new AABB(be.getBlockPos()).inflate(HubStructure.RADIUS + 0.1);
        }
        return new AABB(be.getBlockPos());
    }

    // Маска прожилок: самые яркие пиксели текстуры плачущего обсидиана, остальное чёрное (при
    // аддитивном смешивании чёрный ничего не добавляет). Берётся первый квадратный кадр текстуры.
    private static boolean ensureMask() {
        if (!maskDirty) return maskReady;
        maskDirty = false;
        maskReady = false;
        Minecraft mc = Minecraft.getInstance();
        try (InputStream in = mc.getResourceManager().open(SOURCE); NativeImage source = NativeImage.read(in)) {
            int size = Math.min(source.getWidth(), source.getHeight());
            float max = 0f;
            float[] luminance = new float[size * size];
            for (int y = 0; y < size; y++) {
                for (int x = 0; x < size; x++) {
                    int abgr = source.getPixelRGBA(x, y);
                    float lum = (abgr >>> 24) == 0 ? 0f
                            : 0.299f * (abgr & 0xFF) + 0.587f * ((abgr >> 8) & 0xFF) + 0.114f * ((abgr >> 16) & 0xFF);
                    luminance[y * size + x] = lum;
                    max = Math.max(max, lum);
                }
            }
            float threshold = max * 0.5f;
            NativeImage mask = new NativeImage(size, size, true);
            for (int y = 0; y < size; y++) {
                for (int x = 0; x < size; x++) {
                    float lum = luminance[y * size + x];
                    int out = 0xFF000000;
                    if (max > 0f && lum >= threshold) {
                        // Чем ярче пиксель прожилки, тем сильнее он светится
                        float k = 0.55f + 0.45f * (lum - threshold) / Math.max(1f, max - threshold);
                        int abgr = source.getPixelRGBA(x, y);
                        int r = Math.round((abgr & 0xFF) * k);
                        int g = Math.round(((abgr >> 8) & 0xFF) * k);
                        int b = Math.round(((abgr >> 16) & 0xFF) * k);
                        out = 0xFF000000 | (b << 16) | (g << 8) | r;
                    }
                    mask.setPixelRGBA(x, y, out);
                }
            }
            mc.getTextureManager().register(MASK, new DynamicTexture(mask));
            maskReady = true;
        } catch (Exception e) {
            LOGGER.warn("Teleport Block: could not build hub vein mask from {}", SOURCE, e);
        }
        return maskReady;
    }
}
