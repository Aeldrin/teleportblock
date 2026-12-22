package com.aeldrin.teleportblock.mixin.client;

import com.aeldrin.teleportblock.block.entity.TeleportBlockEntity;
import com.aeldrin.teleportblock.hub.HubStructure;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.CryingObsidianBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// Плачущий обсидиан в рамке собранного хаба (2.3) не капает слезами вниз, как обычно: каждая его
// слеза летит в центр хаба - с нижнего слоя вверх, с верхнего вниз, с боков внутрь. Частота -
// ванильная (раз в пять вызовов animateTick). Обсидиан вне хаба ведёт себя как в ванили.
@Mixin(CryingObsidianBlock.class)
public abstract class CryingObsidianBlockMixin {

    @Inject(method = "animateTick", at = @At("HEAD"), cancellable = true)
    private void teleportblock$tearsToHub(BlockState state, Level level, BlockPos pos, RandomSource random, CallbackInfo ci) {
        BlockPos hub = HubStructure.findActiveHub(level, pos);
        if (hub == null) return;
        ci.cancel();
        if (random.nextInt(5) == 0) {
            TeleportBlockEntity.spawnTearFrom(level, pos, Vec3.atCenterOf(hub), random);
        }
    }
}
