package com.aeldrin.teleportblock.hub;

import com.aeldrin.teleportblock.ModConfig;
import com.aeldrin.teleportblock.ModItems;
import com.aeldrin.teleportblock.TeleportMessages;
import com.aeldrin.teleportblock.block.TeleportBlock;
import com.aeldrin.teleportblock.block.entity.TeleportBlockEntity;
import com.aeldrin.teleportblock.network.ModNetwork;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

// Хаб (2.3), серверная часть выбора линка и пропусков.
//
// Выбор линка - "сессия" игрока на центре хаба:
//   WAITING - игрок встал на центр; через hub_selection_delay тиков (по умолчанию 1 секунда)
//             сервер присылает клиенту список линков (HubOpen), сессия -> OPEN.
//             Зажатый Shift не даёт выбору открыться (как защита от ловушек в пассивном режиме).
//   OPEN    - клиент показывает карусель, поворачивает камеру, перехватывает колёсико и ПКМ.
//             ПКМ -> HubSelect -> проверки -> TeleportBlock.teleportFromHub.
//   CLOSED  - игрок вышел из выбора (Shift) или выбор не открылся (нет пропуска, приватный хаб,
//             нет линков). Автоматически выбор больше не откроется, пока игрок стоит на центре:
//             чтобы войти снова, нужно кликнуть ПКМ по центру хаба (onHubUse). Так игрока нельзя
//             "запереть" в выборе, и сообщение об отказе не повторяется каждую секунду.
// Сошёл с центра (или сменил измерение, вышел с сервера) - сессия удаляется, клиенту HubClose.
// Решения принимает только сервер: клиентский пакет HubSelect проверяется заново (стоит ли игрок
// на этом хабе, собран ли хаб, есть ли пропуск, существует ли линк).
public final class HubManager {

    private enum State { WAITING, OPEN, CLOSED }

    private static final class Session {
        final ResourceKey<Level> dimension;
        final BlockPos hub;
        State state = State.WAITING;
        int ticks;

        Session(ResourceKey<Level> dimension, BlockPos hub) {
            this.dimension = dimension;
            this.hub = hub;
        }
    }

    private static final Map<UUID, Session> SESSIONS = new HashMap<>();

    // Проверка пропусков в инвентаре (отозванные "тускнеют") - раз в 2 секунды
    private static final int PASS_SWEEP_INTERVAL = 40;

    // Сколько обсидиана должно уже стоять вокруг несвязанного блока, чтобы клик по нему показывал
    // прогресс сборки хаба, а не обычное "блок не связан"
    private static final int PROGRESS_MIN_PRESENT = 8;

    private HubManager() {}

    public static void clearPlayer(UUID playerId) {
        SESSIONS.remove(playerId);
    }

    public static void clearAll() {
        SESSIONS.clear();
    }

    // ===========================================================================================
    // Тик игрока (ModEventHandlers.onPlayerTick, только сервер). Для игрока не на хабе - один
    // getBlockState под ногами и один lookup в HashMap.
    // ===========================================================================================
    public static void tick(ServerPlayer player) {
        if (player.tickCount % PASS_SWEEP_INTERVAL == 0) {
            sweepPasses(player);
        }

        UUID id = player.getUUID();
        Session session = SESSIONS.get(id);
        BlockPos standing = standingHub(player, session);

        if (session != null && (standing == null || !session.hub.equals(standing)
                || !session.dimension.equals(player.level().dimension()))) {
            if (session.state == State.OPEN) {
                PacketDistributor.sendToPlayer(player, new ModNetwork.HubClose());
            }
            SESSIONS.remove(id);
            session = null;
        }
        if (standing == null) return;

        if (session == null) {
            session = new Session(player.level().dimension(), standing);
            SESSIONS.put(id, session);
        }
        if (session.state != State.WAITING) return;

        if (player.isShiftKeyDown() || player.isSpectator()) {
            session.ticks = 0;
            return;
        }
        if (++session.ticks < ModConfig.get().hubSelectionDelay.get()) return;
        open(player, session);
    }

