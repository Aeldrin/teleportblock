package com.aeldrin.teleportblock.network;

import com.aeldrin.teleportblock.TeleportBlockMod;
import com.aeldrin.teleportblock.hub.HubManager;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import java.util.ArrayList;
import java.util.List;

// Пакеты мода (2.3, выбор линка в хабе). Обработчики выполняются в главном потоке (по умолчанию
// у PayloadRegistrar). Клиентские обработчики вызывают client.HubSelectionClient только из тела
// лямбды: на выделенном сервере эта лямбда никогда не выполняется, и клиентский класс не грузится.
//   Сервер -> клиент: HubOpen  - открыть выбор (список линков хаба и номер выбранного);
//                     HubClose - закрыть выбор.
//   Клиент -> сервер: HubSelect - подтвердить линк (ПКМ);
//                     HubExit   - выйти из выбора без телепорта (Shift).
// Версия протокола "1": клиент и сервер с разными версиями мода не смогут подключиться друг к другу
// с понятной ошибкой вместо странного поведения.
public final class ModNetwork {
    private static final String VERSION = "1";

    private ModNetwork() {}

    public static void register(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar registrar = event.registrar(VERSION);
        registrar.playToClient(HubOpen.TYPE, HubOpen.STREAM_CODEC,
                (payload, context) -> com.aeldrin.teleportblock.client.HubSelectionClient.open(payload));
        registrar.playToClient(HubClose.TYPE, HubClose.STREAM_CODEC,
                (payload, context) -> com.aeldrin.teleportblock.client.HubSelectionClient.closeFromServer());
        registrar.playToServer(HubSelect.TYPE, HubSelect.STREAM_CODEC, (payload, context) -> {
            if (context.player() instanceof ServerPlayer player) {
                HubManager.onSelect(player, payload.hub(), payload.number());
            }
        });
        registrar.playToServer(HubExit.TYPE, HubExit.STREAM_CODEC, (payload, context) -> {
            if (context.player() instanceof ServerPlayer player) {
                HubManager.onExit(player, payload.hub());
            }
        });
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(TeleportBlockMod.MODID, path);
    }

    // Одна строка списка выбора. Координаты линка игроку не показываются - только номер и имя
    // (если линк назван биркой; пустая строка - имени нет).
    // aimX/Y/Z - куда смотреть, чтобы взгляд указывал ровно на линк: центр блока-линка в мировых
    // координатах, для линка в другом измерении - пересчитанный в масштаб измерения хаба (Незер x8).
    // available = false - линк сейчас недоступен (например, его измерения больше нет): показывается
    // серым, ПКМ по нему выводит причину.
    public record Entry(int number, String name, int color, double aimX, double aimY, double aimZ, boolean available) {
        private void write(RegistryFriendlyByteBuf buf) {
            buf.writeVarInt(number);
            buf.writeUtf(name, 256);
            buf.writeInt(color);
            buf.writeDouble(aimX);
            buf.writeDouble(aimY);
            buf.writeDouble(aimZ);
            buf.writeBoolean(available);
        }

        private static Entry read(RegistryFriendlyByteBuf buf) {
            return new Entry(buf.readVarInt(), buf.readUtf(256), buf.readInt(),
                    buf.readDouble(), buf.readDouble(), buf.readDouble(), buf.readBoolean());
        }
    }

    public record HubOpen(BlockPos hub, int selected, List<Entry> entries) implements CustomPacketPayload {
        public static final Type<HubOpen> TYPE = new Type<>(id("hub_open"));
        public static final StreamCodec<RegistryFriendlyByteBuf, HubOpen> STREAM_CODEC =
                StreamCodec.ofMember(HubOpen::write, HubOpen::read);

        private void write(RegistryFriendlyByteBuf buf) {
            buf.writeBlockPos(hub);
            buf.writeVarInt(selected);
            buf.writeVarInt(entries.size());
            for (Entry entry : entries) {
                entry.write(buf);
            }
        }

        private static HubOpen read(RegistryFriendlyByteBuf buf) {
            BlockPos hub = buf.readBlockPos();
            int selected = buf.readVarInt();
            // Не больше 6 строк: защита от испорченного пакета
            int size = Math.min(buf.readVarInt(), 6);
            List<Entry> entries = new ArrayList<>(size);
            for (int i = 0; i < size; i++) {
                entries.add(Entry.read(buf));
            }
            return new HubOpen(hub, selected, entries);
        }

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public record HubClose() implements CustomPacketPayload {
        public static final Type<HubClose> TYPE = new Type<>(id("hub_close"));
        public static final StreamCodec<RegistryFriendlyByteBuf, HubClose> STREAM_CODEC =
                StreamCodec.unit(new HubClose());

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public record HubSelect(BlockPos hub, int number) implements CustomPacketPayload {
        public static final Type<HubSelect> TYPE = new Type<>(id("hub_select"));
        public static final StreamCodec<RegistryFriendlyByteBuf, HubSelect> STREAM_CODEC =
                StreamCodec.ofMember(HubSelect::write, HubSelect::read);

        private void write(RegistryFriendlyByteBuf buf) {
            buf.writeBlockPos(hub);
            buf.writeVarInt(number);
        }

        private static HubSelect read(RegistryFriendlyByteBuf buf) {
            return new HubSelect(buf.readBlockPos(), buf.readVarInt());
        }

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public record HubExit(BlockPos hub) implements CustomPacketPayload {
        public static final Type<HubExit> TYPE = new Type<>(id("hub_exit"));
        public static final StreamCodec<RegistryFriendlyByteBuf, HubExit> STREAM_CODEC =
                StreamCodec.ofMember(HubExit::write, HubExit::read);

        private void write(RegistryFriendlyByteBuf buf) {
            buf.writeBlockPos(hub);
        }

        private static HubExit read(RegistryFriendlyByteBuf buf) {
            return new HubExit(buf.readBlockPos());
        }

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }
}
