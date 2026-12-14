package net.ledok.eden_ld.api.hub;

import net.ledok.eden_ld.hub.moderation.ReportDesk;
import net.ledok.eden_ld.hub.moderation.ReportRules;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.UUID;

/**
 * File player reports for staff (source-stable). Server thread.
 *
 * <p>A report lands in the Moderation window's <b>Reports</b> section; online staff with
 * {@code eden_ld.admin.reports} get a chat line with [Open] at once, and on join while any are open.
 */
public final class EdenModerationApi {

    /** Reports one player may file within ten minutes (across every mod). */
    public static final int RATE_LIMIT = ReportRules.RATE_LIMIT;
    /** Characters of text kept (longer text is cut, not refused). */
    public static final int MAX_TEXT = ReportRules.MAX_TEXT;
    /** Log lines kept (the first ones), and characters per line. */
    public static final int MAX_LOG_LINES = ReportRules.MAX_LOG_LINES;
    public static final int MAX_LOG_LINE = ReportRules.MAX_LOG_LINE;

    private EdenModerationApi() {
    }

    /**
     * Files a report from {@code reporter} (online or not). {@code category} says what it's about — your mod's id and
     * a kind, e.g. {@code "duels_ld:wager"}; {@code reference} your own id of the thing, e.g. {@code "#1042"} ("" for
     * none); {@code text} the player's words; {@code log} what your mod knows about it, one line each (may be empty).
     *
     * @return the new report's id, or -1 when refused: blank text, or the reporter filed {@link #RATE_LIMIT} reports
     * in the last ten minutes. Text and log past their caps are cut, not refused.
     */
    public static long report(MinecraftServer server, UUID reporter, String category, String reference, String text,
                              List<String> log) {
        return ReportDesk.file(server, reporter, category, reference, text, log);
    }

    // ---------------------------------------------------------------- suggestions (1.3.83+)

    /** Characters of a suggestion's payload kept (longer is cut): NBT strings hold 65,535 bytes of UTF-8. */
    public static final int MAX_PAYLOAD = ReportRules.MAX_PAYLOAD;

    /**
     * A staff member's review screen for your suggestions: called on the server thread when they press
     * [Open in editor] on one in the Moderation window. Open your own screen for {@code staff} with what the author
     * proposed, and when they decide, call {@link #resolve}.
     */
    @FunctionalInterface
    public interface SuggestionEditor {
        void open(ServerPlayer staff, long id, UUID author, String authorName, String reference, String text,
                  String payload);
    }

    /**
     * Files a suggestion: the same queue as reports (staff see it in Moderation → Reports, the author in their hub tab
     * «Звернення» with its status). {@code category} your mod's id and a kind, e.g. {@code "codex_ld:entry"};
     * {@code reference} what it changes (an entry id, a recipe id; "" for something new); {@code text} the author's
     * words; {@code payload} the proposed content, opaque to Eden (your editor reads it back); {@code log} any details
     * for staff.
     *
     * @return the new id, or -1 when refused: blank text, the author's rate limit ({@link #RATE_LIMIT} per ten
     * minutes), or the author already has an open suggestion of this category and reference.
     */
    public static long suggest(MinecraftServer server, UUID author, String category, String reference, String text,
                               String payload, List<String> log) {
        return ReportDesk.suggest(server, author, category, reference, text, payload, log);
    }

    /** Your review screen for {@code category} (one per category; the last one wins). */
    public static void registerSuggestionEditor(String category, SuggestionEditor editor) {
        ReportDesk.registerEditor(category, editor::open);
    }

    /**
     * Your verdict on suggestion {@code id}: accepted or rejected, with {@code reason} for the author (may be empty).
     * Eden sets the status, shows the reason in the author's tab and mails them. {@code by} is who decided (a staff
     * name). False when there's no such id.
     */
    public static boolean resolve(MinecraftServer server, long id, boolean accepted, String reason, String by) {
        return ReportDesk.resolve(server, id, accepted, reason, by);
    }

    // ---------------------------------------------------------------- sections and the staff log (1.3.162+)

    /**
     * Declares your Moderation section {@code id} (the same id as {@code EdenModerationSections.register} on the client)
     * and who may use it: {@code permissionNode} when LuckPerms has it set, else op level 2. Staff with the node see
     * the section in the window's sidebar; the node alone opens the window (the hub's Moderation tab). Call once at
     * init; registering an id again replaces its node. Your own payload handlers still check rights themselves.
     */
    public static void registerSection(String id, String permissionNode) {
        net.ledok.eden_ld.hub.moderation.ModerationSections.register(id, permissionNode);
    }

