package com.aeldrin.teleportblock.mixin.client;

import com.aeldrin.teleportblock.client.PassGlint;
import com.aeldrin.teleportblock.hub.HubPass;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.SheetedDecalTextureGenerator;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexMultiConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.Sheets;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

// Свечение пропуска хаба (2.3) своим цветом. ItemRenderer.render запоминает, что сейчас рисуется
// пропуск, а статические getFoilBuffer* (их вызывает render, в том числе через особые рендереры
// предметов вроде щита) на это время отдают буферы PassGlint вместо ванильного свечения.
// Всё происходит в потоке отрисовки, поэтому хватает простого статического поля.
@Mixin(ItemRenderer.class)
public abstract class ItemRendererMixin {

    // Стек "рисуется ли пропуск" по уровням вложенности: внутри одного предмета может рисоваться
    // другой (особые рендереры). Младший бит - текущий уровень.
    @Unique
    private static long teleportblock$passBits = 0L;

    @Unique
    private static boolean teleportblock$isPass() {
        return (teleportblock$passBits & 1L) != 0L;
    }

    @Inject(method = "render(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemDisplayContext;ZLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;IILnet/minecraft/client/resources/model/BakedModel;)V",
            at = @At("HEAD"))
    private void teleportblock$beginRender(ItemStack stack, ItemDisplayContext context, boolean leftHand, PoseStack poseStack,
                                           MultiBufferSource buffer, int light, int overlay, BakedModel model, CallbackInfo ci) {
        teleportblock$passBits = (teleportblock$passBits << 1) | (HubPass.isPass(stack) ? 1L : 0L);
    }

    @Inject(method = "render(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemDisplayContext;ZLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;IILnet/minecraft/client/resources/model/BakedModel;)V",
            at = @At("RETURN"))
    private void teleportblock$endRender(ItemStack stack, ItemDisplayContext context, boolean leftHand, PoseStack poseStack,
                                         MultiBufferSource buffer, int light, int overlay, BakedModel model, CallbackInfo ci) {
        teleportblock$passBits >>>= 1;
    }

    @Inject(method = "getFoilBuffer", at = @At("HEAD"), cancellable = true)
    private static void teleportblock$foil(MultiBufferSource buffer, RenderType renderType, boolean isItem, boolean glint,
                                           CallbackInfoReturnable<VertexConsumer> cir) {
        if (!glint || !teleportblock$isPass()) return;
        RenderType passGlint = Minecraft.useShaderTransparency() && renderType == Sheets.translucentItemSheet()
                ? PassGlint.GLINT_TRANSLUCENT
                : isItem ? PassGlint.GLINT : PassGlint.ENTITY_GLINT;
        cir.setReturnValue(VertexMultiConsumer.create(buffer.getBuffer(passGlint), buffer.getBuffer(renderType)));
    }

    @Inject(method = "getFoilBufferDirect", at = @At("HEAD"), cancellable = true)
    private static void teleportblock$foilDirect(MultiBufferSource buffer, RenderType renderType, boolean noEntity, boolean withGlint,
                                                 CallbackInfoReturnable<VertexConsumer> cir) {
        if (!withGlint || !teleportblock$isPass()) return;
        RenderType passGlint = noEntity ? PassGlint.GLINT : PassGlint.ENTITY_GLINT_DIRECT;
        cir.setReturnValue(VertexMultiConsumer.create(buffer.getBuffer(passGlint), buffer.getBuffer(renderType)));
    }

    @Inject(method = "getCompassFoilBuffer", at = @At("HEAD"), cancellable = true)
    private static void teleportblock$compassFoil(MultiBufferSource buffer, RenderType renderType, PoseStack.Pose pose,
                                                  CallbackInfoReturnable<VertexConsumer> cir) {
        if (!teleportblock$isPass()) return;
        cir.setReturnValue(VertexMultiConsumer.create(
                new SheetedDecalTextureGenerator(buffer.getBuffer(PassGlint.GLINT), pose, 0.0078125F),
                buffer.getBuffer(renderType)));
    }
}
