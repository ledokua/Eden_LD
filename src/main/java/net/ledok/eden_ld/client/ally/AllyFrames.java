package net.ledok.eden_ld.client.ally;

import net.ledok.eden_ld.client.EdenParchment;
import net.ledok.eden_ld.client.hub.PlayerFace;
import net.ledok.eden_ld.hub.ally.AllyPayloads.Ally;
import net.ledok.eden_ld.hub.ally.AllyPayloads.State;
import net.ledok.vectorlib.client.canvas.CanvasGroup;
import net.ledok.vectorlib.client.canvas.CanvasNode;
import net.ledok.vectorlib.client.canvas.ImageNode;
import net.ledok.vectorlib.client.canvas.RoundedBox;
import net.ledok.vectorlib.client.canvas.TextNode;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static net.ledok.eden_ld.client.ally.AllyFrameLayout.FRAME_H;
import static net.ledok.eden_ld.client.ally.AllyFrameLayout.FRAME_W;
import static net.ledok.eden_ld.client.ally.AllyFrameLayout.GAP;

/**
 * Draws the ally frames (player suggestion 57): one frame per ally, the frame itself the health bar in the
 * color of their class, with the spell book they wear, their head and name, and the health as a number or percent.
 * Light grey after the health is grey health (1.3.187), lost health that can still come back; gold is extra health; the lowest ally under half gets a red outline; downed, out and offline allies are dimmed.
 */
public final class AllyFrames {
    private static final int BG = 0xCD0E1218;
    private static final int EDGE = 0xAA000000;
    private static final int INK = 0xFFE8EEF5;
    private static final int DIM = 0xFF9AA8B8;
    private static final int GONE = 0xFFFFAA96;
    private static final int DOWNED = 0xBE5C1814;
    private static final int ABSORB = 0xFFD8B443;
    private static final int ABSORB_TEXT = 0xFFFFE282;
    private static final int LOW = 0xFFFF6A5A;
    private static final int BAR_X = FRAME_H;
    private static final int BAR_W = FRAME_W - FRAME_H - 1;

    private AllyFrames() {
    }

    /** All frames, {@link AllyFrameLayout#width} by {@link AllyFrameLayout#height} units, columns filled top down. */
    public static CanvasGroup build(List<Ally> allies, Map<UUID, ItemStack> books, boolean percent) {
        CanvasGroup all = new CanvasGroup();
        int lowest = lowest(allies);
        int rows = AllyFrameLayout.rows(allies.size());
        int accent = EdenParchment.ACCENT;
        for (int i = 0; i < allies.size(); i++) {
            Ally ally = allies.get(i);
            CanvasGroup frame = frame(ally, books.getOrDefault(ally.uuid(), ItemStack.EMPTY), percent, i == lowest, accent);
            frame.at(i / rows * (FRAME_W + GAP), i % rows * (FRAME_H + GAP));
            all.add(frame);
        }
        return all;
    }

    /** The living ally with the smallest share of health, when that is under half; else -1. */
    private static int lowest(List<Ally> allies) {
        int lowest = -1;
        float share = 0.5f;
        for (int i = 0; i < allies.size(); i++) {
            Ally ally = allies.get(i);
            if (ally.state() == State.ALIVE && ally.maxHealth() > 0 && ally.health() / ally.maxHealth() < share) {
                share = ally.health() / ally.maxHealth();
                lowest = i;
            }
        }
        return lowest;
    }