    /**
     * Records a staff action in Eden's staff log (Moderation → Staff log, and {@code eden_ld_staff_audit/}).
     * {@code modId} your mod's id: the action is stored as {@code "<modId>:<action>"} (audit L-9), so no mod's entry can
     * pass for Eden's own ({@code punish.ban}, {@code report.save}) or another mod's. {@code staff} who did it (null: the
     * console); {@code action} a section and a verb, e.g. {@code "tournament.start"}: the part before the first dot
     * (after your namespace) is the Staff log's section filter ({@code tournament} is one since 1.3.162; any other shows
     * as written but can't be picked in the filter); {@code target} the player it was about (null when none);
     * {@code detail} free text, e.g. {@code "t1 r2s1: winner Bob (forfeit)"}. Server thread; never touches the disk
     * here. Eden can't check that {@code staff} really did it: record only what your own rights checks let through.
     *
     * @since 1.3.170
     */
    public static void audit(String modId, MinecraftServer server, @Nullable ServerPlayer staff, String action,
                             @Nullable UUID target, String detail) {
        record(server, staff, namespaced(modId, action), target, detail);
    }

    /**
     * As {@link #audit(String, MinecraftServer, ServerPlayer, String, UUID, String)}, with the mod id found from the
     * calling class (the mod whose jar or classes folder holds it; {@code "api"} when none matches).
     *
     * @deprecated pass your mod id (1.3.170); kept so older callers still work, their actions now namespaced.
     */
    @Deprecated
    public static void audit(MinecraftServer server, @Nullable ServerPlayer staff, String action, @Nullable UUID target,
                             String detail) {
        Class<?> caller = StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE).getCallerClass();
        record(server, staff, namespaced(CALLERS.computeIfAbsent(caller.getName(), name -> modOf(caller)), action),
                target, detail);
    }

    private static void record(MinecraftServer server, @Nullable ServerPlayer staff, String action,
                               @Nullable UUID target, String detail) {
        if (staff != null) {
            net.ledok.eden_ld.hub.moderation.StaffAudit.record(staff, action, target, detail);
        } else {
            net.ledok.eden_ld.hub.moderation.StaffAudit.record(server.createCommandSourceStack(), action, target,
                    detail);
        }
    }

    /** The calling classes' mod ids, found once each. */
    private static final java.util.Map<String, String> CALLERS = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.regex.Pattern MOD_ID = java.util.regex.Pattern.compile("[a-z0-9_.-]{1,64}");

    /**
     * {@code "<modId>:<action>"}; a blank or malformed id becomes {@code "api"}, and a namespace the caller put in
     * {@code action} itself stays inside it ({@code "x:y"} from mod m is {@code "m:x:y"}, never {@code "x:y"}).
     */
    private static String namespaced(@Nullable String modId, @Nullable String action) {
        String id = modId == null ? "" : modId.strip().toLowerCase(java.util.Locale.ROOT);
        if (!MOD_ID.matcher(id).matches() || id.equals(net.ledok.eden_ld.EdenLD.MOD_ID)) {
            // Eden's own actions are recorded without a namespace; an API caller can't claim them.
            id = "api";
        }
        return id + ":" + (action == null ? "" : action);
    }

    /** The mod whose files hold {@code type}: its jar or classes folder, else a mod id in its package; else "api". */
    private static String modOf(Class<?> type) {
        java.nio.file.Path source = null;
        try {
            source = java.nio.file.Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI())
                    .toAbsolutePath().normalize();
        } catch (Exception e) {
            // No code source (a hidden class, a custom loader): the package lookup below.
        }
        var mods = net.fabricmc.loader.api.FabricLoader.getInstance().getAllMods();
        if (source != null) {
            for (net.fabricmc.loader.api.ModContainer mod : mods) {
                try {
                    for (java.nio.file.Path path : mod.getOrigin().getPaths()) {
                        if (source.equals(path.toAbsolutePath().normalize())) {
                            return mod.getMetadata().getId();
                        }
                    }
                } catch (RuntimeException e) {
                    // A nested jar's origin has no paths of its own.
                }
            }
        }
        java.util.Set<String> segments = new java.util.HashSet<>(java.util.Arrays.asList(type.getName().split("\\.")));
        for (net.fabricmc.loader.api.ModContainer mod : mods) {
            if (segments.contains(mod.getMetadata().getId())) {
                return mod.getMetadata().getId();
            }
        }
        return "api";
    }
}
