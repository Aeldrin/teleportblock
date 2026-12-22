package com.aeldrin.teleportblock.mixin;

import com.aeldrin.teleportblock.hub.HubPass;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

// Пропуск хаба (2.3) не подходит ни под один ингредиент: из него нельзя скрафтить предмет, его
// нельзя переплавить, использовать в камнерезе, кузнечном столе и т.д. Ingredient.test - общая
// точка проверки для всех рецептов (и для ингредиентов других модов: NeoForge передаёт проверку
// своим ингредиентам изнутри этого же метода).
@Mixin(Ingredient.class)
public abstract class IngredientMixin {

    @Inject(method = "test(Lnet/minecraft/world/item/ItemStack;)Z", at = @At("HEAD"), cancellable = true)
    private void teleportblock$rejectHubPass(ItemStack stack, CallbackInfoReturnable<Boolean> cir) {
        if (stack != null && HubPass.isPass(stack)) {
            cir.setReturnValue(false);
        }
    }
}
