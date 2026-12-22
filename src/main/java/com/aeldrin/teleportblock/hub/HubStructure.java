package com.aeldrin.teleportblock.hub;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;

import java.util.ArrayList;
import java.util.List;

// Структура хаба (2.3): куб 7x7x7, Teleport Block в центре на 4-м слое снизу.
// Проверяются только 66 позиций плачущего обсидиана, всё остальное внутри и вокруг куба может
// быть чем угодно (в том числе воздухом):
//   слои 1 и 7 (dy = -3 и +3) - "X" из двух диагоналей по 7 блоков, по 13 блоков на слой;
//   слои 2, 3, 5, 6           - только 4 угловые колонны, по 4 блока на слой;
//   слой 4 (dy = 0)           - периметр квадрата 7x7, 24 блока.
// 13 + 13 + 16 + 24 = 66. Шаблон симметричен при повороте на 90 градусов, поэтому ориентация
// не проверяется. Смещения считаются один раз и хранятся константой.
// Над центральным блоком при этом всегда не больше 2 свободных блоков: центр 7-го слоя (dy = +3)
// входит в "X" и обязан быть обсидианом - отсюда режим "ползком" при низком потолке (см. TeleportBlock).
public final class HubStructure {

    public static final int RADIUS = 3;

    private static final BlockPos[] OFFSETS = buildOffsets();

    public static final int REQUIRED = OFFSETS.length;

    private HubStructure() {}

    private static BlockPos[] buildOffsets() {
        List<BlockPos> list = new ArrayList<>();
        for (int dy = -RADIUS; dy <= RADIUS; dy++) {
            for (int dx = -RADIUS; dx <= RADIUS; dx++) {
                for (int dz = -RADIUS; dz <= RADIUS; dz++) {
                    if (isRequired(dx, dy, dz)) {
                        list.add(new BlockPos(dx, dy, dz));
                    }
                }
            }
        }
        return list.toArray(new BlockPos[0]);
    }

    private static boolean isRequired(int dx, int dy, int dz) {
        int ax = Math.abs(dx);
        int az = Math.abs(dz);
        if (Math.abs(dy) == RADIUS) {
            // Верх и низ: две диагонали
            return ax == az;
        }
        if (dy == 0) {
            // Середина: периметр
            return Math.max(ax, az) == RADIUS;
        }
        // Остальные слои: угловые колонны
        return ax == RADIUS && az == RADIUS;
    }

    // Собран ли хаб вокруг center. Выход на первом же несовпадении: у обычного блока без
    // структуры проверка заканчивается после одного-двух getBlockState.
    // Соседний чанк (структура может заходить в него на 3 блока) при необходимости загружается.
    // Из тикера проверка идёт только в тикающем чанке - его соседи и так загружены. При телепорте
    // в далёкий хаб его чанки грузятся в любом случае (туда прилетает игрок), а без загрузки соседа
    // целый хаб на границе чанков считался бы сломанным.
    public static boolean isComplete(Level level, BlockPos center) {
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        for (BlockPos offset : OFFSETS) {
            cursor.setWithOffset(center, offset);
            if (!level.getBlockState(cursor).is(Blocks.CRYING_OBSIDIAN)) {
                return false;
            }
        }
        return true;
    }

    // Смещение i-го блока структуры (0 <= i < REQUIRED) - для отрисовки прожилок (HubVeinsRenderer)
    public static BlockPos offset(int index) {
        return OFFSETS[index];
    }

    // Центр собранного хаба, частью рамки которого является блок pos, или null.
    // До 66 getBlockState - вызывается только для плачущего обсидиана в редкие моменты, когда он
    // хочет пустить слезу (CryingObsidianBlockMixin), так что это дёшево.
    public static @org.jetbrains.annotations.Nullable BlockPos findActiveHub(Level level, BlockPos pos) {
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        for (BlockPos offset : OFFSETS) {
            cursor.set(pos.getX() - offset.getX(), pos.getY() - offset.getY(), pos.getZ() - offset.getZ());
            net.minecraft.world.level.block.state.BlockState state = level.getBlockState(cursor);
            if (state.getBlock() instanceof com.aeldrin.teleportblock.block.TeleportBlock
                    && state.getValue(com.aeldrin.teleportblock.block.TeleportBlock.HUB)) {
                return cursor.immutable();
            }
        }
        return null;
    }

    // Случайное смещение одного из 66 блоков структуры (клиент: откуда летят слёзы к хабу)
    public static BlockPos randomOffset(net.minecraft.util.RandomSource random) {
        return OFFSETS[random.nextInt(OFFSETS.length)];
    }

    // Позиции, где обсидиана не хватает (для подсветки при сборке)
    public static List<BlockPos> missing(Level level, BlockPos center) {
        List<BlockPos> result = new ArrayList<>();
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        for (BlockPos offset : OFFSETS) {
            cursor.setWithOffset(center, offset);
            if (!level.getBlockState(cursor).is(Blocks.CRYING_OBSIDIAN)) {
                result.add(cursor.immutable());
            }
        }
        return result;
    }

    // Сколько обязательных блоков уже стоит на месте
    public static int countPresent(Level level, BlockPos center) {
        int count = 0;
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        for (BlockPos offset : OFFSETS) {
            cursor.setWithOffset(center, offset);
            if (level.getBlockState(cursor).is(Blocks.CRYING_OBSIDIAN)) {
                count++;
            }
        }
        return count;
    }
}
