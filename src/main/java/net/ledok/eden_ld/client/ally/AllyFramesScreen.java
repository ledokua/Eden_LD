package net.ledok.eden_ld.client.ally;

import net.ledok.eden_ld.client.EdenParchment;
import net.ledok.eden_ld.hub.ally.AllyPayloads.Ally;
import net.ledok.eden_ld.hub.ally.AllyPayloads.State;
import net.ledok.eden_ld.rental.RentalSpellBooks;
import net.ledok.vectorlib.client.canvas.CanvasGroup;
import net.ledok.vectorlib.client.canvas.Interactive;
import net.ledok.vectorlib.client.canvas.Rect;
import net.ledok.vectorlib.client.canvas.RoundedBox;
import net.ledok.vectorlib.client.canvas.TextNode;
import net.ledok.vectorlib.client.canvas.VectorCanvas;
import net.ledok.vectorlib.client.canvas.widget.Button;
import net.ledok.vectorlib.client.presentation.CanvasScreen;
import net.ledok.vectorlib.client.presentation.Placement;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import org.lwjgl.glfw.GLFW;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Where the player drags the ally frames to their own place and picks their size. Shows the current allies, or four
 * made-up ones, just as they'll look; the mouse or the arrow keys move them, the wheel or − and + change the size.
 * Every change is saved at once. Opened from the hub's settings; closing goes back there.
 */
public final class AllyFramesScreen extends CanvasScreen {

    private static final int PANEL_W = 250;
    private static final int PANEL_H = 98;
    private static final int PANEL_MARGIN = 8;
    private static final int BUTTON_H = 18;

    /** The first half of the made-up allies' ids: nobody to look a skin up for. */
    static final long SAMPLE = 57;

    /** Shown while the player has no allies. */
    private static final List<Ally> SAMPLES = List.of(
            new Ally(new UUID(SAMPLE, 1), "Rowan", 188, 202, 14, 0, State.ALIVE, -1),
            new Ally(new UUID(SAMPLE, 2), "Mirabelle", 96, 104, 0, 0, State.ALIVE, -1),
            new Ally(new UUID(SAMPLE, 3), "Torvik", 61, 240, 0, 52, State.ALIVE, -1),
            new Ally(new UUID(SAMPLE, 4), "Sage", 0, 98, 0, 0, State.DOWNED, 12));

    private final Runnable back;
    private final List<Ally> allies;
    private final Map<UUID, ItemStack> books;
    private final float framesW;
    private final float framesH;
    /** Rebuilt with the window and on every change. */
    private Mover mover;
    private CanvasGroup panel;

    /** @param back shows the screen it was opened from */
    public AllyFramesScreen(Runnable back) {
        super(tr("title"), VectorCanvas.create(320, 180), Placement.Screen.center());
        this.back = back;
        if (AllyFramesHud.allies().isEmpty()) {
            allies = SAMPLES;
            books = new HashMap<>();
            var player = Minecraft.getInstance().player;
            RentalSpellBooks.Book own = player == null ? null : RentalSpellBooks.of(player);
            if (own != null) {
                SAMPLES.forEach(ally -> books.put(ally.uuid(), own.stack()));
            }
        } else {
            allies = AllyFramesHud.allies();
            books = AllyFramesHud.books();
        }
        framesW = AllyFrameLayout.width(allies.size());
        framesH = AllyFrameLayout.height(allies.size());
        fillWindow();
    }

    private static Component tr(String key, Object... args) {
        return Component.translatable("gui.eden_ld.ally_frames." + key, args);
    }

    @Override
    public void onClose() {
        back.run();
    }

    @Override
    protected void onCanvasResized(float width, float height) {
        canvas.clear();
        panel = canvas.add(new CanvasGroup());
        mover = canvas.add(new Mover());
        rebuild();
    }

    /** Everything again from the settings, which every change goes through. */
    private void rebuild() {
        input.setFocus(null); // the buttons are made anew
        mover.show();
        panel.clear();
        panel.add(EdenParchment.panel().apply(new Rect(0, 0, PANEL_W, PANEL_H)));
        panel.add(line(tr("title"), EdenParchment.INK, 9));
        panel.add(line(tr("hint"), EdenParchment.INK_MID, 22));
        panel.add(line(tr("keys"), EdenParchment.INK_MID, 33));

        boolean percent = AllyFramesSettings.percent();
        float half = (PANEL_W - 24) / 2f;
        button(tr("number"), 10, 47, half / 2 - 1, !percent, () -> text(false));
        button(tr("percent"), 10 + half / 2 + 1, 47, half / 2 - 1, percent, () -> text(true));
        int size = AllyFramesSettings.size();
        float right = PANEL_W - 10;
        button(Component.literal("−"), right - half, 47, 20, false, () -> size(-1))
                .enabled(size > AllyFramesSettings.MIN_SIZE);
        button(Component.literal("+"), right - 20, 47, 20, false, () -> size(1))
                .enabled(size < AllyFramesSettings.MAX_SIZE);
        panel.add(EdenParchment.text(tr("size", size), EdenParchment.INK).align(TextNode.Align.CENTER)
                .at(right - half / 2, 52));
        button(tr("reset"), 10, 70, half, false, this::reset);
        button(tr("done"), right - half, 70, half, false, this::onClose);
        placePanel();
    }

