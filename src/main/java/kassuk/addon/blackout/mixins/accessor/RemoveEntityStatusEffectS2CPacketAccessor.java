package kassuk.addon.blackout.mixins.accessor;

import net.minecraft.network.packet.s2c.play.RemoveEntityStatusEffectS2CPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(RemoveEntityStatusEffectS2CPacket.class)
public interface RemoveEntityStatusEffectS2CPacketAccessor {
    @Accessor("entityId")
    int blackoutAddon$getEntityId();
}
