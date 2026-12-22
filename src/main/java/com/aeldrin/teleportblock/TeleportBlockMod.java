package com.aeldrin.teleportblock;

import com.aeldrin.teleportblock.advancement.ModAdvancements;
import com.aeldrin.teleportblock.client.TeleportBlockConfigScreen;
import com.aeldrin.teleportblock.compat.ponder.TeleportBlockPonderPlugin;
import com.aeldrin.teleportblock.hub.HubPassEvents;
import net.createmod.ponder.foundation.PonderIndex;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig.Type;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.common.NeoForge;

@Mod(TeleportBlockMod.MODID)
public class TeleportBlockMod {
    public static final String MODID = "teleportblock";

    public TeleportBlockMod(IEventBus modEventBus, ModContainer modContainer) {
        // Настройки 2.1: у каждой среды ровно один файл (подробности в ModConfig).
        // Выделенный сервер - серверные настройки; клиент - настройки одиночной игры и экран
        // настроек в списке модов. TeleportBlockConfigScreen - клиентский класс, поэтому
        // вызывается только под проверкой Dist.CLIENT (на сервере он даже не загружается).
        if (net.neoforged.fml.loading.FMLEnvironment.dist.isDedicatedServer()) {
            modContainer.registerConfig(Type.COMMON, ModConfig.SERVER.spec, "teleportblock-server.toml");
        } else {
            modContainer.registerConfig(Type.COMMON, ModConfig.SINGLEPLAYER.spec, "teleportblock-singleplayer.toml");
            TeleportBlockConfigScreen.register(modContainer);
        }
        ModBlocks.BLOCKS.register(modEventBus);
        ModItems.ITEMS.register(modEventBus);
        ModBlockEntities.BLOCK_ENTITIES.register(modEventBus);
        ModAdvancements.register(modEventBus);
        ModMapDecorations.MAP_DECORATION_TYPES.register(modEventBus);
        ModStats.CUSTOM_STATS.register(modEventBus);
        ModSounds.SOUND_EVENTS.register(modEventBus);
        // Хаб (2.3): компонент пропуска и пакеты выбора линка
        ModDataComponents.DATA_COMPONENTS.register(modEventBus);
        ModParticles.PARTICLE_TYPES.register(modEventBus);
        modEventBus.addListener(com.aeldrin.teleportblock.network.ModNetwork::register);
            modEventBus.addListener((net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent event) -> {
                event.enqueueWork(ModStats::init);
            });

        modEventBus.addListener(ModEventHandlers::onCreativeTab);
        NeoForge.EVENT_BUS.addListener(GameEventHandlers::onExplosion);
        NeoForge.EVENT_BUS.addListener(ModEventHandlers::onPlayerLoggedOut);
        NeoForge.EVENT_BUS.addListener(ModEventHandlers::onPlayerTick);
        NeoForge.EVENT_BUS.addListener(ModEventHandlers::onServerStopped);
        // Пропуск хаба (2.3): привязка Shift+ПКМ по хабу и запрет использования предмета-пропуска
        NeoForge.EVENT_BUS.addListener(HubPassEvents::onRightClickBlock);
        NeoForge.EVENT_BUS.addListener(HubPassEvents::onRightClickItem);
        NeoForge.EVENT_BUS.addListener(HubPassEvents::onEntityInteract);
        NeoForge.EVENT_BUS.addListener(HubPassEvents::onEntityInteractSpecific);
        NeoForge.EVENT_BUS.addListener(HubPassEvents::onUseItemStart);
        NeoForge.EVENT_BUS.addListener(HubPassEvents::onFuelBurnTime);

        modEventBus.addListener((FMLClientSetupEvent event) -> {
            // Ponder встроен в Create (jar-in-jar), в наш мод - нет (compileOnly). Без проверки
            // isLoaded("ponder") клиент БЕЗ Create падал при загрузке: PonderIndex и
            // TeleportBlockPonderPlugin (реализует интерфейс Ponder) не находились.
            if (net.neoforged.fml.loading.FMLEnvironment.dist == Dist.CLIENT
                    && net.neoforged.fml.ModList.get().isLoaded("ponder")) {
                PonderIndex.addPlugin(new TeleportBlockPonderPlugin());
            }
        });
    }
}