    // Центр собранного хаба под ногами игрока или null. Прыжок на месте не закрывает выбор: в воздухе
    // хаб текущей сессии ищется и чуть ниже (высота прыжка - 1.25 блока).
    private static @Nullable BlockPos standingHub(ServerPlayer player, @Nullable Session session) {
        if (!ModConfig.get().hubs.get() || player.isPassenger()) return null;
        Level level = player.level();
        BlockPos below = BlockPos.containing(player.getX(), player.getY() - 0.3, player.getZ());
        if (isActiveHub(level, below)) return below;
        if (session != null && !player.onGround()) {
            BlockPos lower = BlockPos.containing(player.getX(), player.getY() - 1.6, player.getZ());
            if (lower.equals(session.hub) && isActiveHub(level, lower)) return lower;
        }
        return null;
    }

    private static boolean isActiveHub(Level level, BlockPos pos) {
        if (!level.isLoaded(pos)) return false;
        BlockState state = level.getBlockState(pos);
        return state.getBlock() instanceof TeleportBlock && state.getValue(TeleportBlock.HUB);
    }

    private static void open(ServerPlayer player, Session session) {
        ServerLevel level = player.serverLevel();
        BlockState state = level.getBlockState(session.hub);
        if (!(state.getBlock() instanceof TeleportBlock block)
                || !(level.getBlockEntity(session.hub) instanceof TeleportBlockEntity hub)) {
            session.state = State.CLOSED;
            return;
        }
        if (!block.updateHubState(level, session.hub, state, hub)) {
            session.state = State.CLOSED;
            return;
        }
        if (!TeleportBlock.canUse(player, hub)) {
            TeleportMessages.actionBar(player, "teleportblock.message.private_link");
            session.state = State.CLOSED;
            return;
        }
        if (!hasRequiredPass(player, level, session.hub, hub)) {
            TeleportMessages.actionBar(player, "teleportblock.message.hub_need_pass");
            session.state = State.CLOSED;
            return;
        }
        List<ModNetwork.Entry> entries = buildEntries(player, level, hub);
        if (entries.isEmpty()) {
            TeleportMessages.actionBar(player, "teleportblock.message.hub_empty");
            session.state = State.CLOSED;
            return;
        }
        int selected = entries.get(0).number();
        for (ModNetwork.Entry entry : entries) {
            if (entry.available()) {
                selected = entry.number();
                break;
            }
        }
        session.state = State.OPEN;
        PacketDistributor.sendToPlayer(player, new ModNetwork.HubOpen(session.hub, selected, entries));
    }

    // Список для выбора. Линки, к которым у игрока нет доступа (чужие приватные), в список не попадают
    // вовсе - их имена не раскрываются. Данные линка, чей чанк сейчас загружен, сначала обновляются
    // с самого блока (имя, цвет, приватность могли смениться, пока хаб был выгружен). Загруженный
    // линк, который больше не указывает на этот хаб (его перелинковали на Waystone, перенесли
    // Carry On / WorldEdit, сломали в обход onRemove), с хаба снимается сразу - номер освобождается.
    // Линки в выгруженных чанках не проверяются: их проверит телепорт (валидация в doTeleport).
    private static List<ModNetwork.Entry> buildEntries(ServerPlayer player, ServerLevel hubLevel, TeleportBlockEntity hub) {
        List<ModNetwork.Entry> entries = new ArrayList<>();
        for (TeleportBlockEntity.HubSpoke cached : List.copyOf(hub.getHubSpokes())) {
            ServerLevel spokeLevel = hubLevel.getServer().getLevel(cached.dimension());
            TeleportBlockEntity.HubSpoke spoke = cached;
            if (spokeLevel != null && spokeLevel.isLoaded(cached.pos())) {
                boolean alive = spokeLevel.getBlockEntity(cached.pos()) instanceof TeleportBlockEntity spokeBe
                        && hubLevel.dimension().equals(spokeBe.getTargetDimension() != null ? spokeBe.getTargetDimension() : spokeLevel.dimension())
                        && hub.getBlockPos().equals(spokeBe.getTarget());
                if (!alive) {
                    hub.removeSpoke(cached.dimension(), cached.pos());
                    continue;
                }
                refreshSpoke(hub, cached.dimension(), (TeleportBlockEntity) spokeLevel.getBlockEntity(cached.pos()));
                TeleportBlockEntity.HubSpoke fresh = hub.getSpoke(cached.number());
                if (fresh != null) spoke = fresh;
            }
            if (!TeleportBlock.canUse(player, spoke.privateLink(), spoke.owner())) continue;

            boolean otherDimension = !spoke.dimension().equals(hubLevel.dimension());
            boolean available = spokeLevel != null && (!otherDimension || ModConfig.get().crossDimension.get());
            Vec3 aim = aimPoint(hubLevel, spoke, spokeLevel);
            entries.add(new ModNetwork.Entry(spoke.number(),
                    spoke.name() != null ? spoke.name() : "",
                    spoke.color(),
                    aim.x, aim.y, aim.z, available));
        }
        return entries;
    }

