package com.aeldrin.teleportblock.client;

import com.aeldrin.teleportblock.ModBlockEntities;
import com.aeldrin.teleportblock.ModParticles;
import com.aeldrin.teleportblock.TeleportBlockMod;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.event.RegisterParticleProvidersEvent;
import net.neoforged.neoforge.client.event.RegisterRenderBuffersEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;

// Клиентские события шины мода (2.3). Шину FML выбирает сам: оба события - события мода (IModBusEvent)
@EventBusSubscriber(modid = TeleportBlockMod.MODID, value = Dist.CLIENT)
public final class ClientModEvents {

    private ClientModEvents() {}

    // Карусель выбора линка в хабе - поверх строки действий
    @SubscribeEvent
    public static void onRegisterGuiLayers(RegisterGuiLayersEvent event) {
        event.registerAbove(VanillaGuiLayers.OVERLAY_MESSAGE, HubSelectionClient.LAYER_ID, HubSelectionClient::renderHud);
    }

    // Пульсирующие прожилки рамки хаба - рендерер центрального блока
    @SubscribeEvent
    public static void onRegisterRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerBlockEntityRenderer(ModBlockEntities.TELEPORT_BLOCK_ENTITY.get(), HubVeinsRenderer::new);
    }

    // Маска прожилок строится из текстуры плачущего обсидиана - пересобрать при смене ресурсов
    @SubscribeEvent
    public static void onRegisterReloadListeners(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener(HubVeinsRenderer.reloadListener());
    }

    // Слёзы, летящие от рамки хаба к центру
    @SubscribeEvent
    public static void onRegisterParticles(RegisterParticleProvidersEvent event) {
        event.registerSpriteSet(ModParticles.HUB_TEAR.get(), HubTearParticle.Provider::new);
    }

    // Свечение пропуска хаба своим цветом
    @SubscribeEvent
    public static void onRegisterRenderBuffers(RegisterRenderBuffersEvent event) {
        PassGlint.registerBuffers(event);
    }
}
