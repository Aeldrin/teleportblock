package com.aeldrin.teleportblock;

import net.minecraft.core.particles.ParticleType;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.core.registries.Registries;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

// Частицы мода (2.3)
public class ModParticles {
    public static final DeferredRegister<ParticleType<?>> PARTICLE_TYPES =
            DeferredRegister.create(Registries.PARTICLE_TYPE, TeleportBlockMod.MODID);

    // Слеза плачущего обсидиана, летящая от блока структуры к центру хаба.
    // Скорость частицы при спавне трактуется как смещение до цели (как у ванильной частицы портала):
    // частица появляется в (x, y, z) и долетает до (x + dx, y + dy, z + dz). См. client.HubTearParticle.
    public static final DeferredHolder<ParticleType<?>, SimpleParticleType> HUB_TEAR =
            PARTICLE_TYPES.register("hub_tear", () -> new SimpleParticleType(false));
}
