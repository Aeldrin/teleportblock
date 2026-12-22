package com.aeldrin.teleportblock.client;

import com.aeldrin.teleportblock.TeleportBlockMod;
import com.aeldrin.teleportblock.hub.HubPass;
import com.aeldrin.teleportblock.network.ModNetwork;
import net.minecraft.ChatFormatting;
import net.minecraft.Util;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.event.entity.player.ItemTooltipEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

import java.util.List;

// Хаб (2.3), клиентская часть выбора линка.
// Сервер присылает список линков (HubOpen) - над хотбаром показывается строка подписей в стиле
// ванильного имени предмета: выбранный линк в центре, соседние по бокам, тусклее. Прокрутка плавная
// (строка догоняет выбранный номер), появление и исчезновение - плавное затухание.
// Звуки - ванильные звуки интерфейса: щелчок кнопки при прокрутке, звук уведомления при
// открытии и закрытии.
//   - Колёсико: переключает линк (вместо слотов хотбара - иначе менялся бы предмет в руке, а
//     пропуск должен оставаться в руке). Камера плавно поворачивается ровно на выбранный линк.
//   - ПКМ: подтвердить (вместо обычного действия - иначе Teleport Block в руке поставился бы).
//   - Shift: быстрый выход из выбора без телепорта. Снова войти, не сходя с блока, - ПКМ по хабу.
// Решает всё сервер: клиент только показывает и отправляет номер.
// Анимации считаются по реальному времени кадра (RenderFrameEvent), а не по тикам - так они
// плавные при любом FPS.
@EventBusSubscriber(modid = TeleportBlockMod.MODID, value = Dist.CLIENT)
public final class HubSelectionClient {

    public static final ResourceLocation LAYER_ID =
            ResourceLocation.fromNamespaceAndPath(TeleportBlockMod.MODID, "hub_selection");

    // Промежуток между подписями, пиксели интерфейса
    private static final float GAP = 18f;
    // Самое длинное имя на подписи, дальше - многоточие
    private static final int MAX_NAME_WIDTH = 110;
    // Цвет дальних подписей (тёмно-серый, как неактивный текст ванили)
    private static final int NEIGHBOR_COLOR = 0x555555;
    // Строка подписей над нижним краем экрана: выше строки действий (сообщения мода видны)
    private static final int BOTTOM_OFFSET = 86;
    // Длительность поворота камеры к линку, мс
    private static final long ROTATE_MS = 320L;
    // Скорость затухания и прокрутки карусели (чем больше - тем быстрее догоняет)
    private static final float FADE_SPEED = 10f;
    private static final float SCROLL_SPEED = 14f;
    // Защита от удержания ПКМ: повтор подтверждения не чаще раза в 300 мс
    private static final long CONFIRM_REPEAT_MS = 300L;

    private static boolean open;
    private static @Nullable BlockPos hub;
    private static List<ModNetwork.Entry> entries = List.of();
    private static int selected;

    // Анимация
    private static float fade;
    private static float shownIndex;
    private static long lastFrameMs;
    private static boolean rotating;
    private static long rotateStartMs;
    private static float fromYaw, fromPitch, toYaw, toPitch;
    private static long lastConfirmMs;

    private HubSelectionClient() {}

    // ===========================================================================================
    // Пакеты сервера
    // ===========================================================================================