    private static CanvasGroup frame(Ally ally, ItemStack book, boolean percent, boolean lowest, int accent) {
        boolean alive = ally.state() == State.ALIVE;
        AllyBookIcon icon = book.isEmpty() ? null : AllyBookIcon.of(book);
        CanvasGroup frame = new CanvasGroup();
        frame.add(RoundedBox.of(0, 0, FRAME_W, FRAME_H).radius(2).fill(BG));
        if (alive) {
            bar(frame, ally, icon == null ? AllyBookIcon.NO_CLASS : icon.color());
        } else if (ally.state() == State.DOWNED) {
            frame.add(RoundedBox.of(BAR_X, 1, BAR_W, FRAME_H - 2).fill(DOWNED));
        }
        frame.add(RoundedBox.of(BAR_X - 1, 1, 1, FRAME_H - 2).fill(accent));
        if (icon != null) {
            faded(frame, icon.node(book, 3, 3), alive);
        }
        CanvasNode head = head(ally);
        head.at(BAR_X + 3, 3);
        faded(frame, head, alive);
        frame.add(TextNode.of(ally.name()).color(alive ? INK : DIM).shadow(true).maxWidth(BAR_W - 17).ellipsis(true)
            .at(BAR_X + 14, 3));

        String text = switch (ally.state()) {
            case ALIVE -> AllyFrameLayout.health(ally.health(), ally.maxHealth(), percent);
            case DOWNED -> ally.seconds() >= 0
                ? Component.translatable("hud.eden_ld.ally.downed_in", ally.seconds()).getString()
                : Component.translatable("hud.eden_ld.ally.downed").getString();
            case OUT -> Component.translatable("hud.eden_ld.ally.out").getString();
            case OFFLINE -> Component.translatable("hud.eden_ld.ally.offline").getString();
        };
        int color = lowest ? LOW : alive ? INK : ally.state() == State.DOWNED ? GONE : DIM;
        float right = FRAME_W - 3;
        frame.add(TextNode.of(text).color(color).shadow(true).align(TextNode.Align.RIGHT).at(right, 12));
        String extra = alive ? AllyFrameLayout.extra(ally.absorption(), ally.maxHealth(), percent) : "";
        if (!extra.isEmpty()) {
            frame.add(TextNode.of(extra).color(ABSORB_TEXT).shadow(true).align(TextNode.Align.RIGHT)
                .at(right - Minecraft.getInstance().font.width(text) - 4, 12));
        }
        frame.add(RoundedBox.of(0, 0, FRAME_W, FRAME_H).radius(2).border(lowest ? LOW : EDGE, 1));
        return frame;
    }

    private static CanvasNode head(Ally ally) {
        if (ally.uuid().getMostSignificantBits() != AllyFramesScreen.SAMPLE) {
            return PlayerFace.of(ally.uuid(), ally.name(), 8);
        }
        ResourceLocation skin = DefaultPlayerSkin.get(ally.uuid()).texture();
        CanvasGroup face = new CanvasGroup();
        face.add(ImageNode.of(skin, 0, 0, 8, 8, 64, 64).region(8, 8, 8, 8));
        face.add(ImageNode.of(skin, 0, 0, 8, 8, 64, 64).region(40, 8, 8, 8));
        return face;
    }

    private static void bar(CanvasGroup frame, Ally ally, int color) {
        float total = Math.max(ally.maxHealth(), ally.health() + ally.absorption());
        if (total <= 0) {
            return;
        }
        float health = Math.round(BAR_W * Math.min(1, ally.health() / total));
        if (ally.health() > 0) {
            health = Math.max(1, health);
        }
        if (health > 0) {
            frame.add(RoundedBox.of(BAR_X, 1, health, FRAME_H - 2).fill(color));
            frame.add(RoundedBox.of(BAR_X, 1, health, 1).fill(0x3CFFFFFF));
            frame.add(RoundedBox.of(BAR_X, FRAME_H - 3, health, 2).fill(0x3C000000));
        }
        float grey = 0;
        if (ally.grey() > 0) {
            // Grey can't be more than the missing health; at least a sliver so it is seen.
            float missing = Math.max(0, ally.maxHealth() - ally.health());
            grey = Math.min(BAR_W - health, Math.max(1, Math.round(BAR_W * Math.min(ally.grey(), missing) / total)));
            if (grey > 0) {
                frame.add(RoundedBox.of(BAR_X + health, 1, grey, FRAME_H - 2)
                    .fill(0xB4000000 | net.ledok.eden_ld.EdenLD.CONFIG.combat.grey_health_color & 0xFFFFFF));
            }
        }
        if (ally.absorption() > 0) {
            float extra = Math.min(BAR_W - health - grey,
                Math.max(2, Math.round(BAR_W * ally.absorption() / total)));
            if (extra > 0) {
                frame.add(RoundedBox.of(BAR_X + health + grey, 1, extra, FRAME_H - 2).fill(ABSORB));
            }
        }
    }

    private static void faded(CanvasGroup frame, CanvasNode node, boolean alive) {
        if (!alive) {
            node.opacity(0.4f);
        }
        frame.add(node);
    }
}
