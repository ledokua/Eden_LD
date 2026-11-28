package net.ledok.eden_ld.hub.moderation;

import com.mojang.serialization.Codec;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.ledok.eden_ld.EdenLD;
import net.ledok.eden_ld.command.EdenPermissions;
import net.ledok.eden_ld.hub.HubPayloads;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * On duty (1.3.140, moderation plan 5.6 P4): {@code /duty} toggles it for anyone who can open the Moderation window.
 * Saved in the player's own file (a persistent attachment, {@code eden_ld:on_duty}), so it survives a relog; nothing
 * else stores it.
 * <p>
 * Notifications about reports ({@link ReportDesk}: the chat line about a new report, a player's reply, and the
 * window's toasts) go to on-duty staff first: while at least one <i>active</i> on-duty member with the reports node is
 * online, only they get them; otherwise everyone with the node, as before. Active means: not idle for more than
 * {@value #IDLE_MINUTES} minutes (vanilla's last-action time), not the report's own reporter or complained-about
 * player, and, for toasts, running Eden's client. A report's assignee is always told about the reporter's replies. An
 * on-duty member is reminded of it when they join. The Moderation window's Reports header lists the online
 * staff ({@link #onlineStaff}), on-duty marked. Both changes are audited ({@code duty.on}, {@code duty.off}).
 */
public final class StaffDuty {

    private static final AttachmentType<Boolean> ON_DUTY = AttachmentRegistry.<Boolean>builder()
            .persistent(Codec.BOOL)
            .copyOnDeath()
            .buildAndRegister(ResourceLocation.fromNamespaceAndPath(EdenLD.MOD_ID, "on_duty"));

    /** On-duty staff idle longer than this don't count as on duty for notifications. */
    static final int IDLE_MINUTES = 10;

    private StaffDuty() {
    }

    public static void initialize() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registry, environment) -> dispatcher.register(
                Commands.literal("duty").requires(StaffDuty::mayCommand)
                        .executes(context -> {
                            ServerPlayer player = context.getSource().getPlayerOrException();
                            set(player, !onDuty(player));
                            return 1;
                        })));
        // A forgotten /duty silences other staff's notifications: say so on every join.
        net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents.JOIN.register((handler, sender, server) ->
                server.execute(() -> {
                    ServerPlayer player = handler.getPlayer();
                    if (player.hasDisconnected() || !onDuty(player)) {
                        return;
                    }
                    if (!isStaff(player)) {
                        // No longer staff (1.3.140 review): the flag is dropped quietly; /duty is gone for them.
                        player.removeAttached(ON_DUTY);
                    } else {
                        player.sendSystemMessage(Component.translatable("message.eden_ld.duty.still_on")
                                .withStyle(ChatFormatting.AQUA));
                    }
                }));
    }

    /** Anyone who can open the Moderation window (any admin node, a BanHammer command, or op). */
    public static boolean isStaff(ServerPlayer player) {
        return (EdenPermissions.staff(player) & HubPayloads.HomeData.STAFF_MODERATION) != 0;
    }

    private static boolean mayCommand(CommandSourceStack source) {
        ServerPlayer player = source.getPlayer();
        return player != null && isStaff(player);
    }

    public static boolean onDuty(ServerPlayer player) {
        return player.getAttachedOrElse(ON_DUTY, false);
    }

    private static void set(ServerPlayer player, boolean on) {
        if (on) {
            player.setAttached(ON_DUTY, true);
        } else {
            player.removeAttached(ON_DUTY);
        }
        player.sendSystemMessage(Component.translatable(on ? "message.eden_ld.duty.on" : "message.eden_ld.duty.off")
                .withStyle(ChatFormatting.AQUA));
        StaffAudit.record(player, on ? "duty.on" : "duty.off", null, "");
    }

    /**
     * Who gets a report notification now: everyone with the reports node unless an active on-duty one is online, then
     * only active on-duty ones. {@code anyOnDuty} from {@link #anyOnDuty} (asked once per report and round, with the
     * same {@code toast}).
     */
    static boolean notified(ServerPlayer staff, boolean anyOnDuty, boolean toast) {
        return !anyOnDuty || active(staff, toast);
    }

    /** On duty and not idle (and, for a toast, able to show one). */
    private static boolean active(ServerPlayer player, boolean toast) {
        return onDuty(player)
                && net.minecraft.Util.getMillis() - player.getLastActionTime() <= IDLE_MINUTES * 60_000L
                && (!toast || net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.canSend(player,
                        HubPayloads.AdminData.TYPE));
    }

    /**
     * Whether an active on-duty staff member who may handle reports is online, leaving out the report's reporter and
     * complained-about player ({@code report} null: nobody left out); {@code toast}: they must be able to show one.
     */
    static boolean anyOnDuty(MinecraftServer server, @org.jetbrains.annotations.Nullable Report report,
                             boolean toast) {
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (report != null && (player.getUUID().equals(report.reporter) || player.getUUID().equals(report.target))) {
                continue;
            }
            if (active(player, toast) && ReportDesk.mayHandle(player)) {
                return true;
            }
        }
        return false;
    }

    /**
     * The online staff as {@code viewer} may see them, on-duty first, then by name: {@code name}, {@code duty}, and
     * {@code vanished} (only ever set for a viewer allowed to see vanished staff; others don't get them at all).
     */
    static ListTag onlineStaff(ServerPlayer viewer) {
        List<ServerPlayer> staff = new ArrayList<>();
        for (ServerPlayer player : viewer.server.getPlayerList().getPlayers()) {
            if (!Vanish.hiddenFrom(viewer, player.getUUID()) && isStaff(player)) {
                staff.add(player);
            }
        }
        staff.sort(Comparator.comparing((ServerPlayer p) -> !onDuty(p))
                .thenComparing(p -> p.getGameProfile().getName(), String.CASE_INSENSITIVE_ORDER));
        ListTag list = new ListTag();
        for (ServerPlayer player : staff) {
            CompoundTag entry = new CompoundTag();
            entry.putString("name", player.getGameProfile().getName());
            entry.putBoolean("duty", onDuty(player));
            if (Vanish.isVanished(player)) {
                entry.putBoolean("vanished", true);
            }
            list.add(entry);
        }
        return list;
    }
}
