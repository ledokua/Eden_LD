package net.ledok.eden_ld.client.hub;

import com.mojang.blaze3d.vertex.PoseStack;
import net.ledok.eden_ld.hub.HubPayloads;
import net.ledok.eden_ld.hub.title.TitleDefinition;
import net.ledok.eden_ld.hub.title.TitleText;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.entity.EntityAttachment;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Titles on this client (Eden 1.3.134): the server's definitions ({@link HubPayloads.TitleDefs}), each rendered in
 * the hub language (Settings → Visual; else the game's) and cached, for every place a title shows — the line above a
 * player's name tag, the profile page, hover and friends' cards, the Wardrobe, and the tab list (whose shared,
 * server-made name carries an English title marked {@link TitleText#TAB_MARKER}, swapped here for this viewer's
 * language). Who shows which title comes with the name styles ({@link PlayerNames#title}).
 */
public final class ClientTitles {

    /** The line above the name tag is drawn this much smaller than the name. */
    private static final float HEAD_SCALE = 0.75f;

    private static volatile Map<String, TitleDefinition> definitions = Map.of();
    /** Rendered titles by "language|id"; cleared with new definitions. */
    private static final Map<String, Component> RENDERED = new ConcurrentHashMap<>();

    private ClientTitles() {
    }

    public static void onDefinitions(HubPayloads.TitleDefs payload) {
        Map<String, TitleDefinition> map = new LinkedHashMap<>();
        payload.titles().forEach(title -> map.put(title.id(), title));
        definitions = map;
        RENDERED.clear();
    }

    public static void reset() {
        definitions = Map.of();
        RENDERED.clear();
    }

    /** Definitions in list order (the server sorted them). */
    public static Map<String, TitleDefinition> definitions() {
        return definitions;
    }

    @Nullable
    public static TitleDefinition definition(String id) {
        return id == null || id.isEmpty() ? null : definitions.get(id);
    }

    /** The title in the hub language, formatted; null for "" or an id this client has no definition for. */
    @Nullable
    public static Component render(String id) {
        TitleDefinition title = definition(id);
        if (title == null) {
            return null;
        }
        String language = HubLanguage.code();
        return RENDERED.computeIfAbsent(language + "|" + id, key -> TitleText.render(title, language));
    }

    /** The description in the hub language ("" none). */
    public static String description(TitleDefinition title) {
        return title.description(HubLanguage.code());
    }

    /** The title a player on this server shows, rendered; null for none. */
    @Nullable
    public static Component of(UUID player) {
        return render(PlayerNames.title(player));
    }

    // ---------------------------------------------------------------- tab list

    /**
     * The tab list name with its title part (the server's English, marked) swapped for this viewer's language; the
     * name itself when it has no marked part or this client lacks the definition.
     */
    public static Component localizeTab(Component name) {
        Component swapped = swap(name);
        return swapped == null ? name : swapped;
    }

    /** A copy with the marked part replaced; null when nothing in it is marked (the common case: no copy made). */
    @Nullable
    private static Component swap(Component component) {
        String insertion = component.getStyle().getInsertion();
        if (insertion != null && insertion.startsWith(TitleText.TAB_MARKER)) {
            Component local = render(insertion.substring(TitleText.TAB_MARKER.length()));
            return local == null ? null : local;
        }
        List<Component> siblings = component.getSiblings();
        MutableComponent copy = null;
        for (int i = 0; i < siblings.size(); i++) {
            Component swapped = swap(siblings.get(i));
            if (swapped != null && copy == null) {
                copy = component.plainCopy().setStyle(component.getStyle());
                for (int j = 0; j < i; j++) {
                    copy.append(siblings.get(j));
                }
            }
            if (copy != null) {
                copy.append(swapped != null ? swapped : siblings.get(i));
            }
        }
        return copy;
    }

    // ---------------------------------------------------------------- above the head

    /**
     * Draws the player's title as a smaller line just above their name tag, the way vanilla draws the tag itself
     * (see-through unless they sneak, then dim and hidden behind blocks). Called from the name tag renderer while
     * its pose is in place, so it only shows where the name tag shows, above a below-name score too.
     */
    public static void renderAboveName(AbstractClientPlayer player, PoseStack poseStack, MultiBufferSource buffers,
                                       int packedLight, float partialTick) {
        Component title = of(player.getUUID());
        if (title == null) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        EntityRenderDispatcher dispatcher = minecraft.getEntityRenderDispatcher();
        if (dispatcher.distanceToSqr(player) > 4096.0) {
            return;
        }
        Vec3 at = player.getAttachments().getNullable(EntityAttachment.NAME_TAG, 0, player.getViewYRot(partialTick));
        if (at == null) {
            return;
        }
        boolean seeThrough = !player.isDiscrete();
        poseStack.pushPose();
        poseStack.translate(at.x, at.y + 0.5, at.z);
        poseStack.mulPose(dispatcher.cameraOrientation());
        poseStack.scale(0.025F, -0.025F, 0.025F);
        // Above the name's line (9 px + its 1 px background), in the smaller size.
        poseStack.translate(0, -(9 * HEAD_SCALE + 2), 0);
        poseStack.scale(HEAD_SCALE, HEAD_SCALE, HEAD_SCALE);
        Matrix4f matrix = poseStack.last().pose();
        Font font = minecraft.font;
        int background = (int) (minecraft.options.getBackgroundOpacity(0.25F) * 255.0F) << 24;
        float x = -font.width(title) / 2f;
        font.drawInBatch(title, x, 0, 0x20FFFFFF, false, matrix, buffers,
                seeThrough ? Font.DisplayMode.SEE_THROUGH : Font.DisplayMode.NORMAL, background, packedLight);
        if (seeThrough) {
            font.drawInBatch(title, x, 0, -1, false, matrix, buffers, Font.DisplayMode.NORMAL, 0, packedLight);
        }
        poseStack.popPose();
    }

    // ---------------------------------------------------------------- received

    /**
     * The title toasts' own id (features review finding 13): {@code PERIODIC_NOTIFICATION} is shared with the Duels
     * alert, and an update with the same id replaced the other's text.
     */
    private static final SystemToast.SystemToastId TOAST_ID = new SystemToast.SystemToastId();
    /** A merged toast names this many titles, then "and N more". */
    private static final int TOAST_NAMES = 4;
    /** Titles received since the last toast went up (client thread); one toast shows them all. */
    private static final List<Component> RECEIVED = new java.util.ArrayList<>();

    /** A title was given to this player: a toast with its name (the chat line comes from the server). */
    public static void onReceived(HubPayloads.TitleReceived received) {
        Component title = render(received.id());
        if (title == null) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.screen instanceof HubScreen screen) {
            net.ledok.vectorlib.client.canvas.widget.Toast.text(screen.canvas(),
                    Component.translatable("gui.eden_ld.hub.titles.received_hub", title),
                    net.ledok.eden_ld.client.EdenParchment.GOOD);
            return;
        }
        // Several titles come in the same server tick (the join's notices, features review finding 13): the packets
        // are handled in one go, and the toast goes up after the last, naming them all. A toast never updates another
        // (a reset keeps the old toast's width), so later titles queue a toast of their own.
        RECEIVED.add(title);
        if (RECEIVED.size() == 1) {
            minecraft.tell(ClientTitles::showReceived);
        }
    }

    private static void showReceived() {
        if (RECEIVED.isEmpty()) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        List<Component> titles = List.copyOf(RECEIVED);
        RECEIVED.clear();
        if (titles.size() == 1) {
            SystemToast.add(minecraft.getToasts(), TOAST_ID,
                    Component.translatable("gui.eden_ld.hub.titles.received_toast"), titles.get(0));
            return;
        }
        MutableComponent names = Component.empty();
        for (int i = 0; i < Math.min(titles.size(), TOAST_NAMES); i++) {
            if (i > 0) {
                names.append(", ");
            }
            names.append(titles.get(i));
        }
        if (titles.size() > TOAST_NAMES) {
            names.append(" ").append(Component.translatable("gui.eden_ld.hub.titles.received_more",
                    titles.size() - TOAST_NAMES));
        }
        minecraft.getToasts().addToast(SystemToast.multiline(minecraft, TOAST_ID,
                Component.translatable("gui.eden_ld.hub.titles.received_toast_many", titles.size()), names));
    }
}
