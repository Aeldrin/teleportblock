package com.aeldrin.teleportblock.hub;

import com.aeldrin.teleportblock.ModDataComponents;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

import java.util.Optional;
import java.util.UUID;

// Пропуск хаба (2.3) - компонент предмета teleportblock:hub_pass. Действует, когда лежит в хотбаре
// (или во второй руке) - см. HubManager.hasRequiredPass.
// Пропуском становится любой предмет (кроме Teleport Block и крюка для растяжки): владелец хаба
// делает Shift+ПКМ этим предметом по центру хаба. Тем же жестом пропуск отвязывается.
// Пропуск:
//   - светится, как зачарованный, но своим цветом (клиент: PassGlint + ItemRendererMixin);
//   - имя фиолетовое (редкость EPIC);
//   - не стакается (размер стака 1);
//   - перестаёт работать как предмет: его нельзя съесть, использовать, поставить, скрафтить из него,
//     сжечь как топливо и т.д. (HubPassEvents + IngredientMixin).
// При отвязке (или если хаб удалили / отозвали пропуск) предмет "тускнеет" - возвращается к
// прежнему виду: редкость, размер стака и свечение восстанавливаются из сохранённых значений.
// id - номер этого пропуска: хаб хранит набор выданных id (TeleportBlockEntity.hubPasses), и пропуск
// действует, только пока его id там есть.
public record HubPass(ResourceKey<Level> dimension, BlockPos hub, UUID id,
                      Rarity originalRarity, int originalMaxStack, Optional<Boolean> originalGlint) {

    public static final Codec<HubPass> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Level.RESOURCE_KEY_CODEC.fieldOf("dimension").forGetter(HubPass::dimension),
            BlockPos.CODEC.fieldOf("hub").forGetter(HubPass::hub),
            UUIDUtil.CODEC.fieldOf("id").forGetter(HubPass::id),
            Rarity.CODEC.fieldOf("original_rarity").forGetter(HubPass::originalRarity),
            Codec.INT.fieldOf("original_max_stack").forGetter(HubPass::originalMaxStack),
            Codec.BOOL.optionalFieldOf("original_glint").forGetter(HubPass::originalGlint)
    ).apply(instance, HubPass::new));

    public static final StreamCodec<ByteBuf, HubPass> STREAM_CODEC = ByteBufCodecs.fromCodec(CODEC);

    public boolean isFor(ResourceKey<Level> hubDimension, BlockPos hubPos) {
        return dimension.equals(hubDimension) && hub.equals(hubPos);
    }

    public static @Nullable HubPass get(ItemStack stack) {
        return stack.isEmpty() ? null : stack.get(ModDataComponents.HUB_PASS.get());
    }

    public static boolean isPass(ItemStack stack) {
        return get(stack) != null;
    }

    // Превратить предмет (ровно 1 штуку - стак делится заранее) в пропуск хаба
    public static void bind(ItemStack stack, ResourceKey<Level> hubDimension, BlockPos hubPos, UUID id) {
        Rarity rarity = stack.get(DataComponents.RARITY);
        HubPass pass = new HubPass(hubDimension, hubPos, id,
                rarity != null ? rarity : Rarity.COMMON,
                stack.getMaxStackSize(),
                Optional.ofNullable(stack.get(DataComponents.ENCHANTMENT_GLINT_OVERRIDE)));
        stack.set(DataComponents.MAX_STACK_SIZE, 1);
        stack.set(DataComponents.RARITY, Rarity.EPIC);
        stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        stack.set(ModDataComponents.HUB_PASS.get(), pass);
    }

    // Вернуть предмету прежний вид. set() значением, совпадающим с прототипом предмета, убирает
    // правку компонента целиком (PatchedDataComponentMap.set), поэтому обычный предмет после
    // отвязки ничем не отличается от нового.
    public static void unbind(ItemStack stack) {
        HubPass pass = get(stack);
        if (pass == null) return;
        stack.remove(ModDataComponents.HUB_PASS.get());
        stack.set(DataComponents.RARITY, pass.originalRarity());
        stack.set(DataComponents.MAX_STACK_SIZE, pass.originalMaxStack());
        if (pass.originalGlint().isPresent()) {
            stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, pass.originalGlint().get());
        } else {
            stack.remove(DataComponents.ENCHANTMENT_GLINT_OVERRIDE);
        }
    }
}
