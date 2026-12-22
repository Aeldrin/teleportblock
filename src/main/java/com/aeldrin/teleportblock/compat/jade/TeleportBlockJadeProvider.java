package com.aeldrin.teleportblock.compat.jade;

import com.aeldrin.teleportblock.ModConfig;
import com.aeldrin.teleportblock.block.TeleportBlock;
import com.aeldrin.teleportblock.block.entity.TeleportBlockEntity;
import com.aeldrin.teleportblock.compat.sable.SableCompat;
import net.minecraft.ChatFormatting;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import snownee.jade.api.BlockAccessor;
import snownee.jade.api.IBlockComponentProvider;
import snownee.jade.api.IServerDataProvider;
import snownee.jade.api.ITooltip;
import snownee.jade.api.config.IPluginConfig;

public class TeleportBlockJadeProvider implements IBlockComponentProvider, IServerDataProvider<BlockAccessor> {

    public static final TeleportBlockJadeProvider INSTANCE = new TeleportBlockJadeProvider();
    public static final ResourceLocation UID = ResourceLocation.fromNamespaceAndPath("teleportblock", "teleport_block");

    @Override
    public void appendTooltip(ITooltip tooltip, BlockAccessor accessor, IPluginConfig config) {
        CompoundTag data = accessor.getServerData();

        // Show link name with link color if available
        if (data.contains("link_name")) {
            String name = data.getString("link_name");
            MutableComponent nameComponent = Component.literal("\"" + name + "\"");
            if (data.contains("link_color")) {
                int color = data.getInt("link_color");
                nameComponent = nameComponent.withStyle(Style.EMPTY.withColor(TextColor.fromRgb(color)));
            } else {
                nameComponent = nameComponent.withStyle(ChatFormatting.YELLOW);
            }
            tooltip.add(nameComponent);
        }

        // Центр хаба (2.3): состояние сборки, число линков, нужен ли пропуск
        if (data.getBoolean("hub")) {
            if (data.getBoolean("hub_active")) {
                tooltip.add(Component.literal("\u25CF ").withStyle(ChatFormatting.LIGHT_PURPLE)
                        .append(Component.translatable("teleportblock.jade.hub").withStyle(ChatFormatting.LIGHT_PURPLE)));
            } else {
                tooltip.add(Component.translatable("teleportblock.jade.hub_inactive", data.getInt("hub_missing"))
                        .withStyle(ChatFormatting.RED));
            }
            tooltip.add(Component.translatable("teleportblock.jade.hub_links", data.getInt("hub_links"), data.getInt("hub_max"))
                    .withStyle(ChatFormatting.GRAY));
            if (data.getBoolean("private")) {
                tooltip.add(Component.translatable("teleportblock.jade.private").withStyle(ChatFormatting.GOLD));
            }
            if (data.getBoolean("hub_pass")) {
                tooltip.add(Component.translatable("teleportblock.jade.hub_pass").withStyle(ChatFormatting.GOLD));
            }
            return;
        }

        if (data.getBoolean("linked")) {
            // Colored "● Linked" indicator
            MutableComponent statusIcon;
            if (data.contains("link_color")) {
                int color = data.getInt("link_color");
                statusIcon = Component.literal("● ")
                        .withStyle(Style.EMPTY.withColor(TextColor.fromRgb(color)));
            } else {
                statusIcon = Component.literal("● ")
                        .withStyle(ChatFormatting.GREEN);
            }

            tooltip.add(statusIcon.append(
                    Component.translatable("teleportblock.jade.linked")
                            .withStyle(ChatFormatting.GREEN)));

            // Линк хаба (2.3): номер в хабе
            if (data.contains("hub_number")) {
                tooltip.add(Component.translatable("teleportblock.jade.hub_spoke", data.getInt("hub_number"))
                        .withStyle(ChatFormatting.LIGHT_PURPLE));
            }

            // Приватная пара (2.3)
            if (data.getBoolean("private")) {
                tooltip.add(Component.translatable("teleportblock.jade.private")
                        .withStyle(ChatFormatting.GOLD));
            }

            if (data.getBoolean("waystone")) {
                tooltip.add(Component.translatable("teleportblock.jade.linked_waystone")
                        .withStyle(ChatFormatting.AQUA));
            } else {
                MutableComponent coords = Component.literal(
                        data.getInt("tx") + ", " + data.getInt("ty") + ", " + data.getInt("tz"));
                // Партнёр в другом измерении (2.2) - дописываем название измерения.
                // Ключ teleportblock.dimension.<namespace>.<path> переведён для ванильных миров;
                // для модовых измерений показывается их id (например aether:the_aether).
                if (data.contains("tdim")) {
                    String dim = data.getString("tdim");
                    ResourceLocation dimId = ResourceLocation.tryParse(dim);
                    Component dimName = dimId != null
                            ? Component.translatableWithFallback(
                                    "teleportblock.dimension." + dimId.getNamespace() + "." + dimId.getPath(), dim)
                            : Component.literal(dim);
                    coords = coords.append(" (").append(dimName).append(")");
                }
                tooltip.add(coords.withStyle(ChatFormatting.GRAY));
            }
        } else {
            tooltip.add(Component.translatable("teleportblock.jade.not_linked")
                    .withStyle(ChatFormatting.RED));
        }
    }