    // Точка, на которую смотрит игрок при выборе линка: центр блока-линка в мировых координатах
    // (для блока на корабле - позиция на момент подключения). Линк в другом измерении - в масштабе
    // измерения хаба (Незер x8, как ванильный портал), тогда "направление на линк" совпадает с
    // направлением, в котором он лежит на карте.
    public static Vec3 aimPoint(Level hubLevel, TeleportBlockEntity.HubSpoke spoke, @Nullable Level spokeLevel) {
        BlockPos base = spoke.realPos() != null ? spoke.realPos() : spoke.pos();
        Vec3 point = Vec3.atCenterOf(base);
        if (spokeLevel != null && spokeLevel != hubLevel) {
            double scale = spokeLevel.dimensionType().coordinateScale() / hubLevel.dimensionType().coordinateScale();
            point = new Vec3(point.x * scale, point.y, point.z * scale);
        }
        return point;
    }

    // Поворот (yaw, pitch) взгляда из точки from на точку to - та же формула, что у ванильного lookAt
    public static float[] lookAngles(Vec3 from, Vec3 to) {
        double dx = to.x - from.x;
        double dy = to.y - from.y;
        double dz = to.z - from.z;
        double horizontal = Math.sqrt(dx * dx + dz * dz);
        float yaw = Mth.wrapDegrees((float) (Mth.atan2(dz, dx) * Mth.RAD_TO_DEG) - 90.0F);
        float pitch = Mth.clamp((float) (-(Mth.atan2(dy, horizontal) * Mth.RAD_TO_DEG)), -90.0F, 90.0F);
        return new float[]{yaw, pitch};
    }

    // ===========================================================================================
    // Пакеты клиента
    // ===========================================================================================

    // ПКМ в режиме выбора: телепорт к линку number
    public static void onSelect(ServerPlayer player, BlockPos hubPos, int number) {
        Session session = SESSIONS.get(player.getUUID());
        if (session == null || session.state != State.OPEN || !session.hub.equals(hubPos)
                || !session.dimension.equals(player.level().dimension())) {
            return;
        }
        // Пакет можно отправить откуда угодно - игрок обязан стоять на этом хабе
        if (!hubPos.equals(standingHub(player, session))) return;

        ServerLevel level = player.serverLevel();
        BlockState state = level.getBlockState(hubPos);
        if (!(state.getBlock() instanceof TeleportBlock block)
                || !(level.getBlockEntity(hubPos) instanceof TeleportBlockEntity hub)) {
            return;
        }
        if (!block.updateHubState(level, hubPos, state, hub)) {
            TeleportMessages.actionBar(player, "teleportblock.message.hub_inactive", TeleportBlock.missingHubBlocks(level, hubPos));
            close(player, session);
            return;
        }
        if (!hasRequiredPass(player, level, hubPos, hub)) {
            // Выбор не закрываем: игрок может взять пропуск в руку и нажать ещё раз
            TeleportMessages.actionBar(player, "teleportblock.message.hub_need_pass");
            return;
        }
        TeleportBlockEntity.HubSpoke spoke = hub.getSpoke(number);
        if (spoke == null || !TeleportBlock.canUse(player, spoke.privateLink(), spoke.owner())) {
            TeleportMessages.actionBar(player, "teleportblock.message.hub_link_unavailable");
            return;
        }
        // Взгляд при прилёте - ровно на выбранный линк из глаз игрока (так повернула камеру и клиент)
        Vec3 aim = aimPoint(level, spoke, level.getServer().getLevel(spoke.dimension()));
        float[] rotation = lookAngles(player.getEyePosition(), aim);

        if (block.teleportFromHub(level, hubPos, hub, spoke, player, rotation[0], rotation[1])) {
            SESSIONS.remove(player.getUUID());
            PacketDistributor.sendToPlayer(player, new ModNetwork.HubClose());
        } else if (hub.getSpoke(number) == null) {
            // Линк оказался мёртвым и снят с хаба - присылаем обновлённый список
            List<ModNetwork.Entry> entries = buildEntries(player, level, hub);
            if (entries.isEmpty()) {
                close(player, session);
            } else {
                PacketDistributor.sendToPlayer(player, new ModNetwork.HubOpen(hubPos, entries.get(0).number(), entries));
            }
        }
    }

