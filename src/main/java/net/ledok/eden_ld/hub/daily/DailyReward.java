package net.ledok.eden_ld.hub.daily;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.ledok.eden_ld.EdenLD;
import net.ledok.eden_ld.compat.EconomyCompat;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import java.util.List;
import java.util.Optional;

/**
 * What a daily quest (or the all-quests bonus) pays out. {@code text} is a note for rewards
 * the tab can't show by itself (commands); it may be a translate component resolved through
 * the server lang tables.
 */
public record DailyReward(List<ItemStack> items, int xp, long lc, List<String> commands,
                          Optional<Component> text) {

    public static final DailyReward NONE = new DailyReward(List.of(), 0, 0, List.of(), Optional.empty());

    public static final Codec<DailyReward> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            ItemStack.CODEC.listOf().optionalFieldOf("items", List.of()).forGetter(DailyReward::items),
            Codec.INT.optionalFieldOf("xp", 0).forGetter(DailyReward::xp),
            Codec.LONG.optionalFieldOf("lc", 0L).forGetter(DailyReward::lc),
            Codec.STRING.listOf().optionalFieldOf("commands", List.of()).forGetter(DailyReward::commands),
            ComponentSerialization.CODEC.optionalFieldOf("text").forGetter(DailyReward::text)
    ).apply(instance, DailyReward::new));

    /** The display form for one player: note localized, LC hidden when Economy_LD can't pay it. */
    public net.ledok.eden_ld.hub.HubPayloads.RewardView view(ServerPlayer player) {
        return new net.ledok.eden_ld.hub.HubPayloads.RewardView(items, xp,
                EconomyCompat.available() ? lc : 0,
                text.map(note -> net.ledok.eden_ld.hub.lang.ServerLang.localize(player, note))
                        .orElse(Component.empty()));
    }

    /** Items into the inventory (dropped when full), XP, LC, then commands as the server. */
    public void grant(ServerPlayer player) {
        for (ItemStack stack : items) {
            ItemStack copy = stack.copy();
            if (!player.getInventory().add(copy) && !copy.isEmpty()) {
                player.drop(copy, false);
            }
        }
        if (xp > 0) {
            player.giveExperiencePoints(xp);
        }
        giveLc(player, lc);
        MinecraftServer server = player.getServer();
        if (server != null) {
            for (String command : commands) {
                try {
                    server.getCommands().performPrefixedCommand(
                            server.createCommandSourceStack().withSuppressedOutput(),
                            command.replace("{player}", player.getGameProfile().getName()));
                } catch (Exception e) {
                    EdenLD.LOGGER.error("[Dailies] Reward command failed: {}", command, e);
                }
            }
        }
    }

    /**
     * Audit L-4: the LC used to be fire-and-forget, so a failed Economy_LD give left the slot claimed and the LC only
     * in the log. Now a failed give mails the coins instead (Eden reward mail, claimable from the hub's Mail tab); when
     * mail can't take them either, the log line names the player and the amount for staff. Without Economy_LD the LC
     * isn't shown ({@link #view}) and nothing is owed, as before.
     */
    private static void giveLc(ServerPlayer player, long lc) {
        if (lc <= 0 || !EconomyCompat.available()) {
            return;
        }
        java.util.UUID uuid = player.getUUID();
        String name = player.getGameProfile().getName();
        EconomyCompat.give(player, lc, given -> {
            if (given) {
                return;
            }
            if (!net.ledok.eden_ld.api.hub.EdenMailApi.available()) {
                EdenLD.LOGGER.error("[Dailies] {} LC for {} ({}) could not be given nor mailed; staff, give them by hand.",
                        lc, name, uuid);
                return;
            }
            net.ledok.eden_ld.api.hub.EdenMailApi.sendReward(new net.ledok.eden_ld.api.hub.EdenMailApi.Reward(uuid, "",
                            "mail.eden_ld.dailies_lc.title", "mail.eden_ld.dailies_lc.body",
                            List.of(String.valueOf(lc)), List.of(), lc, 0, "eden_ld:dailies-lc"))
                    .thenAccept(id -> {
                        if (id == null || id < 0) {
                            EdenLD.LOGGER.error("[Dailies] {} LC for {} ({}) could not be given nor mailed; staff, give "
                                    + "them by hand.", lc, name, uuid);
                        } else {
                            EdenLD.LOGGER.warn("[Dailies] Giving {} LC to {} failed; mailed them instead (mail #{}).",
                                    lc, name, id);
                        }
                    });
        });
    }
}
