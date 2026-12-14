package net.ledok.eden_ld.client.chat;

import com.mojang.blaze3d.platform.NativeImage;
import net.ledok.eden_ld.EdenLD;
import net.ledok.eden_ld.chat.ChatLinks;
import net.ledok.eden_ld.chat.emoji.GifStrip;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.ConfirmLinkScreen;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.util.List;

/**
 * The chat's GIF viewer: clicking a [GIF] (or a [Sticker]) link opens a small animated preview over the chat,
 * with "open in browser" and close. The player's own game fetches the GIF, only on that click
 * (a Tenor/Giphy page link is resolved to its .gif through the page's og:image); Klipy and other
 * sites that refuse it show a note and keep the browser button.
 */
public final class GifViewer {

    /** Frames kept at most (longer GIFs stop there) and their largest side in pixels. */
    private static final int MAX_FRAMES = 80;
    private static final int MAX_SIDE = 320;
    /** The preview's largest side on screen (GUI pixels). */
    private static final int VIEW_SIDE = 160;
    private static final int TITLE = 12;
    private static final ResourceLocation TEXTURE = ResourceLocation.fromNamespaceAndPath(EdenLD.MOD_ID, "gif_viewer");

    private enum Status { LOADING, READY, FAILED }

    @Nullable
    private static String url;
    /** A sticker (still image, or GIF) rather than a GIF link: only the title differs. */
    private static boolean sticker;
    private static Status status = Status.LOADING;
    private static List<NativeImage> frames = List.of();
    private static List<Integer> delays = List.of();
    private static int loop;
    private static long started;
    private static int shownFrame = -1;
    @Nullable
    private static DynamicTexture texture;
    /** Bumped on every open/close: a download finishing late for an older GIF is dropped. */
    private static int generation;
    /** The download running for the open GIF: closing the viewer (or opening another) stops it (review finding 62). */
    @Nullable
    private static MediaLoader.Ticket loading;

    private GifViewer() {
    }

    public static boolean isOpen() {
        return url != null;
    }

    /** Where the viewer sits {x0, y0, x1, y1}, or null while it's closed. */
    public static int @Nullable [] bounds(int screenWidth, int screenHeight) {
        return url == null ? null : panel(screenWidth, screenHeight);
    }