    // Shift в режиме выбора: выйти без телепорта. Клиент уже закрыл выбор у себя.
    public static void onExit(ServerPlayer player, BlockPos hubPos) {
        Session session = SESSIONS.get(player.getUUID());
        if (session != null && session.hub.equals(hubPos)) {
            session.state = State.CLOSED;
        }
    }

    private static void close(ServerPlayer player, Session session) {
        if (session.state == State.OPEN) {
            PacketDistributor.sendToPlayer(player, new ModNetwork.HubClose());
        }
        session.state = State.CLOSED;
    }

    // ПКМ по центру хаба (TeleportBlock.useWithoutItem). Стоя на нём - снова открыть выбор, сразу,
    // без ожидания. Не стоя - подсказка. Выключенный хаб - подсветка недостающего обсидиана.
    public static void onHubUse(TeleportBlock block, Level level, BlockPos pos, TeleportBlockEntity hub, ServerPlayer player) {
        if (!ModConfig.get().hubs.get()) {
            TeleportMessages.actionBar(player, "teleportblock.message.hub_disabled");
            return;
        }
        if (!block.updateHubState(level, pos, level.getBlockState(pos), hub)) {
            showMissing(level, pos, player);
            TeleportMessages.actionBar(player, "teleportblock.message.hub_inactive", TeleportBlock.missingHubBlocks(level, pos));
            return;
        }
        UUID id = player.getUUID();
        Session session = SESSIONS.get(id);
        if (pos.equals(standingHub(player, session))) {
            if (session == null || !session.hub.equals(pos)) {
                session = new Session(level.dimension(), pos);
                SESSIONS.put(id, session);
            }
            if (session.state != State.OPEN) {
                open(player, session);
            }
            return;
        }
        TeleportMessages.actionBar(player, "teleportblock.message.hub_stand_on",
                hub.getHubSpokes().size(), TeleportBlockEntity.MAX_HUB_SPOKES);
    }

    // Клик по несвязанному блоку, вокруг которого уже начали строить хаб: подсветить, где не хватает
    // обсидиана. true - показали (вызывающий не выводит обычное "блок не связан").
    public static boolean showHubProgress(Level level, BlockPos pos, ServerPlayer player) {
        if (!ModConfig.get().hubs.get()) return false;
        if (HubStructure.countPresent(level, pos) < PROGRESS_MIN_PRESENT) return false;
        showMissing(level, pos, player);
        TeleportMessages.actionBar(player, "teleportblock.message.hub_inactive", TeleportBlock.missingHubBlocks(level, pos));
        return true;
    }

    // Белые искры в местах, где не хватает плачущего обсидиана - видны только этому игроку
    private static void showMissing(Level level, BlockPos pos, ServerPlayer player) {
        if (!(level instanceof ServerLevel serverLevel)) return;
        for (BlockPos missing : HubStructure.missing(level, pos)) {
            serverLevel.sendParticles(player, ParticleTypes.END_ROD, true,
                    missing.getX() + 0.5, missing.getY() + 0.5, missing.getZ() + 0.5, 4, 0.2, 0.2, 0.2, 0.0);
        }
    }