    @Override
    public void appendServerData(CompoundTag data, BlockAccessor accessor) {
        if (accessor.getBlockEntity() instanceof TeleportBlockEntity be) {
            // Центр хаба (2.3)
            if (be.isHubCenter()) {
                data.putBoolean("hub", true);
                data.putBoolean("hub_active", be.isHubActive());
                if (!be.isHubActive()) {
                    data.putInt("hub_missing", TeleportBlock.missingHubBlocks(accessor.getLevel(), accessor.getPosition()));
                }
                data.putInt("hub_links", be.getHubSpokes().size());
                data.putInt("hub_max", TeleportBlockEntity.MAX_HUB_SPOKES);
                data.putBoolean("private", be.isPrivate());
                data.putBoolean("hub_pass", be.requiresPass() && ModConfig.get().hubPasses.get());
                if (be.getLinkName() != null) {
                    data.putString("link_name", be.getLinkName());
                }
                return;
            }
            // Линк хаба (2.3): номер берём у хаба, только если его чанк загружен (не грузим ради подсказки)
            Level hubLevel = be.getPartnerLevel();
            if (be.getTarget() != null && hubLevel != null && hubLevel.isLoaded(be.getTarget())
                    && hubLevel.getBlockEntity(be.getTarget()) instanceof TeleportBlockEntity hub) {
                TeleportBlockEntity.HubSpoke spoke = hub.getSpoke(accessor.getLevel().dimension(), accessor.getPosition());
                if (spoke != null) {
                    data.putInt("hub_number", spoke.number());
                }
            }
            boolean linkedToBlock = be.getTarget() != null;
            boolean linkedToWaystone = be.getWaystoneTarget() != null;
            boolean linked = linkedToBlock || linkedToWaystone;
            data.putBoolean("linked", linked);
            data.putBoolean("waystone", linkedToWaystone);
            data.putBoolean("private", be.isPrivate());

            if (linkedToBlock) {
                // 2.2: проекция в мире партнёра (он может быть в другом измерении)
                Level partnerLevel = be.getPartnerLevel() != null ? be.getPartnerLevel() : accessor.getLevel();
                Vec3 real = SableCompat.toGlobalPos(partnerLevel, Vec3.atCenterOf(be.getTarget()));
                if (be.isCrossDimension()) {
                    data.putString("tdim", be.getTargetDimension().location().toString());
                }
                data.putInt("tx", (int) real.x);
                data.putInt("ty", (int) real.y);
                data.putInt("tz", (int) real.z);
            }

            // NEW: Send link name and color to client
            if (be.getLinkName() != null) {
                data.putString("link_name", be.getLinkName());
            }
            if (be.hasLinkColor()) {
                data.putInt("link_color", be.getLinkColor());
            }
        }
    }

    @Override
    public ResourceLocation getUid() {
        return UID;
    }
}