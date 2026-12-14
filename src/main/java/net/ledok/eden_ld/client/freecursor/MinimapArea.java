package net.ledok.eden_ld.client.freecursor;

import net.fabricmc.loader.api.FabricLoader;
import net.ledok.eden_ld.EdenLD;
import net.minecraft.client.Minecraft;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Where Xaero's Minimap sits on screen (1.3.152), so the top-right shortcut bar can end just left of it. No compile
 * dependency: looked up by reflection at most once a second (and when the GUI size changes).
 * <ol>
 *   <li>Xaero's HUD module API (Xaero's Minimap 25+ / "xaero.hud"): {@code BuiltInHudModules.MINIMAP} →
 *   {@code getCurrentSession()} → {@code isActive()} (the "Display minimap" option), {@code getWidth(guiScale)} /
 *   {@code getHeight(guiScale)} (GUI pixels) and the module's {@code getPushState()} x/y (where it was last drawn,
 *   after Xaero pushed it away from potion effects and boss bars), else {@code getEffectiveX/Y(guiWidth, guiScale)}.
 *   No session (not in a world yet) or not active: no minimap.</li>
 *   <li>If that API isn't there (another Xaero version) but the mod is loaded: {@code config/xaerohud.txt}'s
 *   {@code xaerominimap:minimap} line for the corner and offset, with {@link #DEFAULT_SIZE} as the size; with no such
 *   line the default top-right corner.</li>
 * </ol>
 * Only the map's rectangle is reported; the coordinates line under it doesn't matter for a row at the top.
 */
final class MinimapArea {

    /** A rectangle in GUI pixels. */
    record Rect(float x, float y, float w, float h) {
        boolean overlapsRows(float top, float bottom) {
            return y < bottom && y + h > top;
        }
    }

    /** Xaero's automatic minimap size at a common window size, in GUI pixels (frame and margin included). */
    private static final float DEFAULT_SIZE = 90;
    private static final long REFRESH_MS = 1000;
    private static final boolean LOADED = FabricLoader.getInstance().isModLoaded("xaerominimap")
            || FabricLoader.getInstance().isModLoaded("xaerominimapfair");

    private static boolean reflectionTried;
    private static boolean reflectionWorks;
    private static Object module;
    private static Method getCurrentSession;
    private static Method isActive;
    private static Method getWidth;
    private static Method getHeight;
    private static Method getEffectiveX;
    private static Method getEffectiveY;
    private static Method getPushState;
    private static Field pushX;
    private static Field pushY;
    private static Field pushW;

    @Nullable
    private static Rect cached;
    private static long nextLookup;
    private static int cachedWidth = -1;
    private static int cachedHeight = -1;

    private MinimapArea() {
    }

    /** The minimap's rectangle now, or null when Xaero's minimap isn't loaded or isn't shown. */
    @Nullable
    static Rect get(Minecraft minecraft, int guiWidth, int guiHeight) {
        if (!LOADED) {
            return null;
        }
        long now = System.currentTimeMillis();
        if (now >= nextLookup || guiWidth != cachedWidth || guiHeight != cachedHeight) {
            nextLookup = now + REFRESH_MS;
            cachedWidth = guiWidth;
            cachedHeight = guiHeight;
            cached = lookup(minecraft, guiWidth);
        }
        return cached;
    }

    @Nullable
    private static Rect lookup(Minecraft minecraft, int guiWidth) {
        if (!reflectionTried) {
            reflectionTried = true;
            reflectionWorks = bind();
        }
        if (reflectionWorks) {
            try {
                return fromApi(minecraft.getWindow().getGuiScale(), guiWidth);
            } catch (Throwable e) {
                reflectionWorks = false;
                EdenLD.LOGGER.warn("[Eden] Couldn't read Xaero's minimap position; using its config file instead.", e);
            }
        }
        return fromConfig(guiWidth);
    }

    private static boolean bind() {
        try {
            Class<?> modules = Class.forName("xaero.hud.minimap.BuiltInHudModules");
            Class<?> hudModule = Class.forName("xaero.hud.module.HudModule");
            Class<?> session = Class.forName("xaero.hud.module.ModuleSession");
            Class<?> state = Class.forName("xaero.hud.pushbox.PushboxHandler$State");
            module = modules.getField("MINIMAP").get(null);
            getCurrentSession = hudModule.getMethod("getCurrentSession");
            getPushState = hudModule.getMethod("getPushState");
            isActive = session.getMethod("isActive");
            getWidth = session.getMethod("getWidth", double.class);
            getHeight = session.getMethod("getHeight", double.class);
            getEffectiveX = session.getMethod("getEffectiveX", int.class, double.class);
            getEffectiveY = session.getMethod("getEffectiveY", int.class, double.class);
            pushX = state.getField("x");
            pushY = state.getField("y");
            pushW = state.getField("w");
            return module != null;
        } catch (Throwable e) {
            EdenLD.LOGGER.info("[Eden] Xaero's minimap HUD API not found ({}); the shortcut bar reads its config file.",
                    e.toString());
            return false;
        }
    }

    @Nullable
    private static Rect fromApi(double scale, int guiWidth) throws ReflectiveOperationException {
        Object session = getCurrentSession.invoke(module);
        if (session == null || !(Boolean) isActive.invoke(session)) {
            return null;
        }
        int w = (Integer) getWidth.invoke(session, scale);
        int h = (Integer) getHeight.invoke(session, scale);
        Object push = getPushState.invoke(module);
        if (push != null && pushW.getInt(push) > 0) {
            return new Rect(pushX.getInt(push), pushY.getInt(push), w, h);
        }
        // Not drawn yet: where its settings put it (Xaero's own math, screen height only flips it).
        int x = (Integer) getEffectiveX.invoke(session, guiWidth, scale);
        int y = (Integer) getEffectiveY.invoke(session, cachedHeight, scale);
        return new Rect(x, y, w, h);
    }

    /** {@code module;id=xaerominimap:minimap;x=0;y=0;centered=false;fromRight=true;fromBottom=false;...} */
    @Nullable
    private static Rect fromConfig(int guiWidth) {
        Placement placement = placement();
        if (placement.fromBottom()) {
            return null;
        }
        float left = placement.centered() ? guiWidth / 2f - DEFAULT_SIZE / 2
                : placement.fromRight() ? guiWidth - placement.x() - DEFAULT_SIZE : placement.x();
        return new Rect(left, placement.y(), DEFAULT_SIZE, DEFAULT_SIZE);
    }

    /** The minimap's place from Xaero's config file, as last read. */
    private record Placement(boolean fromRight, boolean fromBottom, boolean centered, int x, int y) {
        static final Placement DEFAULT = new Placement(true, false, false, 0, 0);
    }

    /**
     * Audit L-24: the file is read at most every {@link #CONFIG_RECHECK_MS} and only again when it changed, not about
     * once a second on the render thread.
     */
    private static final long CONFIG_RECHECK_MS = 10_000;
    private static Placement cachedPlacement = Placement.DEFAULT;
    private static long placementCheckedAt = Long.MIN_VALUE;
    private static long placementModified = Long.MIN_VALUE;

    private static Placement placement() {
        long now = net.minecraft.Util.getMillis();
        if (now - placementCheckedAt < CONFIG_RECHECK_MS && placementCheckedAt != Long.MIN_VALUE) {
            return cachedPlacement;
        }
        placementCheckedAt = now;
        Path file = FabricLoader.getInstance().getConfigDir().resolve("xaerohud.txt");
        try {
            long modified = Files.isRegularFile(file) ? Files.getLastModifiedTime(file).toMillis() : -1;
            if (modified == placementModified) {
                return cachedPlacement;
            }
            placementModified = modified;
            cachedPlacement = modified < 0 ? Placement.DEFAULT : readPlacement(file);
        } catch (Exception e) {
            // Unreadable: keep the default top-right corner.
            cachedPlacement = Placement.DEFAULT;
        }
        return cachedPlacement;
    }

    private static Placement readPlacement(Path file) throws IOException {
        boolean fromRight = true;
        boolean fromBottom = false;
        boolean centered = false;
        int x = 0;
        int y = 0;
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            if (!line.startsWith("module;") || !line.contains("id=xaerominimap:minimap;")) {
                continue;
            }
            for (String part : line.split(";")) {
                int eq = part.indexOf('=');
                if (eq < 0) {
                    continue;
                }
                String key = part.substring(0, eq);
                String value = part.substring(eq + 1);
                switch (key) {
                    case "x" -> x = Integer.parseInt(value);
                    case "y" -> y = Integer.parseInt(value);
                    case "centered" -> centered = Boolean.parseBoolean(value);
                    case "fromRight" -> fromRight = Boolean.parseBoolean(value);
                    case "fromBottom" -> fromBottom = Boolean.parseBoolean(value);
                    default -> {
                    }
                }
            }
        }
        return new Placement(fromRight, fromBottom, centered, x, y);
    }
}