    // ===========================================================================================
    // Линки: обновление копии данных в хабе
    // ===========================================================================================

    // Обновить копию данных линка (имя, цвет, приватность, владелец) в хабе по самому блоку-линку
    public static void refreshSpoke(TeleportBlockEntity hub, ResourceKey<Level> spokeDimension, TeleportBlockEntity spokeBe) {
        TeleportBlockEntity.HubSpoke old = hub.getSpoke(spokeDimension, spokeBe.getBlockPos());
        if (old == null) return;
        TeleportBlockEntity.HubSpoke updated = new TeleportBlockEntity.HubSpoke(old.number(), old.dimension(),
                old.pos(), old.realPos(), spokeBe.getLinkName(), spokeBe.getLinkColor(), spokeBe.isPrivate(), spokeBe.getOwner());
        if (!updated.equals(old)) {
            hub.putSpoke(updated);
        }
    }

    // То же, но со стороны линка: если партнёр блока - центр хаба, обновить там его данные.
    // Разовое действие игрока - чанк хаба можно загрузить (как при переключении режима пары).
    public static void refreshSpokeOfPartner(Level level, BlockPos pos, TeleportBlockEntity be) {
        if (level.isClientSide() || be.getTarget() == null || !be.canAccessPartner()) return;
        Level partnerLevel = be.getPartnerLevel();
        if (partnerLevel.getBlockEntity(be.getTarget()) instanceof TeleportBlockEntity hub && hub.isHubCenter()) {
            refreshSpoke(hub, level.dimension(), be);
        }
    }

    // ===========================================================================================
    // Пропуск
    // ===========================================================================================

    // Нужен ли и есть ли пропуск: пропуск должен лежать в хотбаре (или во второй руке) - держать его
    // в руке не нужно. Проверяется дважды: при входе в хаб (без пропуска телепорт в хаб не
    // проходит - TeleportBlock.doTeleport) и при выборе линка (пропуск могли убрать, стоя на хабе).
    // Пропуск не нужен, если хаб не выдал ни одного (или пропуска выключены в конфиге). Владелец хаба
    // и операторы проходят без пропуска - иначе, потеряв все пропуска, владелец остался бы без хаба.
    public static boolean hasRequiredPass(ServerPlayer player, Level level, BlockPos hubPos, TeleportBlockEntity hub) {
        if (!ModConfig.get().hubPasses.get() || !hub.requiresPass()) return true;
        if (player.hasPermissions(2) || player.getUUID().equals(hub.getOwner())) return true;
        Inventory inventory = player.getInventory();
        for (int slot = 0; slot < Inventory.getSelectionSize(); slot++) {
            if (isValidPass(inventory.getItem(slot), level, hubPos, hub)) return true;
        }
        return isValidPass(player.getOffhandItem(), level, hubPos, hub);
    }

    private static boolean isValidPass(ItemStack stack, Level level, BlockPos hubPos, TeleportBlockEntity hub) {
        HubPass pass = HubPass.get(stack);
        return pass != null && pass.isFor(level.dimension(), hubPos) && hub.hasPass(pass.id());
    }