    private static TextNode line(Component text, int color, float y) {
        return EdenParchment.text(text, color).align(TextNode.Align.CENTER).maxWidth(PANEL_W - 16).ellipsis(true)
                .at(PANEL_W / 2f, y);
    }

    private Button button(Component label, float x, float y, float width, boolean selected, Runnable action) {
        Button button = EdenParchment.button(label, width, BUTTON_H, action);
        if (selected) {
            button.style(EdenParchment.TAB_ACTIVE);
        }
        button.at(x, y);
        panel.add(button);
        return button;
    }

    /**
     * Where the frames cover the least of it (they are drawn over it): bottom or top middle, else a side or a corner.
     * Large frames (200% with many allies) can fill a whole half of the window, so the halves alone weren't enough.
     */
    private void placePanel() {
        float w = canvas.width(), h = canvas.height();
        float fx = mover.x, fy = mover.y, fw = framesW * mover.scale, fh = framesH * mover.scale;
        float midX = (w - PANEL_W) / 2, midY = (h - PANEL_H) / 2;
        float left = PANEL_MARGIN, right = w - PANEL_W - PANEL_MARGIN, top = PANEL_MARGIN, bottom = h - PANEL_H - PANEL_MARGIN;
        float[][] spots = {{midX, bottom}, {midX, top}, {right, midY}, {left, midY},
                {right, bottom}, {right, top}, {left, bottom}, {left, top}};
        float[] best = spots[0];
        float least = Float.MAX_VALUE;
        for (float[] spot : spots) {
            float overlapW = Math.min(spot[0] + PANEL_W, fx + fw) - Math.max(spot[0], fx);
            float overlapH = Math.min(spot[1] + PANEL_H, fy + fh) - Math.max(spot[1], fy);
            float overlap = Math.max(0, overlapW) * Math.max(0, overlapH);
            if (overlap < least) {
                least = overlap;
                best = spot;
            }
        }
        panel.at(Math.round(best[0]), Math.round(best[1]));
    }

    private void text(boolean percent) {
        AllyFramesSettings.setPercent(percent);
        rebuild();
    }

    private void size(int steps) {
        AllyFramesSettings.setSize(AllyFramesSettings.size() + steps * AllyFramesSettings.SIZE_STEP);
        rebuild();
    }

    private void reset() {
        AllyFramesSettings.resetPlace();
        rebuild();
    }

    private void savePlace() {
        AllyFramesSettings.setPlace(AllyFrameLayout.shareX(mover.x, Math.round(canvas.width()), framesW * mover.scale),
                AllyFrameLayout.shareY(mover.y, Math.round(canvas.height())));
        placePanel();
    }

    @Override
    protected boolean onCanvasScrolled(double delta) {
        size(delta > 0 ? 1 : -1);
        return true;
    }

    @Override
    protected boolean onCanvasKeyPressed(int key, int modifiers) {
        int step = (modifiers & GLFW.GLFW_MOD_SHIFT) != 0 ? 10 : 1;
        int dx = key == GLFW.GLFW_KEY_LEFT ? -step : key == GLFW.GLFW_KEY_RIGHT ? step : 0;
        int dy = key == GLFW.GLFW_KEY_UP ? -step : key == GLFW.GLFW_KEY_DOWN ? step : 0;
        if (dx == 0 && dy == 0) {
            return false;
        }
        mover.moveTo(mover.x + dx, mover.y + dy);
        savePlace();
        return true;
    }

    /** The frames with an outline, dragged by any part of them. */
    private final class Mover extends CanvasGroup implements Interactive {

        private float scale = 1;
        private float x;
        private float y;
        /** Where they'd be if the window had no edges, so the pointer keeps its grip after pushing against one. */
        private float freeX;
        private float freeY;
        private boolean moved;

        void show() {
            AllyFrameLayout.Spot spot = AllyFramesHud.place(Math.round(canvas.width()), Math.round(canvas.height()),
                    framesW, framesH);
            scale = spot.scale();
            clear();
            CanvasGroup frames = AllyFrames.build(allies, books, AllyFramesSettings.percent());
            frames.transform.scale(scale);
            add(frames);
            add(RoundedBox.of(-3, -3, framesW * scale + 6, framesH * scale + 6).radius(2).border(EdenParchment.ACCENT, 1));
            moveTo(spot.x(), spot.y());
        }

        void moveTo(float toX, float toY) {
            x = Math.round(Math.max(0, Math.min(canvas.width() - framesW * scale, toX)));
            y = Math.round(Math.max(0, Math.min(canvas.height() - framesH * scale, toY)));
            at(x, y);
        }

        @Override
        public Rect bounds() {
            return new Rect(0, 0, framesW * scale, framesH * scale);
        }

        @Override
        public Cursor cursor() {
            return Cursor.MOVE;
        }

        @Override
        public boolean onMouseDown(float localX, float localY, int button) {
            if (button != GLFW.GLFW_MOUSE_BUTTON_LEFT) {
                return false;
            }
            freeX = x;
            freeY = y;
            moved = false;
            return true;
        }

        @Override
        public void onMouseDrag(float localX, float localY, float dx, float dy, int button) {
            freeX += dx;
            freeY += dy;
            moved = true;
            moveTo(freeX, freeY);
        }

        @Override
        public void onMouseUp(float localX, float localY, int button) {
            if (moved) {
                savePlace();
            }
        }
    }
}