    /** Opens the viewer for a GIF link (replacing any open one) and starts loading it. */
    public static void open(String link) {
        close();
        url = link;
        sticker = ChatLinks.isSticker(link);
        status = Status.LOADING;
        int ticket = ++generation;
        MediaLoader.Ticket download = new MediaLoader.Ticket();
        loading = download;
        MediaLoader.executor().execute(() -> {
            GifStrip.Frames decoded = null;
            List<NativeImage> converted = null;
            try {
                decoded = MediaLoader.load(link, MAX_FRAMES, MAX_SIDE, download);
                if (!download.cancelled() && !decoded.images().isEmpty()) {
                    // Audit L-24: up to MAX_FRAMES frames converted here, not on the render thread.
                    converted = MediaLoader.toNatives(decoded);
                }
            } catch (IOException | RuntimeException e) {
                if (!download.cancelled()) {
                    EdenLD.LOGGER.info("[GIF] Can't preview {}: {}", link, e.toString());
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                // Whatever happened (an Error included), the viewer leaves "Loading…" (review finding 63).
                List<Integer> frameDelays = decoded == null ? List.of() : decoded.delays();
                List<NativeImage> result = converted;
                Minecraft.getInstance().execute(() -> {
                    if (ticket == generation) {
                        ready(result, frameDelays);
                    } else if (result != null) {
                        result.forEach(NativeImage::close);
                    }
                });
            }
        });
    }

    /**
     * Audit M-14: a GIF link whose host isn't one of the known GIF sites ({@link ChatLinks#isTrustedMedia}) asks first,
     * like vanilla's open-link prompt: loading it sends the player's address to that host. {@code parent} comes back
     * either way.
     */
    public static void confirmOpen(Screen parent, String link) {
        Minecraft minecraft = Minecraft.getInstance();
        String host = ChatLinks.hostOf(link);
        minecraft.setScreen(new ConfirmScreen(yes -> {
            minecraft.setScreen(parent);
            if (yes) {
                open(link);
            }
        }, Component.translatable("chat.eden_ld.gif.confirm.title"),
                Component.translatable("chat.eden_ld.gif.confirm.message", host == null ? "?" : host, link)));
    }

    /** Closes the viewer and frees its images. */
    public static void close() {
        generation++;
        if (loading != null) {
            loading.cancel();
            loading = null;
        }
        url = null;
        frames.forEach(NativeImage::close);
        frames = List.of();
        delays = List.of();
        shownFrame = -1;
        if (texture != null) {
            Minecraft.getInstance().getTextureManager().release(TEXTURE);
            texture = null;
        }
    }

    // ---------------------------------------------------------------- render thread

    private static void ready(@Nullable List<NativeImage> images, List<Integer> frameDelays) {
        loading = null;
        if (images == null || images.isEmpty()) {
            status = Status.FAILED;
            return;
        }
        frames = images;
        delays = frameDelays;
        loop = Math.max(1, delays.stream().mapToInt(Integer::intValue).sum());
        started = Util.getMillis();
        NativeImage first = images.get(0);
        texture = new DynamicTexture(first.getWidth(), first.getHeight(), true);
        Minecraft.getInstance().getTextureManager().register(TEXTURE, texture);
        status = Status.READY;
    }

    /** Panel {x0, y0, x1, y1}: above the chat input on the right. */
    private static int[] panel(int screenWidth, int screenHeight) {
        int width = VIEW_SIDE;
        int height = VIEW_SIDE;
        if (status == Status.READY) {
            NativeImage first = frames.get(0);
            double scale = (double) VIEW_SIDE / Math.max(first.getWidth(), first.getHeight());
            width = Math.max(60, (int) Math.round(first.getWidth() * scale));
            height = Math.max(1, (int) Math.round(first.getHeight() * scale));
        } else {
            Font font = Minecraft.getInstance().font;
            width = Math.min(VIEW_SIDE, Math.max(60, screenWidth - 12));
            height = Math.max(36, 10 * font.split(statusText(), width - 8).size() + 8);
        }
        int x1 = screenWidth - 4;
        int y1 = screenHeight - 18;
        return new int[]{x1 - width - 4, y1 - height - 4 - TITLE, x1, y1};
    }

    public static void render(GuiGraphics graphics, Font font, int screenWidth, int screenHeight, int mouseX, int mouseY) {
        if (url == null) {
            return;
        }
        int[] p = panel(screenWidth, screenHeight);
        graphics.fill(p[0], p[1], p[2], p[3], 0xE0101010);
        graphics.renderOutline(p[0], p[1], p[2] - p[0], p[3] - p[1], 0xFF505050);
        graphics.drawString(font, Component.translatable(sticker ? "chat.eden_ld.sticker.title" : "chat.eden_ld.gif"),
                p[0] + 3, p[1] + 2, 0xFF7878FF, false);
        int openX = p[2] - 34;
        int closeX = p[2] - 12;
        boolean overOpen = over(mouseX, mouseY, openX, p[1], closeX - 2, p[1] + TITLE);
        boolean overClose = over(mouseX, mouseY, closeX, p[1], p[2], p[1] + TITLE);
        net.minecraft.resources.ResourceLocation open = net.ledok.eden_ld.client.hub.HubIcons.texture("open_external");
        if (open != null) {
            // Dimmed until hovered, like the text symbol.
            float shade = overOpen ? 1.0F : 0.7F;
            graphics.setColor(shade, shade, shade, 1.0F);
            graphics.blit(open, openX + 6, p[1] + 1, 8, 8, 0, 0, 16, 16, 16, 16);
            graphics.setColor(1.0F, 1.0F, 1.0F, 1.0F);
        } else {
            graphics.drawString(font, "↗", openX + 6, p[1] + 2, overOpen ? 0xFFFFFFFF : 0xFFA0A0A0, false);
        }
        graphics.drawString(font, "✕", closeX + 2, p[1] + 2, overClose ? 0xFFFF6060 : 0xFFA0A0A0, false);
        int top = p[1] + TITLE;
        if (status == Status.READY && texture != null) {
            int frame = MediaLoader.frameAt(delays, loop, Util.getMillis() - started);
            if (frame != shownFrame) {
                texture.getPixels().copyFrom(frames.get(frame));
                texture.upload();
                shownFrame = frame;
            }
            NativeImage image = frames.get(0);
            int availableWidth = p[2] - p[0] - 4;
            int availableHeight = p[3] - top - 4;
            double scale = Math.min(availableWidth / (double) image.getWidth(), availableHeight / (double) image.getHeight());
            int width = Math.max(1, (int) Math.round(image.getWidth() * scale));
            int height = Math.max(1, (int) Math.round(image.getHeight() * scale));
            int x = p[0] + 2 + (availableWidth - width) / 2;
            int y = top + 2 + (availableHeight - height) / 2;
            graphics.blit(TEXTURE, x, y, width, height, 0, 0, image.getWidth(), image.getHeight(),
                    image.getWidth(), image.getHeight());
        } else {
            int y = top + 4;
            for (var line : font.split(statusText(), p[2] - p[0] - 12)) {
                graphics.drawString(font, line, p[0] + 4, y, 0xFFA0A0A0, false);
                y += 10;
            }
        }
        if (overOpen) {
            graphics.renderTooltip(font, Component.translatable("chat.eden_ld.gif.browser"), mouseX, mouseY);
        }
    }

    private static Component statusText() {
        return status == Status.LOADING ? Component.translatable("chat.eden_ld.gif.loading")
                : Component.translatable("chat.eden_ld.gif.failed");
    }

    /** A click while open: the title buttons act; any click inside is kept; outside closes it. */
    public static boolean click(Screen screen, double mouseX, double mouseY) {
        if (url == null) {
            return false;
        }
        int[] p = panel(screen.width, screen.height);
        if (over(mouseX, mouseY, p[2] - 34, p[1], p[2] - 14, p[1] + TITLE)) {
            String link = url;
            close();
            ConfirmLinkScreen.confirmLinkNow(screen, link);
            return true;
        }
        if (over(mouseX, mouseY, p[2] - 12, p[1], p[2], p[1] + TITLE)) {
            close();
            return true;
        }
        if (over(mouseX, mouseY, p[0], p[1], p[2], p[3])) {
            return true;
        }
        close();
        return false;
    }

    private static boolean over(double mouseX, double mouseY, int x0, int y0, int x1, int y1) {
        return mouseX >= x0 && mouseX < x1 && mouseY >= y0 && mouseY < y1;
    }
}
