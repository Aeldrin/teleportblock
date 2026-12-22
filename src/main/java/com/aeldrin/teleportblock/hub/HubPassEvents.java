package com.aeldrin.teleportblock.hub;

import com.aeldrin.teleportblock.block.TeleportBlock;
import net.minecraft.world.InteractionResult;
import net.neoforged.neoforge.common.util.TriState;
import net.neoforged.neoforge.event.entity.living.LivingEntityUseItemEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.furnace.FurnaceFuelBurnTimeEvent;

// Пропуск хаба (2.3): привязка/отвязка и "неинтерактивность" предмета-пропуска.
// События срабатывают и на клиенте, и на сервере - отмена на обеих сторонах, чтобы клиент не
// предсказывал действие, которое сервер всё равно отменит (не было бы "мигания" поставленного
// блока или съеденной еды). Регистрируются в TeleportBlockMod на игровой шине.
// Крафт и другие рецепты (печь, наковальня, камнерез...) запрещает IngredientMixin: пропуск не
// подходит ни под один ингредиент.
public final class HubPassEvents {

    private HubPassEvents() {}

    // Клик предметом по блоку. Сначала - привязка пропуска (Shift+ПКМ по центру хаба), потом -
    // запрет использования пропуска: его нельзя поставить, вылить, вставить в блок (компостер,
    // проигрыватель, кафедра...). Клик пропуском по самому Teleport Block остаётся рабочим: так
    // открывается выбор линка в хабе.
    public static void onRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
        if (HubManager.tryPassInteraction(event.getEntity(), event.getLevel(), event.getPos(), event.getHand())) {
            event.setCanceled(true);
            event.setCancellationResult(InteractionResult.SUCCESS);
            return;
        }
        if (!HubPass.isPass(event.getItemStack())) return;
        event.setUseItem(TriState.FALSE);
        if (!(event.getLevel().getBlockState(event.getPos()).getBlock() instanceof TeleportBlock)) {
            event.setUseBlock(TriState.FALSE);
        }
    }

    // Использование в воздухе: еда, зелья, броски, щит, лук...
    public static void onRightClickItem(PlayerInteractEvent.RightClickItem event) {
        if (HubPass.isPass(event.getItemStack())) {
            event.setCanceled(true);
            event.setCancellationResult(InteractionResult.PASS);
        }
    }

    // Использование на существе: кормление, поводок, ножницы, бирка...
    public static void onEntityInteract(PlayerInteractEvent.EntityInteract event) {
        if (HubPass.isPass(event.getItemStack())) {
            event.setCanceled(true);
            event.setCancellationResult(InteractionResult.PASS);
        }
    }

    public static void onEntityInteractSpecific(PlayerInteractEvent.EntityInteractSpecific event) {
        if (HubPass.isPass(event.getItemStack())) {
            event.setCanceled(true);
            event.setCancellationResult(InteractionResult.PASS);
        }
    }

    // Страховка для использования, начатого в обход событий клика (другие моды)
    public static void onUseItemStart(LivingEntityUseItemEvent.Start event) {
        if (HubPass.isPass(event.getItem())) {
            event.setCanceled(true);
        }
    }

    // Пропуск не горит в печи как топливо
    public static void onFuelBurnTime(FurnaceFuelBurnTimeEvent event) {
        if (HubPass.isPass(event.getItemStack())) {
            event.setBurnTime(0);
        }
    }
}
