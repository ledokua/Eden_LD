package net.ledok.eden_ld.mixin.stats;

import net.ledok.eden_ld.combat.Lifesteal;
import net.minecraft.network.protocol.game.ClientboundUpdateAttributesPacket;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

import java.util.Collection;
import java.util.List;

/** Clients never get Eden's hidden mrpg_lib switch-off ({@link Lifesteal#MRPG_OFF}), so stat panels show real values. */
@Mixin(ClientboundUpdateAttributesPacket.class)
abstract class AttributePacketMixin {

    @ModifyArg(method = "<init>(ILjava/util/Collection;)V", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/network/protocol/game/ClientboundUpdateAttributesPacket$AttributeSnapshot;<init>(Lnet/minecraft/core/Holder;DLjava/util/Collection;)V"),
            index = 2)
    private Collection<AttributeModifier> eden_ld$hideMrpgOff(Collection<AttributeModifier> modifiers) {
        for (AttributeModifier modifier : modifiers) {
            if (modifier.id().equals(Lifesteal.MRPG_OFF)) {
                return List.copyOf(modifiers.stream().filter(m -> !m.id().equals(Lifesteal.MRPG_OFF)).toList());
            }
        }
        return modifiers;
    }
}
