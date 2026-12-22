package com.aeldrin.teleportblock.client;

import com.aeldrin.teleportblock.TeleportBlockMod;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.client.event.RegisterRenderBuffersEvent;

// Свечение пропуска хаба (2.3): то же "зачарованное" свечение, что у ванильных предметов, но со
// своей текстурой другого оттенка (textures/misc/hub_pass_glint.png - её можно перекрасить).
// Это копии ванильных типов отрисовки свечения (RenderType.glint / glintTranslucent / entityGlint /
// entityGlintDirect) с другой текстурой. Подменяет их ItemRendererMixin - только для предметов
// с компонентом пропуска.
// Типы зарегистрированы как постоянные буферы (RegisterRenderBuffersEvent): ванильное свечение
// рисуется одновременно с самим предметом (VertexMultiConsumer пишет в оба буфера сразу), и без
// постоянного буфера второй запрос общего буфера оборвал бы первый.
public final class PassGlint {

    public static final ResourceLocation TEXTURE =
            ResourceLocation.fromNamespaceAndPath(TeleportBlockMod.MODID, "textures/misc/hub_pass_glint.png");

    public static final RenderType GLINT = RenderType.create(
            "teleportblock_pass_glint",
            DefaultVertexFormat.POSITION_TEX,
            VertexFormat.Mode.QUADS,
            1536,
            RenderType.CompositeState.builder()
                    .setShaderState(RenderStateShard.RENDERTYPE_GLINT_SHADER)
                    .setTextureState(new RenderStateShard.TextureStateShard(TEXTURE, true, false))
                    .setWriteMaskState(RenderStateShard.COLOR_WRITE)
                    .setCullState(RenderStateShard.NO_CULL)
                    .setDepthTestState(RenderStateShard.EQUAL_DEPTH_TEST)
                    .setTransparencyState(RenderStateShard.GLINT_TRANSPARENCY)
                    .setTexturingState(RenderStateShard.GLINT_TEXTURING)
                    .createCompositeState(false));

    public static final RenderType GLINT_TRANSLUCENT = RenderType.create(
            "teleportblock_pass_glint_translucent",
            DefaultVertexFormat.POSITION_TEX,
            VertexFormat.Mode.QUADS,
            1536,
            RenderType.CompositeState.builder()
                    .setShaderState(RenderStateShard.RENDERTYPE_GLINT_TRANSLUCENT_SHADER)
                    .setTextureState(new RenderStateShard.TextureStateShard(TEXTURE, true, false))
                    .setWriteMaskState(RenderStateShard.COLOR_WRITE)
                    .setCullState(RenderStateShard.NO_CULL)
                    .setDepthTestState(RenderStateShard.EQUAL_DEPTH_TEST)
                    .setTransparencyState(RenderStateShard.GLINT_TRANSPARENCY)
                    .setTexturingState(RenderStateShard.GLINT_TEXTURING)
                    .setOutputState(RenderStateShard.ITEM_ENTITY_TARGET)
                    .createCompositeState(false));

    public static final RenderType ENTITY_GLINT = RenderType.create(
            "teleportblock_pass_entity_glint",
            DefaultVertexFormat.POSITION_TEX,
            VertexFormat.Mode.QUADS,
            1536,
            RenderType.CompositeState.builder()
                    .setShaderState(RenderStateShard.RENDERTYPE_ENTITY_GLINT_SHADER)
                    .setTextureState(new RenderStateShard.TextureStateShard(TEXTURE, true, false))
                    .setWriteMaskState(RenderStateShard.COLOR_WRITE)
                    .setCullState(RenderStateShard.NO_CULL)
                    .setDepthTestState(RenderStateShard.EQUAL_DEPTH_TEST)
                    .setTransparencyState(RenderStateShard.GLINT_TRANSPARENCY)
                    .setOutputState(RenderStateShard.ITEM_ENTITY_TARGET)
                    .setTexturingState(RenderStateShard.ENTITY_GLINT_TEXTURING)
                    .createCompositeState(false));

    public static final RenderType ENTITY_GLINT_DIRECT = RenderType.create(
            "teleportblock_pass_entity_glint_direct",
            DefaultVertexFormat.POSITION_TEX,
            VertexFormat.Mode.QUADS,
            1536,
            RenderType.CompositeState.builder()
                    .setShaderState(RenderStateShard.RENDERTYPE_ENTITY_GLINT_DIRECT_SHADER)
                    .setTextureState(new RenderStateShard.TextureStateShard(TEXTURE, true, false))
                    .setWriteMaskState(RenderStateShard.COLOR_WRITE)
                    .setCullState(RenderStateShard.NO_CULL)
                    .setDepthTestState(RenderStateShard.EQUAL_DEPTH_TEST)
                    .setTransparencyState(RenderStateShard.GLINT_TRANSPARENCY)
                    .setTexturingState(RenderStateShard.ENTITY_GLINT_TEXTURING)
                    .createCompositeState(false));

    private PassGlint() {}

    public static void registerBuffers(RegisterRenderBuffersEvent event) {
        event.registerRenderBuffer(GLINT);
        event.registerRenderBuffer(GLINT_TRANSLUCENT);
        event.registerRenderBuffer(ENTITY_GLINT);
        event.registerRenderBuffer(ENTITY_GLINT_DIRECT);
    }
}