    public static void open(ModNetwork.HubOpen payload) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || payload.entries().isEmpty()) return;
        boolean sameHub = open && payload.hub().equals(hub);
        hub = payload.hub();
        entries = List.copyOf(payload.entries());
        selected = 0;
        for (int i = 0; i < entries.size(); i++) {
            if (entries.get(i).number() == payload.selected()) {
                selected = i;
                break;
            }
        }
        if (!sameHub) {
            shownIndex = selected;
            mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_TOAST_IN, 1.0f, 1.0f));
        }
        open = true;
        startRotation();
    }

    public static void closeFromServer() {
        open = false;
        rotating = false;
    }

    private static void exitByPlayer() {
        if (!open) return;
        if (hub != null) {
            PacketDistributor.sendToServer(new ModNetwork.HubExit(hub));
        }
        open = false;
        rotating = false;
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_TOAST_OUT, 1.0f, 1.0f));
    }

    // ===========================================================================================
    // Ввод
    // ===========================================================================================

    @SubscribeEvent
    public static void onScroll(InputEvent.MouseScrollingEvent event) {
        if (!open) return;
        event.setCanceled(true);
        double delta = event.getScrollDeltaY();
        if (delta == 0) return;
        // Колёсико вверх - предыдущий номер, вниз - следующий (как список сверху вниз)
        move(delta > 0 ? -1 : 1);
    }

    private static void move(int direction) {
        int next = Mth.clamp(selected + direction, 0, entries.size() - 1);
        if (next == selected) return;
        selected = next;
        startRotation();
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0f));
    }

    @SubscribeEvent
    public static void onInteraction(InputEvent.InteractionKeyMappingTriggered event) {
        if (!open || !event.isUseItem()) return;
        // Событие приходит по разу на каждую руку; отмена первой (основной) обрывает обработку целиком
        event.setCanceled(true);
        event.setSwingHand(false);
        if (event.getHand() != InteractionHand.MAIN_HAND) return;
        long now = Util.getMillis();
        if (now - lastConfirmMs < CONFIRM_REPEAT_MS) return;
        lastConfirmMs = now;
        if (hub != null && selected < entries.size()) {
            PacketDistributor.sendToServer(new ModNetwork.HubSelect(hub, entries.get(selected).number()));
        }
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        if (!open) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) {
            open = false;
            rotating = false;
            return;
        }
        // Быстрый выход
        if (mc.screen == null && mc.options.keyShift.isDown()) {
            exitByPlayer();
        }
    }

    // ===========================================================================================
    // Анимации (каждый кадр)
    // ===========================================================================================

    @SubscribeEvent
    public static void onRenderFrame(RenderFrameEvent.Pre event) {
        long now = Util.getMillis();
        float dt = lastFrameMs == 0 ? 0f : Math.min((now - lastFrameMs) / 1000f, 0.1f);
        lastFrameMs = now;

        float targetFade = open ? 1f : 0f;
        fade += (targetFade - fade) * Math.min(1f, dt * FADE_SPEED);
        if (Math.abs(targetFade - fade) < 0.005f) fade = targetFade;
        shownIndex += (selected - shownIndex) * Math.min(1f, dt * SCROLL_SPEED);
        if (Math.abs(selected - shownIndex) < 0.001f) shownIndex = selected;

        if (rotating) {
            LocalPlayer player = Minecraft.getInstance().player;
            if (player == null || !open) {
                rotating = false;
                return;
            }
            float t = Math.min(1f, (now - rotateStartMs) / (float) ROTATE_MS);
            // Плавное замедление к концу (ease-out cubic)
            float eased = 1f - (1f - t) * (1f - t) * (1f - t);
            float yaw = fromYaw + (toYaw - fromYaw) * eased;
            float pitch = fromPitch + (toPitch - fromPitch) * eased;
            // Прошлое значение тоже: камера интерполирует между прошлым и текущим поворотом
            player.setYRot(yaw);
            player.yRotO = yaw;
            player.setXRot(pitch);
            player.xRotO = pitch;
            if (t >= 1f) rotating = false;
        }
    }

    // Поворот ровно на выбранный линк: из глаз игрока на центр блока-линка (точку считает сервер,
    // с учётом кораблей Sable и масштаба другого измерения). Поворот по кратчайшему пути.
    private static void startRotation() {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null || selected >= entries.size()) return;
        ModNetwork.Entry entry = entries.get(selected);
        Vec3 eye = player.getEyePosition();
        double dx = entry.aimX() - eye.x;
        double dy = entry.aimY() - eye.y;
        double dz = entry.aimZ() - eye.z;
        double horizontal = Math.sqrt(dx * dx + dz * dz);
        float targetYaw = (float) (Mth.atan2(dz, dx) * Mth.RAD_TO_DEG) - 90.0F;
        float targetPitch = Mth.clamp((float) (-(Mth.atan2(dy, horizontal) * Mth.RAD_TO_DEG)), -90.0F, 90.0F);

        fromYaw = player.getYRot();
        fromPitch = player.getXRot();
        toYaw = fromYaw + Mth.wrapDegrees(targetYaw - fromYaw);
        toPitch = targetPitch;
        rotateStartMs = Util.getMillis();
        rotating = true;
    }

    // ===========================================================================================
    // Карусель (слой интерфейса - регистрация в ClientModEvents)
    // Только текст, как ванильное имя предмета над хотбаром: без фона, обычный шрифт с тенью.
    // Выбранный линк - в центре, цветом линка, с полоской того же цвета под ним; соседние - по
    // бокам, мельче, серые и тем прозрачнее, чем дальше. Подписи: "3 \u00B7 Шахта" или просто "3".
    // Расстояния между подписями считаются по их ширине, поэтому длинные имена не наезжают друг
    // на друга.
    // ===========================================================================================

    public static void renderHud(GuiGraphics graphics, DeltaTracker deltaTracker) {
        Minecraft mc = Minecraft.getInstance();
        if (fade < 0.02f || entries.isEmpty() || mc.options.hideGui || mc.player == null) return;
        Font font = mc.font;
        int centerX = graphics.guiWidth() / 2;
        int y = graphics.guiHeight() - BOTTOM_OFFSET;

        // Центры подписей на одной линии (выбранная в масштабе 1), затем сдвиг так, чтобы в центре
        // экрана оказалась плавно догоняющая позиция shownIndex
        int count = entries.size();
        Component[] labels = new Component[count];
        float[] centers = new float[count];
        for (int i = 0; i < count; i++) {
            labels[i] = label(entries.get(i), font);
            if (i > 0) {
                centers[i] = centers[i - 1] + (font.width(labels[i - 1]) + font.width(labels[i])) / 2f + GAP;
            }
        }
        int lower = Mth.clamp(Mth.floor(shownIndex), 0, count - 1);
        int upper = Math.min(lower + 1, count - 1);
        float shift = Mth.lerp(shownIndex - lower, centers[lower], centers[upper]);

        for (int i = 0; i < count; i++) {
            float distance = Math.abs(i - shownIndex);
            float alpha = fade * Mth.clamp(1f - distance * 0.4f, 0f, 1f);
            // Альфа меньше 4/255 шрифт считает непрозрачной - такие подписи не рисуем вовсе
            if (alpha < 0.05f) continue;
            ModNetwork.Entry entry = entries.get(i);
            int linkColor = !entry.available() ? 0x7F7F7F : entry.color() == -1 ? 0xFFFFFF : entry.color();
            // Чем дальше от центра, тем ближе цвет к серому и тем мельче подпись
            float near = 1f - Math.min(distance, 1f);
            int color = lerpColor(NEIGHBOR_COLOR, linkColor, near);
            float scale = 1f - Math.min(distance, 1f) * 0.2f;
            float x = centerX + centers[i] - shift;

            graphics.pose().pushPose();
            graphics.pose().translate(x, y, 0);
            graphics.pose().scale(scale, scale, 1f);
            graphics.drawCenteredString(font, labels[i], 0, 0, withAlpha(color, alpha));
            graphics.pose().popPose();

            // Полоска цвета линка под выбранной подписью
            if (i == selected) {
                int half = font.width(labels[i]) / 2;
                int barX = Math.round(x);
                graphics.fill(barX - half, y + 11, barX + half, y + 12, withAlpha(linkColor, alpha));
            }
        }
    }

    // "3 \u00B7 Шахта" для названного линка, просто "3" - для безымянного
    private static Component label(ModNetwork.Entry entry, Font font) {
        if (entry.name().isEmpty()) {
            return Component.literal(String.valueOf(entry.number()));
        }
        String name = entry.name();
        if (font.width(name) > MAX_NAME_WIDTH) {
            name = font.plainSubstrByWidth(name, MAX_NAME_WIDTH - font.width("...")) + "...";
        }
        return Component.literal(entry.number() + " \u00B7 " + name);
    }

    private static int lerpColor(int from, int to, float t) {
        int r = Math.round(Mth.lerp(t, (from >> 16) & 0xFF, (to >> 16) & 0xFF));
        int g = Math.round(Mth.lerp(t, (from >> 8) & 0xFF, (to >> 8) & 0xFF));
        int b = Math.round(Mth.lerp(t, from & 0xFF, to & 0xFF));
        return (r << 16) | (g << 8) | b;
    }

    private static int withAlpha(int rgb, float alpha) {
        int a = Mth.clamp((int) (alpha * 255f), 0, 255);
        return (a << 24) | (rgb & 0xFFFFFF);
    }

    // ===========================================================================================
    // Подсказка у пропуска
    // ===========================================================================================

    @SubscribeEvent
    public static void onTooltip(ItemTooltipEvent event) {
        if (!HubPass.isPass(event.getItemStack())) return;
        event.getToolTip().add(Component.translatable("teleportblock.pass.tooltip").withStyle(ChatFormatting.LIGHT_PURPLE));
        event.getToolTip().add(Component.translatable("teleportblock.pass.tooltip.usage").withStyle(ChatFormatting.GRAY));
    }
}
