package com.aeldrin.teleportblock;

import com.aeldrin.teleportblock.hub.HubPass;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.Registries;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

// Компоненты предметов мода (2.3)
public class ModDataComponents {
    public static final DeferredRegister.DataComponents DATA_COMPONENTS =
            DeferredRegister.createDataComponents(Registries.DATA_COMPONENT_TYPE, TeleportBlockMod.MODID);

    // Пропуск хаба - см. HubPass. Синхронизируется с клиентом: клиенту он нужен для свечения своего
    // цвета, подсказки и для отмены использования предмета на стороне клиента.
    public static final DeferredHolder<DataComponentType<?>, DataComponentType<HubPass>> HUB_PASS =
            DATA_COMPONENTS.registerComponentType("hub_pass", builder -> builder
                    .persistent(HubPass.CODEC)
                    .networkSynchronized(HubPass.STREAM_CODEC));
}
