package net.ledok.eden_ld.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

/**
 * The player's title (1.3.134) as a smaller line above the name tag, drawn inside
 * {@code EntityRenderer.renderNameTag} right after its own pose is popped (features review finding 14). Drawing it
 * there instead of in {@code PlayerRenderer.renderNameTag} keeps it in the window where Iris tags the text as
 * {@code minecraft:name_tag} (so shader packs shade the title like the name), and skips it whenever another mod
 * cancels the name tag (ProviHealth's {@code replaceLabels}), so a title never floats alone. After that pop the pose
 * is {@code PlayerRenderer}'s again, with a below-name score's lift in place, which is what
 * {@code ClientTitles.renderAboveName} builds on. Only the name call draws it, not the below-name score's call.
 */
@Mixin(EntityRenderer.class)
public abstract class EntityRendererTitleMixin {

    @Inject(
            method = "renderNameTag(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/network/chat/Component;"
                    + "Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;IF)V",
            at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/PoseStack;popPose()V",
                    shift = At.Shift.AFTER))
    private void eden_ld$titleAboveName(Entity entity, Component component, PoseStack poseStack,
                                        MultiBufferSource bufferSource, int packedLight, float partialTick,
                                        CallbackInfo ci) {
        if (entity instanceof AbstractClientPlayer player && !eden_ld$belowNameScore(component)) {
            net.ledok.eden_ld.client.hub.ClientTitles.renderAboveName(player, poseStack, bufferSource, packedLight,
                    partialTick);
        }
    }

    /**
     * {@code PlayerRenderer}'s below-name score line: built as {@code empty + score + SPACE + objective name}, with
     * the shared {@link CommonComponents#SPACE} instance in the middle. The name line (ours, see
     * {@code PlayerRendererMixin}) never holds that instance, so an identity check tells the two calls apart without
     * state shared between the two mixins.
     */
    @Unique
    private static boolean eden_ld$belowNameScore(Component component) {
        List<Component> parts = component.getSiblings();
        return parts.size() == 3 && parts.get(1) == CommonComponents.SPACE;
    }
}
