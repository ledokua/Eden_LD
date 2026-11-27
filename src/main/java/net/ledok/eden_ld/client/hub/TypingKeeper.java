package net.ledok.eden_ld.client.hub;

import net.ledok.vectorlib.client.canvas.CanvasGroup;
import net.ledok.vectorlib.client.canvas.CanvasNode;
import net.ledok.vectorlib.client.canvas.VectorCanvas;
import net.ledok.vectorlib.client.canvas.widget.TextArea;
import net.ledok.vectorlib.client.canvas.widget.TextField;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Keeps the player typing across a hub page rebuild (report #40). A page rebuild throws its widgets away; the text
 * field the player was typing in went with them, and with it the keyboard focus — a push from the server (someone
 * joined or left, a chat line, a settings echo) cut a report or a chat message off mid-word.
 * <p>
 * {@link #take} notes the focused text field or area under the page before it clears; {@link #restore} finds the same
 * field in the rebuilt page — by its id, else by kind and hint (and its place in the page, or its text, when several
 * share them) — and focuses it again. When the rebuilt field holds the same text (the tabs keep their drafts), the
 * cursor, selection and scroll come back too; when the page emptied it (a message sent), the cursor sits at the end.
 * <p>
 * VectorLib's {@link TextField} doesn't expose its cursor, and neither widget its hint or scroll: those are read and
 * set by reflection, and without it only the focus is kept.
 */
final class TypingKeeper {

    private static final Field FIELD_CURSOR = field(TextField.class, "cursor");
    private static final Field FIELD_ANCHOR = field(TextField.class, "anchor");
    private static final Field FIELD_SCROLL = field(TextField.class, "scrollX");
    private static final Field FIELD_HINT = field(TextField.class, "hint");
    private static final Field AREA_SCROLL = field(TextArea.class, "scrollY");
    private static final Field AREA_HINT = field(TextArea.class, "hint");

    /** What the player was typing in: where it sat and its editing state. */
    record Snapshot(Class<?> type, @Nullable String id, List<Integer> path, String hint, String text, int cursor,
                    int anchor, float scroll) {
    }

    private TypingKeeper() {
    }

    /** The focused text field or area under {@code page}, or null when the player isn't typing there. */
    static @Nullable Snapshot take(@Nullable CanvasNode focused, CanvasGroup page) {
        if (!(focused instanceof TextField) && !(focused instanceof TextArea)) {
            return null;
        }
        List<Integer> path = pathUnder(focused, page);
        if (path == null) {
            return null;
        }
        if (focused instanceof TextArea area) {
            int cursor = area.caret();
            int anchor = cursor == area.selectionStart() ? area.selectionEnd() : area.selectionStart();
            return new Snapshot(area.getClass(), focused.id(), path, string(AREA_HINT, area), area.text(), cursor, anchor,
                    floatOf(AREA_SCROLL, area));
        }
        TextField field = (TextField) focused;
        int cursor = intOf(FIELD_CURSOR, field, field.text().length());
        return new Snapshot(field.getClass(), focused.id(), path, string(FIELD_HINT, field), field.text(), cursor,
                intOf(FIELD_ANCHOR, field, cursor), floatOf(FIELD_SCROLL, field));
    }

    /** Focuses the same field in the rebuilt {@code page} (nothing when it's gone, or {@code snapshot} is null). */
    static void restore(@Nullable Snapshot snapshot, VectorCanvas canvas, CanvasGroup page) {
        if (snapshot == null) {
            return;
        }
        CanvasNode found = find(snapshot, page);
        if (found == null) {
            return;
        }
        canvas.focus(found);
        if (found instanceof TextArea area) {
            if (area.text().equals(snapshot.text())) {
                area.select(snapshot.anchor(), snapshot.cursor());
                set(AREA_SCROLL, area, snapshot.scroll());
            }
        } else if (found instanceof TextField field && field.text().equals(snapshot.text())) {
            int length = field.text().length();
            set(FIELD_CURSOR, field, Math.min(snapshot.cursor(), length));
            set(FIELD_ANCHOR, field, Math.min(snapshot.anchor(), length));
            set(FIELD_SCROLL, field, snapshot.scroll());
        }
    }

    private static @Nullable CanvasNode find(Snapshot snapshot, CanvasGroup page) {
        if (snapshot.id() != null) {
            CanvasNode byId = page.find(snapshot.id());
            if (byId != null && byId.getClass() == snapshot.type()) {
                return byId;
            }
        }
        List<CanvasNode> candidates = new ArrayList<>();
        collect(page, snapshot, candidates);
        if (candidates.size() <= 1) {
            return candidates.isEmpty() ? null : candidates.get(0);
        }
        // Several fields of the kind with the same hint: the one in the same place, else the one with the same text.
        for (CanvasNode candidate : candidates) {
            if (snapshot.path().equals(pathUnder(candidate, page))) {
                return candidate;
            }
        }
        CanvasNode sameText = null;
        for (CanvasNode candidate : candidates) {
            if (snapshot.text().equals(textOf(candidate))) {
                if (sameText != null) {
                    return null;
                }
                sameText = candidate;
            }
        }
        return sameText;
    }

    private static void collect(CanvasGroup group, Snapshot snapshot, List<CanvasNode> out) {
        for (CanvasNode child : group.children()) {
            if (child.getClass() == snapshot.type() && Objects.equals(snapshot.id(), child.id())
                    && snapshot.hint().equals(hintOf(child))) {
                out.add(child);
            }
            if (child instanceof CanvasGroup inner) {
                collect(inner, snapshot, out);
            }
        }
    }

    /** The child indexes from {@code page} down to {@code node}, or null when it isn't under the page. */
    private static @Nullable List<Integer> pathUnder(CanvasNode node, CanvasGroup page) {
        List<Integer> path = new ArrayList<>();
        CanvasNode at = node;
        while (at != page) {
            CanvasGroup parent = at.parent();
            if (parent == null) {
                return null;
            }
            path.add(0, parent.children().indexOf(at));
            at = parent;
        }
        return path;
    }

    private static String textOf(CanvasNode node) {
        return node instanceof TextArea area ? area.text() : node instanceof TextField field ? field.text() : "";
    }

    private static String hintOf(CanvasNode node) {
        return node instanceof TextArea area ? string(AREA_HINT, area) : string(FIELD_HINT, node);
    }

    private static @Nullable Field field(Class<?> owner, String name) {
        try {
            Field field = owner.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    private static String string(@Nullable Field field, Object owner) {
        try {
            return field != null && field.get(owner) instanceof String value ? value : "";
        } catch (ReflectiveOperationException | RuntimeException e) {
            return "";
        }
    }

    private static int intOf(@Nullable Field field, Object owner, int fallback) {
        try {
            return field != null ? field.getInt(owner) : fallback;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return fallback;
        }
    }

    private static float floatOf(@Nullable Field field, Object owner) {
        try {
            return field != null ? field.getFloat(owner) : 0;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return 0;
        }
    }

    private static void set(@Nullable Field field, Object owner, Object value) {
        if (field == null) {
            return;
        }
        try {
            field.set(owner, value);
        } catch (ReflectiveOperationException | RuntimeException e) {
            // Only the cursor is lost.
        }
    }
}
