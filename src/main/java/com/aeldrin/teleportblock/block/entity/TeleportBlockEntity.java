package com.aeldrin.teleportblock.block.entity;

import com.aeldrin.teleportblock.ModBlockEntities;
import com.aeldrin.teleportblock.ModSounds;
import com.aeldrin.teleportblock.block.TeleportBlock;
import com.aeldrin.teleportblock.compat.sable.SableCompat;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public class TeleportBlockEntity extends BlockEntity {
    @Nullable
    private BlockPos target;
    @Nullable
    private BlockPos realTarget;

    // Измерение партнёра (2.2, кросс-дименшен). null = то же измерение, что у этого блока:
    // так хранятся все связи внутри одного мира, включая все связи, сделанные до 2.2, -
    // миграция старых миров не нужна. target всегда хранится в координатах мира партнёра.
    @Nullable
    private ResourceKey<Level> targetDimension;
    @Nullable
    private UUID waystoneTarget;
    private int teleportCount = 0;

    @Nullable
    private String linkName;
    private int linkColor = -1;

    // Владелец пары (2.1) - игрок, который её связал. Используется опцией owner_only в конфиге.
    // Записывается всегда, даже если опция выключена, чтобы включение опции сразу работало для
    // уже связанных пар. null = владельца нет (пара связана до 2.1 или связь разорвана) -
    // такую пару может менять кто угодно. Логике нужен только на сервере (на клиент попадает лишь
    // вместе с остальными данными блока через getUpdateTag - это безвредно).
    @Nullable
    private UUID owner;

    // Приватная пара (2.3): пользоваться могут только владелец, его команда/пати и операторы
    // (см. TeleportBlock.canUse). Флаг общий для пары и хранится на обоих блоках.
    private boolean privateLink = false;

    // === Хаб (2.3) ===
    // Центральный блок хаба хранит до 6 подключённых блоков ("линков"). Сам центр ни с кем не
    // связан (target == null), а у каждого подключённого блока target указывает на центр хаба -
    // поэтому телепорт "линк -> хаб" идёт обычной дорогой doTeleport, а "хаб -> линк" -
    // через выбор в хабе (HubManager). Номер линка (1-6) выдаётся при подключении и не сдвигается,
    // когда другие линки отключают: освободившийся номер занимает следующее подключение.
    // Имя, цвет, приватность и владелец линка - копия данных подключённого блока: так список для
    // выбора строится без загрузки чанков линков. Копия обновляется при подключении, переименовании
    // и переключении приватности (HubManager.refreshSpoke) и при каждом открытии списка, если чанк
    // линка загружен.
    // realPos - мировая позиция линка на момент подключения (для блока на корабле Sable отличается
    // от pos, как realTarget у обычной пары).
    public record HubSpoke(int number, ResourceKey<Level> dimension, BlockPos pos, @Nullable BlockPos realPos,
                           @Nullable String name, int color, boolean privateLink, @Nullable UUID owner) {
        public boolean isAt(ResourceKey<Level> dim, BlockPos p) {
            return dimension.equals(dim) && pos.equals(p);
        }

        public boolean onSubLevel() {
            return realPos != null && !realPos.equals(pos);
        }
    }

    public static final int MAX_HUB_SPOKES = 6;

    private final List<HubSpoke> hubSpokes = new ArrayList<>();

    // Выданные пропуска хаба (2.3). У каждого пропуска свой id: отвязка одного пропуска не трогает
    // остальные, а пропуск, чьего id здесь нет, недействителен (тускнеет у игрока - см. HubPass).
    // Пустой набор - пропуск не нужен.
    private final Set<UUID> hubPasses = new HashSet<>();
    // Защита от бесконечного роста набора, если пропуска теряются
    public static final int MAX_HUB_PASSES = 64;

    // Проверка структуры хаба раз в HUB_CHECK_INTERVAL тиков. Смещение по позиции раскидывает
    // проверки разных блоков по разным тикам, чтобы они не совпадали.
    private static final int HUB_CHECK_INTERVAL = 40;
    private final int hubCheckOffset;

    public TeleportBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntities.TELEPORT_BLOCK_ENTITY.get(), pos, state);
        this.hubCheckOffset = Math.floorMod(pos.hashCode(), HUB_CHECK_INTERVAL);
    }

    public @Nullable BlockPos getTarget() { return target; }

    // Связь внутри этого же измерения (и отвязка при target == null) - измерение сбрасывается.
    public void setTarget(@Nullable BlockPos target) {
        setTarget(target, null);
    }

    // Связь с партнёром в указанном измерении. Если оно совпадает с измерением этого блока,
    // сохраняется null - так связь внутри мира выглядит одинаково, как бы её ни создали.
    public void setTarget(@Nullable BlockPos target, @Nullable ResourceKey<Level> dimension) {
        this.target = target;
        this.targetDimension = (target == null || dimension == null
                || (level != null && dimension.equals(level.dimension()))) ? null : dimension;
        this.waystoneTarget = null;
        setChanged();
        syncToClient();
    }

    public @Nullable ResourceKey<Level> getTargetDimension() { return targetDimension; }

    // Партнёр в другом измерении
    public boolean isCrossDimension() {
        return target != null && targetDimension != null;
    }

    // Мир, в котором стоит партнёр. Только для серверной логики. null - связи нет, мы на клиенте
    // или измерения партнёра больше не существует (например, удалили мод с этим измерением) -
    // такую связь doTeleport считает разорванной и снимает.
    // server.getLevel не грузит чанки: все измерения сервера существуют всегда, загружены они
    // или нет - отдельный вопрос (см. canAccessPartner).
    public @Nullable Level getPartnerLevel() {
        if (target == null || level == null) return null;
        if (targetDimension == null) return level;
        if (level instanceof ServerLevel serverLevel) {
            return serverLevel.getServer().getLevel(targetDimension);
        }
        return null;
    }

    public @Nullable BlockPos getRealTarget() { return realTarget; }

    // syncToClient (2.2): клиент берёт realTarget для направления следа к партнёру. Раньше он
    // только сохранялся на сервере, а setTarget отправлял данные клиенту ДО setRealTarget - и у
    // клиента оставался realTarget от прошлой связи: след летел не в ту сторону.
    public void setRealTarget(@Nullable BlockPos realTarget) {
        this.realTarget = realTarget;
        setChanged();
        syncToClient();
    }

    // Стоит ли партнёр на Sable sub-level - по данным, сохранённым при линковке:
    // realTarget = глобальная проекция позиции партнёра на момент линковки. Для обычного
    // наземного блока она совпадает с target, для блока на корабле - отличается (плот-координаты
    // против мировых). Не требует вызовов API Sable и работает без установленного Sable
    // (тогда проекция - no-op и realTarget всегда равен target).
    public boolean isPartnerOnSubLevel() {
        return target != null && realTarget != null && !realTarget.equals(target);
    }

    // Можно ли обращаться к блоку партнёра (getBlockState/getBlockEntity) из разовых действий
    // игрока (переключение режима, имя, отвязка), не рискуя загрузить плот-чанк выгруженного
    // корабля (issue #1). Наземного партнёра считаем доступным всегда: загрузить его чанк ради
    // разового действия допустимо - в том числе в другом измерении (2.2). Обращаться к партнёру
    // всегда через getPartnerLevel(), а не через level. Для фоновой логики (редстоун-реле) этого
    // НЕ достаточно - там проверяется partnerLevel.isLoaded(target) для любого партнёра.
    public boolean canAccessPartner() {
        Level partnerLevel = getPartnerLevel();
        if (partnerLevel == null) return false;
        return !isPartnerOnSubLevel() || partnerLevel.isLoaded(target);
    }

    public @Nullable UUID getWaystoneTarget() { return waystoneTarget; }

    public void setWaystoneTarget(@Nullable UUID uuid) {
        this.waystoneTarget = uuid;
        this.target = null;
        this.targetDimension = null;
        setChanged();
        syncToClient();
    }

    public int getTeleportCount() { return teleportCount; }

    public void incrementTeleportCount() {
        teleportCount++;
        setChanged();
    }

    public @Nullable String getLinkName() { return linkName; }

    public void setLinkName(@Nullable String linkName) {
        this.linkName = linkName;
        setChanged();
        syncToClient();
    }

    public int getLinkColor() { return linkColor; }

    public void setLinkColor(int newColor) {
        releaseColor(this.linkColor);
        this.linkColor = newColor;
        registerColor(newColor);
        setChanged();
        syncToClient();
    }

    public boolean hasLinkColor() { return linkColor != -1; }

    public @Nullable UUID getOwner() { return owner; }

    public void setOwner(@Nullable UUID owner) {
        this.owner = owner;
        setChanged();
    }

    public boolean isPrivate() { return privateLink; }

    public void setPrivate(boolean privateLink) {
        if (this.privateLink == privateLink) return;
        this.privateLink = privateLink;
        setChanged();
    }

    // Применить действие к этому блоку и к партнёру (2.3) - для общих настроек пары.
    // Партнёр - только если к нему можно обратиться (canAccessPartner: не грузим плот-чанк
    // выгруженного корабля) и он действительно указывает обратно на этот блок: блок с устаревшей
    // ссылкой не должен менять чужую, уже новую пару бывшего партнёра.
    public void forPair(java.util.function.Consumer<TeleportBlockEntity> action) {
        action.accept(this);
        if (target == null || level == null || level.isClientSide() || !canAccessPartner()) return;
        Level partnerLevel = getPartnerLevel();
        if (partnerLevel.getBlockEntity(target) instanceof TeleportBlockEntity partner && partner != this
                && worldPosition.equals(partner.getTarget())) {
            ResourceKey<Level> backDimension = partner.getTargetDimension() != null
                    ? partner.getTargetDimension() : partnerLevel.dimension();
            if (backDimension.equals(level.dimension())) {
                action.accept(partner);
            }
        }
    }

    // === Хаб (2.3): данные ===

    // Центр хаба: структура собрана (свойство блока HUB) или к блоку уже подключены линки
    // (структура может быть временно сломана - тогда хаб выключен, но линки сохраняются).
    public boolean isHubCenter() {
        return isHubActive() || !hubSpokes.isEmpty();
    }

    // Хаб собран и работает
    public boolean isHubActive() {
        BlockState state = getBlockState();
        return state.hasProperty(TeleportBlock.HUB) && state.getValue(TeleportBlock.HUB);
    }

    public List<HubSpoke> getHubSpokes() {
        return Collections.unmodifiableList(hubSpokes);
    }

    public @Nullable HubSpoke getSpoke(ResourceKey<Level> dimension, BlockPos pos) {
        for (HubSpoke spoke : hubSpokes) {
            if (spoke.isAt(dimension, pos)) return spoke;
        }
        return null;
    }

    public @Nullable HubSpoke getSpoke(int number) {
        for (HubSpoke spoke : hubSpokes) {
            if (spoke.number() == number) return spoke;
        }
        return null;
    }

    // Наименьший свободный номер или -1, если все 6 заняты
    public int freeSpokeNumber() {
        for (int n = 1; n <= MAX_HUB_SPOKES; n++) {
            if (getSpoke(n) == null) return n;
        }
        return -1;
    }

    // Добавить или заменить линк (по номеру). Список держится отсортированным по номеру.
    public void putSpoke(HubSpoke spoke) {
        hubSpokes.removeIf(s -> s.number() == spoke.number() || s.isAt(spoke.dimension(), spoke.pos()));
        hubSpokes.add(spoke);
        hubSpokes.sort(Comparator.comparingInt(HubSpoke::number));
        setChanged();
        syncToClient();
    }

    public boolean removeSpoke(ResourceKey<Level> dimension, BlockPos pos) {
        boolean removed = hubSpokes.removeIf(s -> s.isAt(dimension, pos));
        if (removed) {
            setChanged();
            syncToClient();
        }
        return removed;
    }

    public void clearSpokes() {
        if (hubSpokes.isEmpty()) return;
        hubSpokes.clear();
        setChanged();
        syncToClient();
    }

    public boolean requiresPass() {
        return !hubPasses.isEmpty();
    }

    public boolean hasPass(UUID passId) {
        return hubPasses.contains(passId);
    }

    public boolean canIssuePass() {
        return hubPasses.size() < MAX_HUB_PASSES;
    }

    public void addPass(UUID passId) {
        if (hubPasses.add(passId)) setChanged();
    }

    public void removePass(UUID passId) {
        if (hubPasses.remove(passId)) setChanged();
    }

    // Серверный тикер: только периодическая проверка структуры хаба (TeleportBlock.updateHubState).
    // Для обычного блока проверка заканчивается на первом же отсутствующем обсидиане.
    public static void serverTick(Level level, BlockPos pos, BlockState state, TeleportBlockEntity be) {
        if ((level.getGameTime() + be.hubCheckOffset) % HUB_CHECK_INTERVAL != 0) return;
        if (state.getBlock() instanceof TeleportBlock block) {
            block.updateHubState(level, pos, state, be);
        }
    }

    // === Unique color tracking (best-effort, per-session) ===
    // Не переживает перезагрузку сервера и не видит блоки в незагруженных чанках -
    // это осознанное ограничение, а не баг: на 16M цветов коллизия практически
    // невозможна, а полная персистенция потребовала бы world-saved-data и трекинга
    // загрузки/выгрузки чанков, что не стоит сложности.
    private static final java.util.Set<Integer> USED_COLORS = java.util.Collections.synchronizedSet(new java.util.HashSet<>());

    // Собственная реализация HSB->RGB, не зависит от java.awt (которого может
    // не быть на headless dedicated серверах с урезанной JVM).
    private static int hsbToRgb(float hue, float saturation, float brightness) {
        float h = (hue - (float) Math.floor(hue)) * 6.0f;
        float f = h - (float) Math.floor(h);
        float p = brightness * (1.0f - saturation);
        float q = brightness * (1.0f - saturation * f);
        float t = brightness * (1.0f - saturation * (1.0f - f));
        int r, g, b;
        switch ((int) h) {
            case 0 -> { r = Math.round(brightness * 255); g = Math.round(t * 255); b = Math.round(p * 255); }
            case 1 -> { r = Math.round(q * 255); g = Math.round(brightness * 255); b = Math.round(p * 255); }
            case 2 -> { r = Math.round(p * 255); g = Math.round(brightness * 255); b = Math.round(t * 255); }
            case 3 -> { r = Math.round(p * 255); g = Math.round(q * 255); b = Math.round(brightness * 255); }
            case 4 -> { r = Math.round(t * 255); g = Math.round(p * 255); b = Math.round(brightness * 255); }
            default -> { r = Math.round(brightness * 255); g = Math.round(p * 255); b = Math.round(q * 255); }
        }
        return ((r & 0xFF) << 16) | ((g & 0xFF) << 8) | (b & 0xFF);
    }

    public static int generateRandomLinkColor() {
        java.util.concurrent.ThreadLocalRandom rng = java.util.concurrent.ThreadLocalRandom.current();
        int color;
        int attempts = 0;
        do {
            float hue = rng.nextFloat();
            float saturation = 0.6f + rng.nextFloat() * 0.4f;
            float brightness = 0.7f + rng.nextFloat() * 0.3f;
            color = hsbToRgb(hue, saturation, brightness);
            attempts++;
        } while (USED_COLORS.contains(color) && attempts < 1000);
        USED_COLORS.add(color);
        return color;
    }

    public static void releaseColor(int color) {
        if (color != -1) USED_COLORS.remove(color);
    }

    public static void registerColor(int color) {
        if (color != -1) USED_COLORS.add(color);
    }

    public void setLinkNameWithSync(@Nullable String name) {
        this.setLinkName(name);
        // canAccessPartner - см. выше: не грузим плот-чанк выгруженного корабля
        // getPartnerLevel - партнёр может быть в другом измерении (2.2)
        if (target != null && level != null && !level.isClientSide() && canAccessPartner()) {
            BlockEntity paired = getPartnerLevel().getBlockEntity(target);
            if (paired instanceof TeleportBlockEntity pairedBe) {
                // Хаб (2.3): имя линка не переименовывает хаб - обновляется только его копия
                // данных этого линка (у хаба своё имя, его ставят биркой по самому хабу)
                if (pairedBe.getSpoke(level.dimension(), worldPosition) != null) {
                    com.aeldrin.teleportblock.hub.HubManager.refreshSpoke(pairedBe, level.dimension(), this);
                } else {
                    pairedBe.setLinkName(name);
                }
            }
        }
    }

    // ===========================================================================================
    // Клиентские эффекты (2.2): частицы по состоянию блока, тихое гудение и след к партнёру.
    // Раньше частицы рисовал Block.animateTick, но клиент вызывает его не каждый тик, а для
    // случайных блоков вокруг игрока - для одиночного блока примерно раз в 2-3 секунды, поэтому
    // эффектов почти не было видно. Клиентский тикер block entity (как у ванильного проводника)
    // работает каждый тик - плотность частиц и ритм звука стабильные. Плотность задаётся
    // константами *_PER_SECOND ниже (частиц в секунду) - их и подкручивать.
    // Нагрузка: блоки дальше EFFECT_RANGE от ближайшего игрока выходят после одной проверки.
    // Ванильная настройка "Частицы" (все/меньше/минимум) учитывается движком частиц сама.
    // Используются только общие API (addParticle / playLocalSound / getNearestPlayer), поэтому
    // класс безопасно загружается и на выделенном сервере. Регистрация - TeleportBlock.getTicker.
    // ===========================================================================================
    private static final double EFFECT_RANGE = 24.0;
    private static final double TRAIL_PLAYER_RANGE = 16.0;
    // Длина следа к партнёру в блоках (см. spawnTrailTowardPartner)
    private static final double TRAIL_LENGTH = 6.0;

    // === Плотность частиц, штук в секунду ===
    // Сколько частиц видно одновременно = частиц в секунду * время жизни частицы.
    // PORTAL живёт ~2.2 с, REVERSE_PORTAL (след) ~3 с. В скобках - сколько примерно видно сразу.
    // Несвязанный блок: редкие частицы, блок "спит" (~3)
    private static final float UNLINKED_PER_SECOND = 1.5f;
    // Связанный блок в обычном режиме: втягивание с 1.2-2.0 блока (~18)
    private static final float LINKED_PER_SECOND = 8f;
    // Пассивный режим: втягивание с кольца 1.6-2.4 блока (~26)
    private static final float PASSIVE_PER_SECOND = 12f;
    // Связь через измерения: втягивание со сферы 2.6-3.4 блока - добавляется к частицам режима (~35)
    private static final float CROSS_DIMENSION_PER_SECOND = 16f;
    // След к партнёру (~9)
    private static final float TRAIL_PER_SECOND = 3f;
    // Собранный хаб (2.3): ближнее втягивание с 1.4-2.6 блока (~40) и дальнее со сферы 2.8-3.6 (~25)
    private static final float HUB_PER_SECOND = 18f;
    private static final float HUB_FAR_PER_SECOND = 11f;
    // Слёзы от рамки хаба к центру (~10 одновременно в полёте)
    private static final float HUB_TEARS_PER_SECOND = 5f;

    // Слеза с поверхности случайного блока рамки хаба, летит в центр хаба
    private static void spawnHubTear(Level level, BlockPos hubPos, Vec3 center, RandomSource random) {
        BlockPos source = hubPos.offset(com.aeldrin.teleportblock.hub.HubStructure.randomOffset(random));
        if (!level.getBlockState(source).is(net.minecraft.world.level.block.Blocks.CRYING_OBSIDIAN)) return;
        spawnTearFrom(level, source, center, random);
    }

    // Слеза от блока source к точке center (частица hub_tear: "скорость" при спавне - смещение до
    // цели). Стартует с грани блока, обращённой к хабу, чтобы не появляться внутри блока - поэтому
    // слёзы нижнего слоя рамки летят вверх, верхнего - вниз. Используется и для ванильных слёз
    // рамки (CryingObsidianBlockMixin): вместо того чтобы капать вниз, они тоже летят в хаб.
    public static void spawnTearFrom(Level level, BlockPos source, Vec3 center, RandomSource random) {
        Vec3 blockCenter = Vec3.atCenterOf(source);
        Vec3 toHub = center.subtract(blockCenter).normalize();
        Vec3 start = blockCenter.add(toHub.scale(0.6)).add(
                (random.nextDouble() - 0.5) * 0.6, (random.nextDouble() - 0.5) * 0.6, (random.nextDouble() - 0.5) * 0.6);
        level.addParticle(com.aeldrin.teleportblock.ModParticles.HUB_TEAR.get(), start.x, start.y, start.z,
                center.x - start.x, center.y - start.y, center.z - start.z);
    }

    // Сколько частиц выпустить в этот тик при заданной плотности "в секунду". Дробная часть
    // разыгрывается случайно, поэтому в среднем получается ровно perSecond, и значения больше
    // 20 в секунду (больше одной частицы за тик) тоже работают.
    private static int particlesThisTick(RandomSource random, float perSecond) {
        float perTick = perSecond / 20f;
        int count = (int) perTick;
        if (random.nextFloat() < perTick - count) count++;
        return count;
    }

    public static void clientTick(Level level, BlockPos pos, BlockState state, TeleportBlockEntity be) {
        Vec3 center = Vec3.atCenterOf(pos);
        // Для блока на корабле Sable pos - плот-координаты. Расстояние до игрока и звук считаем
        // по мировой проекции, иначе на кораблях эффекты никогда бы не включались.
        Vec3 worldCenter = SableCompat.toGlobalPos(level, center);
        if (level.getNearestPlayer(worldCenter.x, worldCenter.y, worldCenter.z, EFFECT_RANGE, false) == null) return;

        RandomSource random = level.getRandom();
        boolean linked = be.target != null || be.waystoneTarget != null;

        // Собранный хаб (2.3): к нему летит больше частиц и с большего расстояния, а текстура
        // крутится на 30% быстрее (отдельная модель с ускоренной анимацией - teleport_block_hub).
        // Плачущий обсидиан структуры "отдаёт" хабу слёзы: они отрываются от блоков рамки и летят
        // в центр (ванильные капли продолжают капать как обычно).
        if (state.hasProperty(TeleportBlock.HUB) && state.getValue(TeleportBlock.HUB)) {
            for (int i = particlesThisTick(random, HUB_PER_SECOND); i > 0; i--) {
                spawnInflowFromSphere(level, center, random, 1.4, 1.2);
            }
            for (int i = particlesThisTick(random, HUB_FAR_PER_SECOND); i > 0; i--) {
                spawnInflowFromSphere(level, center, random, 2.8, 0.8);
            }
            for (int i = particlesThisTick(random, HUB_TEARS_PER_SECOND); i > 0; i--) {
                spawnHubTear(level, pos, center, random);
            }
            if (random.nextInt(140) == 0) {
                level.playLocalSound(worldCenter.x, worldCenter.y, worldCenter.z, ModSounds.AMBIENT.get(),
                        SoundSource.BLOCKS, 0.3f, 1.1f + random.nextFloat() * 0.2f, false);
            }
            return;
        }

        if (!linked) {
            // Не связан - редкие одиночные частицы: видно, что блок "спит"
            for (int i = particlesThisTick(random, UNLINKED_PER_SECOND); i > 0; i--) {
                spawnAmbientPortal(level, pos, random);
            }
            return;
        }

        boolean passive = state.hasProperty(TeleportBlock.PASSIVE) && state.getValue(TeleportBlock.PASSIVE);
        if (passive) {
            for (int i = particlesThisTick(random, PASSIVE_PER_SECOND); i > 0; i--) {
                spawnSuction(level, center, random);
            }
        } else {
            for (int i = particlesThisTick(random, LINKED_PER_SECOND); i > 0; i--) {
                spawnLinkedInflow(level, center, random);
            }
        }

        if (be.isCrossDimension()) {
            // Связь через измерения: частицы втягиваются в блок со всех сторон по сфере
            // и тихое гудение - в среднем раз в 5 секунд, как у ванильного проводника
            for (int i = particlesThisTick(random, CROSS_DIMENSION_PER_SECOND); i > 0; i--) {
                spawnSphereInflow(level, center, random);
            }
            if (random.nextInt(100) == 0) {
                level.playLocalSound(worldCenter.x, worldCenter.y, worldCenter.z, ModSounds.AMBIENT.get(),
                        SoundSource.BLOCKS, 0.35f, 0.9f + random.nextFloat() * 0.2f, false);
            }
        } else if (be.target != null
                && level.getNearestPlayer(worldCenter.x, worldCenter.y, worldCenter.z, TRAIL_PLAYER_RANGE, false) != null) {
            for (int i = particlesThisTick(random, TRAIL_PER_SECOND); i > 0; i--) {
                spawnTrailTowardPartner(level, center, worldCenter, be, random);
            }
        }
    }

    // Частица портала в случайной точке блока - только у несвязанного блока ("спит").
    // Нулевое смещение: PORTAL просто медленно опускается на блок из точки на 1 блок выше.
    private static void spawnAmbientPortal(Level level, BlockPos pos, RandomSource random) {
        level.addParticle(ParticleTypes.PORTAL,
                pos.getX() + random.nextDouble(),
                pos.getY() + random.nextDouble(),
                pos.getZ() + random.nextDouble(),
                0, 0, 0);
    }

    // Пассивный режим: частицы по кольцу вокруг блока втягиваются в его центр.
    // Особенность PORTAL: переданная "скорость" - это смещение НАЧАЛЬНОЙ точки, частица летит из
    // (старт + смещение + 1 по Y) в старт (см. ванильный PortalParticle.tick). Поэтому стартом
    // служит центр блока, а смещением - вектор от центра до точки на кольце (Y минус 1, чтобы
    // частица появилась ровно на кольце). Формула до 2.2 ставила старт на кольцо, и частицы
    // оседали на кольцо, а не втягивались внутрь.
    // Радиус 1.6-2.4 блока (2.2): частицы прилетают издалека и пролетают заметный путь.
    private static void spawnSuction(Level level, Vec3 center, RandomSource random) {
        double radius = 1.6 + random.nextDouble() * 0.8;
        double angle = random.nextDouble() * Math.PI * 2;
        double dx = Math.cos(angle) * radius;
        double dz = Math.sin(angle) * radius;
        double dy = random.nextDouble() * 1.2 - 0.6;
        level.addParticle(ParticleTypes.PORTAL, center.x, center.y, center.z, dx, dy - 1.0, dz);
    }

    // Связанный блок в обычном режиме: частицы прилетают в блок из случайных точек на расстоянии
    // 1.2-2.0 блока. Ближе и реже, чем у межмировой связи, чтобы состояния отличались на глаз.
    private static void spawnLinkedInflow(Level level, Vec3 center, RandomSource random) {
        spawnInflowFromSphere(level, center, random, 1.2, 0.8);
    }

    // Связь через измерения: частицы со случайных точек сферы радиусом 2.6-3.4 блока летят в центр.
    private static void spawnSphereInflow(Level level, Vec3 center, RandomSource random) {
        spawnInflowFromSphere(level, center, random, 2.6, 0.8);
    }

    // Общая часть: случайная точка на сфере (radiusMin .. radiusMin + radiusSpread) летит в центр.
    // Та же техника смещения PORTAL, что в spawnSuction.
    private static void spawnInflowFromSphere(Level level, Vec3 center, RandomSource random,
                                              double radiusMin, double radiusSpread) {
        double x = random.nextGaussian();
        double y = random.nextGaussian();
        double z = random.nextGaussian();
        double len = Math.sqrt(x * x + y * y + z * z);
        if (len < 1.0E-6) return;
        double radius = radiusMin + random.nextDouble() * radiusSpread;
        double scale = radius / len;
        level.addParticle(ParticleTypes.PORTAL, center.x, center.y, center.z,
                x * scale, y * scale - 1.0, z * scale);
    }

    // След к партнёру в том же мире: фиолетовые "эндер"-частицы REVERSE_PORTAL (как у плачущего
    // обсидиана) вылетают из блока строго в сторону партнёра и пролетают около 6 блоков.
    // REVERSE_PORTAL летит по прямой без дуги и отскока (в отличие от PORTAL) и уменьшается к концу
    // жизни, поэтому направление читается чётко. Разброса нет: только крошечное смещение точки
    // вылета, чтобы частицы не сливались в одну.
    // Движение REVERSE_PORTAL: каждый тик x += скорость * (возраст / время жизни), то есть за всю
    // жизнь (~61 тик) частица пролетает примерно скорость * 31 блок.
    // Если партнёр ближе 6 блоков, скорость уменьшается, чтобы частицы его не перелетали.
    // Направление - в мировых координатах: для партнёра на корабле берётся realTarget (мировая
    // позиция на момент линковки).
    private static void spawnTrailTowardPartner(Level level, Vec3 center, Vec3 worldCenter,
                                                TeleportBlockEntity be, RandomSource random) {
        BlockPos partner = be.realTarget != null ? be.realTarget : be.target;
        Vec3 toPartner = Vec3.atCenterOf(partner).subtract(worldCenter);
        double distance = toPartner.length();
        if (distance < 1.5) return;
        Vec3 dir = toPartner.scale(1.0 / distance);
        double travel = Math.min(TRAIL_LENGTH, distance - 0.5);
        double speed = travel / 31.0;
        level.addParticle(ParticleTypes.REVERSE_PORTAL,
                center.x + dir.x * 0.6 + (random.nextDouble() - 0.5) * 0.1,
                center.y + dir.y * 0.6 + (random.nextDouble() - 0.5) * 0.1,
                center.z + dir.z * 0.6 + (random.nextDouble() - 0.5) * 0.1,
                dir.x * speed, dir.y * speed, dir.z * speed);
    }

    // --- Client sync ---

    private void syncToClient() {
        if (level != null && !level.isClientSide()) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
        }
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        CompoundTag tag = new CompoundTag();
        saveAdditional(tag, registries);
        return tag;
    }

    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    // --- Serialization ---

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        if (target != null) {
            tag.putInt("target_x", target.getX());
            tag.putInt("target_y", target.getY());
            tag.putInt("target_z", target.getZ());
            if (targetDimension != null) {
                tag.putString("target_dim", targetDimension.location().toString());
            }
        }
        if (realTarget != null) {
            tag.putInt("real_target_x", realTarget.getX());
            tag.putInt("real_target_y", realTarget.getY());
            tag.putInt("real_target_z", realTarget.getZ());
        }
        if (waystoneTarget != null) {
            tag.putUUID("waystone_target", waystoneTarget);
        }
        tag.putInt("teleport_count", teleportCount);
        if (linkName != null) {
            tag.putString("link_name", linkName);
        }
        if (linkColor != -1) {
            tag.putInt("link_color", linkColor);
        }
        if (owner != null) {
            tag.putUUID("owner", owner);
        }
        if (privateLink) {
            tag.putBoolean("private", true);
        }
        // Хаб (2.3)
        if (!hubSpokes.isEmpty()) {
            ListTag spokes = new ListTag();
            for (HubSpoke spoke : hubSpokes) {
                CompoundTag s = new CompoundTag();
                s.putInt("n", spoke.number());
                s.putString("dim", spoke.dimension().location().toString());
                s.putInt("x", spoke.pos().getX());
                s.putInt("y", spoke.pos().getY());
                s.putInt("z", spoke.pos().getZ());
                if (spoke.realPos() != null) {
                    s.putInt("rx", spoke.realPos().getX());
                    s.putInt("ry", spoke.realPos().getY());
                    s.putInt("rz", spoke.realPos().getZ());
                }
                if (spoke.name() != null) s.putString("name", spoke.name());
                s.putInt("color", spoke.color());
                if (spoke.privateLink()) s.putBoolean("private", true);
                if (spoke.owner() != null) s.putUUID("owner", spoke.owner());
                spokes.add(s);
            }
            tag.put("hub_spokes", spokes);
        }
        if (!hubPasses.isEmpty()) {
            ListTag passes = new ListTag();
            for (UUID id : hubPasses) {
                passes.add(NbtUtils.createUUID(id));
            }
            tag.put("hub_passes", passes);
        }
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        if (tag.contains("target_x")) {
            target = new BlockPos(tag.getInt("target_x"), tag.getInt("target_y"), tag.getInt("target_z"));
        } else {
            target = null;
        }
        // tryParse: битая строка не должна ронять загрузку чанка - тогда связь просто считается
        // связью внутри мира, а валидация в doTeleport снимет её, если партнёра там нет.
        ResourceLocation dimId = tag.contains("target_dim") ? ResourceLocation.tryParse(tag.getString("target_dim")) : null;
        targetDimension = (target != null && dimId != null) ? ResourceKey.create(Registries.DIMENSION, dimId) : null;
        if (tag.contains("real_target_x")) {
            realTarget = new BlockPos(tag.getInt("real_target_x"), tag.getInt("real_target_y"), tag.getInt("real_target_z"));
        } else {
            realTarget = null;
        }
        if (tag.contains("waystone_target")) {
            waystoneTarget = tag.getUUID("waystone_target");
        } else {
            waystoneTarget = null;
        }
        teleportCount = tag.getInt("teleport_count");
        linkName = tag.contains("link_name") ? tag.getString("link_name") : null;
        linkColor = tag.contains("link_color") ? tag.getInt("link_color") : -1;
        owner = tag.hasUUID("owner") ? tag.getUUID("owner") : null;
        privateLink = tag.getBoolean("private");
        registerColor(linkColor);

        // Хаб (2.3). Битая запись (неизвестное измерение, номер вне 1-6, повтор номера) пропускается.
        hubSpokes.clear();
        ListTag spokes = tag.getList("hub_spokes", Tag.TAG_COMPOUND);
        for (int i = 0; i < spokes.size(); i++) {
            CompoundTag s = spokes.getCompound(i);
            int number = s.getInt("n");
            ResourceLocation spokeDim = ResourceLocation.tryParse(s.getString("dim"));
            if (number < 1 || number > MAX_HUB_SPOKES || spokeDim == null || getSpoke(number) != null) continue;
            BlockPos spokePos = new BlockPos(s.getInt("x"), s.getInt("y"), s.getInt("z"));
            BlockPos real = s.contains("rx") ? new BlockPos(s.getInt("rx"), s.getInt("ry"), s.getInt("rz")) : null;
            hubSpokes.add(new HubSpoke(number, ResourceKey.create(Registries.DIMENSION, spokeDim), spokePos, real,
                    s.contains("name") ? s.getString("name") : null,
                    s.contains("color") ? s.getInt("color") : -1,
                    s.getBoolean("private"),
                    s.hasUUID("owner") ? s.getUUID("owner") : null));
        }
        hubSpokes.sort(Comparator.comparingInt(HubSpoke::number));
        hubPasses.clear();
        ListTag passes = tag.getList("hub_passes", Tag.TAG_INT_ARRAY);
        for (int i = 0; i < passes.size(); i++) {
            try {
                hubPasses.add(NbtUtils.loadUUID(passes.get(i)));
            } catch (IllegalArgumentException ignored) {
                // повреждённая запись - пропускаем
            }
        }
    }

    @Override
    public void handleUpdateTag(CompoundTag tag, HolderLookup.Provider registries) {
        super.handleUpdateTag(tag, registries);
        if (level != null && level.isClientSide()) {
            updateMinimapWaypoints();
        }
    }

    // handleUpdateTag вызывается только при загрузке чанка (вход в мир).
    // Для инкрементальных обновлений (sendBlockUpdated при линковке/отвязке)
    // нужен onDataPacket — иначе вейпоинты появятся только после перезахода.
    @Override
    public void onDataPacket(net.minecraft.network.Connection net,
                              net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket pkt,
                              HolderLookup.Provider registries) {
        super.onDataPacket(net, pkt, registries);
        if (level != null && level.isClientSide()) {
            updateMinimapWaypoints();
        }
    }

    @Override
    public void setRemoved() {
        if (level != null && level.isClientSide()) {
            removeMinimapWaypoints();
        }
        super.setRemoved();
    }

    private void updateMinimapWaypoints() {
        if (net.neoforged.fml.ModList.get().isLoaded("journeymap")) {
            com.aeldrin.teleportblock.compat.journeymap.JourneyMapCompat
                    .updateWaypoint(worldPosition, target, linkColor, linkName, level.dimension());
        }
    }

    private void removeMinimapWaypoints() {
        if (net.neoforged.fml.ModList.get().isLoaded("journeymap")) {
            com.aeldrin.teleportblock.compat.journeymap.JourneyMapCompat
                    .removeWaypoint(worldPosition);
        }
    }
}
