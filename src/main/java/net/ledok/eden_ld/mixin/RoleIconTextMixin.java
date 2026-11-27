package net.ledok.eden_ld.mixin;

import net.ledok.eden_ld.chat.RoleIcons;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.FilteredText;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import java.util.List;

/**
 * Features review finding 3: role icons ({@code chat.RoleIcons}) only for their role's members in plain vanilla text
 * too. Eden clients draw a role icon's character in any text, so a player who pasted the staff icon's character onto a
 * sign, into an anvil name or a book could pose as staff ("[icon] Admin"). Sign lines, the anvil's new name, and book
 * pages and titles lose the role-icon characters the writer may not use before vanilla stores them; a staff member
 * keeps their own. All of it runs where vanilla handles the packet, on the server thread.
 */
@Mixin(ServerGamePacketListenerImpl.class)
public abstract class RoleIconTextMixin {

    @Shadow
    public ServerPlayer player;

    @ModifyVariable(method = "updateSignText", at = @At("HEAD"), argsOnly = true)
    private List<FilteredText> eden_ld$signLines(List<FilteredText> lines) {
        return RoleIcons.stripForeign(lines, this.player);
    }

    @ModifyArg(method = "handleRenameItem", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/inventory/AnvilMenu;setItemName(Ljava/lang/String;)Z"))
    private String eden_ld$anvilName(String name) {
        return name == null ? null : RoleIcons.stripForeign(name, this.player);
    }

    @ModifyVariable(method = "updateBookContents", at = @At("HEAD"), argsOnly = true)
    private List<FilteredText> eden_ld$bookPages(List<FilteredText> pages) {
        return RoleIcons.stripForeign(pages, this.player);
    }

    @ModifyVariable(method = "signBook", at = @At("HEAD"), argsOnly = true)
    private List<FilteredText> eden_ld$signedPages(List<FilteredText> pages) {
        return RoleIcons.stripForeign(pages, this.player);
    }

    @ModifyVariable(method = "signBook", at = @At("HEAD"), argsOnly = true)
    private FilteredText eden_ld$bookTitle(FilteredText title) {
        return RoleIcons.stripForeign(title, this.player);
    }
}
