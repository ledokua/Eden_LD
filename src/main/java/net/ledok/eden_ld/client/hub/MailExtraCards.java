package net.ledok.eden_ld.client.hub;

import net.ledok.eden_ld.client.EdenParchment;
import net.ledok.eden_ld.client.profile.ProfileBackgrounds;
import net.ledok.eden_ld.client.theme.HubTheme;
import net.ledok.eden_ld.client.theme.HubThemes;
import net.ledok.eden_ld.client.theme.ThemePreview;
import net.ledok.eden_ld.hub.HubPayloads;
import net.ledok.eden_ld.hub.wardrobe.WardrobeUnlock;
import net.ledok.vectorlib.client.canvas.CanvasGroup;
import net.ledok.vectorlib.client.canvas.Shapes;
import net.ledok.vectorlib.client.canvas.Stroke;
import net.ledok.vectorlib.client.canvas.TextNode;
import net.ledok.vectorlib.client.canvas.layout.Align;
import net.ledok.vectorlib.client.canvas.layout.Flex;
import net.ledok.vectorlib.client.canvas.layout.Insets;
import net.ledok.vectorlib.client.canvas.layout.Sizing;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

/**
 * A mail's extras as cards (1.3.135), in the Mail tab and the Moderation window's preview and log: a wardrobe unlock
 * shows the look's picture (a drawn preview for a hub theme) or the title in its own format on a dark plate, with what
 * kind it is and its name; any other extra shows its handler's words. Also names unlocks for the composer's picker.
 */
final class MailExtraCards {

    private static final float PICTURE_W = 48;
    private static final float PICTURE_H = 27;

    private MailExtraCards() {
    }

    /**
     * One extra, {@code width} wide; dimmed once {@code claimed}, or when it can never be claimed ({@code dead}, which
     * says so). A title shows its kind above the plate, the plate cut with "…" to the card's width.
     */
    static Flex card(HubPayloads.MailExtraView extra, boolean claimed, float width) {
        boolean dim = claimed || extra.dead();
        int textWidth = (int) width - 8;
        WardrobeUnlock unlock = WardrobeUnlock.MAIL_TYPE.equals(extra.type()) ? WardrobeUnlock.parse(extra.data()) : null;
        Flex card;
        if (unlock == null) {
            card = Flex.column().gap(2);
            card.item(EdenParchment.text(extra.label(), dim ? EdenParchment.INK_DIM : EdenParchment.INK_MID, textWidth));
        } else if (unlock.kind() == WardrobeUnlock.Kind.TITLE) {
            card = Flex.column().gap(2);
            card.item(EdenParchment.text(kindName(unlock.kind()), EdenParchment.INK_DIM, textWidth));
            card.item(plate(unlock, dim, textWidth));
        } else {
            card = Flex.row().gap(6).alignItems(Align.CENTER);
            card.item(picture(unlock, dim));
            int wordsWidth = textWidth - (int) PICTURE_W - 6;
            Flex words = Flex.column().gap(2);
            words.sizing(Sizing.fixed(wordsWidth), Sizing.content());
            words.item(EdenParchment.text(kindName(unlock.kind()), EdenParchment.INK_DIM, wordsWidth));
            words.item(EdenParchment.text(name(unlock), dim ? EdenParchment.INK_DIM : EdenParchment.INK, wordsWidth));
            card.item(words);
        }
        card.padding(Insets.of(3, 4, 3, 4));
        card.sizing(Sizing.fixed(width), Sizing.content());
        card.background(EdenParchment.framed(EdenParchment.ROW_BG_ALT, EdenParchment.HAIRLINE));
        if (extra.dead() && !claimed) {
            Flex wrapper = Flex.column().gap(2);
            wrapper.sizing(Sizing.fixed(width), Sizing.content());
            wrapper.item(card);
            wrapper.item(EdenParchment.text(Component.translatable("gui.eden_ld.hub.mail.extra.dead"),
                    EdenParchment.DANGER, (int) width));
            return wrapper;
        }
        return card;
    }

    /** The title on its dark plate (as above a player's head), cut with "…" to {@code maxWidth}. */
    private static Flex plate(WardrobeUnlock unlock, boolean dim, int maxWidth) {
        Flex plate = Flex.row().padding(Insets.of(2, 4, 1, 4)).alignItems(Align.CENTER);
        plate.sizing(Sizing.content(), Sizing.content());
        plate.background(rect -> Shapes.roundRect(0, 0, rect.width(), rect.height(), 3)
                .fill(dim ? 0x80000000 : 0xC0000000));
        plate.item(TextNode.of(name(unlock)).maxWidth(maxWidth - 8).ellipsis(true)
                .color(dim ? 0xFFA0A0A0 : 0xFFFFFFFF).shadow(true));
        return plate;
    }

    /** The look's picture (a drawn preview for a hub theme). */
    private static Flex picture(WardrobeUnlock unlock, boolean claimed) {
        float dim = claimed ? 0.45f : 0;
        CanvasGroup group = new CanvasGroup();
        if (unlock.kind() == WardrobeUnlock.Kind.THEME) {
            HubTheme theme = theme(unlock.id());
            if (theme != null) {
                group.add(ThemePreview.node(theme, PICTURE_W, PICTURE_H));
            } else {
                group.add(Shapes.rect(0, 0, PICTURE_W, PICTURE_H).fill(0xFF2A2A2A));
            }
            if (dim > 0) {
                group.add(Shapes.rect(0, 0, PICTURE_W, PICTURE_H).fill((int) (dim * 255) << 24));
            }
        } else {
            group.add(ProfileBackgrounds.thumbnail(unlock.id(), PICTURE_W, PICTURE_H, dim));
        }
        group.add(Shapes.rect(0, 0, PICTURE_W, PICTURE_H).stroke(Stroke.of(EdenParchment.HAIRLINE, 1)));
        Flex framed = Flex.column();
        framed.sizing(Sizing.fixed(PICTURE_W), Sizing.fixed(PICTURE_H));
        framed.item(group);
        return framed;
    }

    /** "Hub theme", "Profile background", "Title". */
    static Component kindName(WardrobeUnlock.Kind kind) {
        return Component.translatable("gui.eden_ld.hub.mail.extra.kind." + kind.key());
    }

    /** The look's name or the formatted title in the hub language; the id when this client doesn't know it. */
    static Component name(WardrobeUnlock unlock) {
        return switch (unlock.kind()) {
            case THEME -> {
                HubTheme theme = theme(unlock.id());
                yield theme == null ? Component.literal(unlock.id()) : theme.name();
            }
            case BACKGROUND -> {
                ProfileBackgrounds.Background background = ProfileBackgrounds.get(unlock.id());
                yield background == null ? Component.literal(unlock.id()) : background.name();
            }
            case TITLE -> {
                Component title = ClientTitles.render(unlock.id());
                yield title == null ? Component.literal(unlock.id()) : title;
            }
        };
    }

    @Nullable
    private static HubTheme theme(String id) {
        ResourceLocation location = ResourceLocation.tryParse(id);
        return location == null ? null : HubThemes.get(location);
    }
}
