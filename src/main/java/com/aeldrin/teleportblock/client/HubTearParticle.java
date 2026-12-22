package com.aeldrin.teleportblock.client;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.particle.SpriteSet;
import net.minecraft.client.particle.TextureSheetParticle;
import net.minecraft.core.particles.SimpleParticleType;
import org.jetbrains.annotations.Nullable;

// Слеза плачущего обсидиана, летящая к центру хаба (2.3).
// Спрайт и цвет - как у ванильной падающей слезы (drip_fall, цвет из DripParticle), спрайт берётся
// из ванильного атласа частиц по ссылке (particles/hub_tear.json), своей копии текстуры нет.
// Движение - как у частицы портала: позиция = старт + смещение * плавная кривая от 0 до 1, поэтому
// слеза отрывается от блока медленно, разгоняется и "впитывается" в хаб, уменьшаясь в конце.
public class HubTearParticle extends TextureSheetParticle {

    private final double xStart;
    private final double yStart;
    private final double zStart;
    private final double dx;
    private final double dy;
    private final double dz;
    private final float baseSize;

    protected HubTearParticle(ClientLevel level, double x, double y, double z, double dx, double dy, double dz) {
        super(level, x, y, z);
        this.xStart = x;
        this.yStart = y;
        this.zStart = z;
        this.dx = dx;
        this.dy = dy;
        this.dz = dz;
        this.xd = 0;
        this.yd = 0;
        this.zd = 0;
        this.hasPhysics = false;
        this.gravity = 0;
        this.setColor(0.51171875F, 0.03125F, 0.890625F);
        this.baseSize = 0.11F + this.random.nextFloat() * 0.04F;
        this.quadSize = baseSize;
        // Чем дальше блок, тем дольше летит: 1.5-2.5 секунды
        double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
        this.lifetime = 30 + (int) (distance * 3.0) + this.random.nextInt(8);
    }

    @Override
    public ParticleRenderType getRenderType() {
        return ParticleRenderType.PARTICLE_SHEET_OPAQUE;
    }

    @Override
    public void tick() {
        this.xo = this.x;
        this.yo = this.y;
        this.zo = this.z;
        if (this.age++ >= this.lifetime) {
            this.remove();
            return;
        }
        float t = (float) this.age / (float) this.lifetime;
        // Плавный старт и разгон к концу (ease-in quad), с лёгким провисанием по дуге в середине пути
        float eased = t * t;
        double sag = Math.sin(t * Math.PI) * 0.35;
        this.setPos(xStart + dx * eased, yStart + dy * eased - sag, zStart + dz * eased);
        // Последняя четверть пути - слеза "впитывается" и исчезает
        this.quadSize = t > 0.75F ? baseSize * (1.0F - (t - 0.75F) / 0.25F) : baseSize;
    }

    // Слёзы слегка светятся, как у ванильного плачущего обсидиана в темноте
    @Override
    public int getLightColor(float partialTick) {
        int light = super.getLightColor(partialTick);
        int block = Math.max((light >> 4) & 0xF, 10);
        return (light & 0xFFFF0000) | (block << 4);
    }

    public static class Provider implements ParticleProvider<SimpleParticleType> {
        private final SpriteSet sprites;

        public Provider(SpriteSet sprites) {
            this.sprites = sprites;
        }

        @Override
        public @Nullable Particle createParticle(SimpleParticleType type, ClientLevel level,
                                                 double x, double y, double z, double dx, double dy, double dz) {
            HubTearParticle particle = new HubTearParticle(level, x, y, z, dx, dy, dz);
            particle.pickSprite(sprites);
            return particle;
        }
    }
}