    // Shift+ПКМ предметом по центру хаба: сделать предмет пропуском или отвязать пропуск.
    // Вызывается из HubPassEvents (событие клика по блоку - раньше, чем предмет успеет
    // поставиться/использоваться). true - клик обработан, событие нужно отменить.
    // На клиенте только отменяет клик (решает сервер).
    public static boolean tryPassInteraction(Player player, Level level, BlockPos pos, InteractionHand hand) {
        if (hand != InteractionHand.MAIN_HAND || !player.isShiftKeyDown()) return false;
        ItemStack stack = player.getMainHandItem();
        // Teleport Block (Shift+ПКМ = режим) и крюк для растяжки (приватность) пропуском не становятся
        if (stack.isEmpty() || stack.is(ModItems.TELEPORT_BLOCK_ITEM.get()) || stack.is(Items.TRIPWIRE_HOOK)) return false;
        if (!(level.getBlockState(pos).getBlock() instanceof TeleportBlock)) return false;
        if (!(level.getBlockEntity(pos) instanceof TeleportBlockEntity hub) || !hub.isHubCenter()) return false;
        if (level.isClientSide()) return true;

        if (!ModConfig.get().hubPasses.get()) {
            TeleportMessages.actionBar(player, "teleportblock.message.hub_passes_disabled");
            return true;
        }
        UUID owner = hub.getOwner();
        if (owner != null && !owner.equals(player.getUUID()) && !player.hasPermissions(2)) {
            TeleportMessages.actionBar(player, "teleportblock.message.not_owner");
            return true;
        }

        HubPass existing = HubPass.get(stack);
        if (existing != null) {
            if (existing.isFor(level.dimension(), pos)) {
                hub.removePass(existing.id());
                HubPass.unbind(stack);
                level.playSound(null, pos, SoundEvents.BEACON_DEACTIVATE, SoundSource.PLAYERS, 0.6f, 1.6f);
                TeleportMessages.actionBar(player, "teleportblock.message.hub_pass_removed");
            } else {
                TeleportMessages.actionBar(player, "teleportblock.message.hub_pass_other");
            }
            return true;
        }

        if (!hub.canIssuePass()) {
            TeleportMessages.actionBar(player, "teleportblock.message.hub_pass_limit", TeleportBlockEntity.MAX_HUB_PASSES);
            return true;
        }
        if (owner == null) {
            hub.setOwner(player.getUUID());
        }

        // Пропуск - ровно одна штука: остаток стака уходит в инвентарь (или на землю)
        ItemStack rest = stack.getCount() > 1 ? stack.copyWithCount(stack.getCount() - 1) : ItemStack.EMPTY;
        stack.setCount(1);
        UUID passId = UUID.randomUUID();
        HubPass.bind(stack, level.dimension(), pos, passId);
        hub.addPass(passId);
        if (!rest.isEmpty() && !player.getInventory().add(rest)) {
            player.drop(rest, false);
        }

        level.playSound(null, pos, SoundEvents.ENCHANTMENT_TABLE_USE, SoundSource.PLAYERS, 1.0f, 1.2f);
        if (level instanceof ServerLevel serverLevel) {
            serverLevel.sendParticles(ParticleTypes.ENCHANT, player.getX(), player.getEyeY(), player.getZ(),
                    30, 0.4, 0.4, 0.4, 0.5);
        }
        TeleportMessages.actionBar(player, "teleportblock.message.hub_pass_created");
        return true;
    }

    // Отозванные пропуска "тускнеют" у игрока: хаб удалён, пересобран на новом блоке или пропуск
    // отвязан где-то ещё. Проверяются только хабы в загруженных чанках - выгруженный хаб может
    // по-прежнему существовать, по нему ничего сказать нельзя.
    private static void sweepPasses(ServerPlayer player) {
        Inventory inventory = player.getInventory();
        boolean revoked = false;
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            ItemStack stack = inventory.getItem(slot);
            HubPass pass = HubPass.get(stack);
            if (pass == null) continue;
            ServerLevel hubLevel = player.server.getLevel(pass.dimension());
            if (hubLevel == null) {
                HubPass.unbind(stack);
                revoked = true;
                continue;
            }
            if (!hubLevel.isLoaded(pass.hub())) continue;
            if (!(hubLevel.getBlockEntity(pass.hub()) instanceof TeleportBlockEntity hub) || !hub.hasPass(pass.id())) {
                HubPass.unbind(stack);
                revoked = true;
            }
        }
        if (revoked) {
            inventory.setChanged();
            player.playNotifySound(SoundEvents.BEACON_DEACTIVATE, SoundSource.PLAYERS, 0.5f, 1.6f);
            TeleportMessages.actionBar(player, "teleportblock.message.hub_pass_revoked");
        }
    }
}
