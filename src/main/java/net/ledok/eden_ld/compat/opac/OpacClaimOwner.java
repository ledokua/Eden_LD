package net.ledok.eden_ld.compat.opac;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import xaero.pac.common.claims.player.api.IPlayerChunkClaimAPI;
import xaero.pac.common.server.api.OpenPACServerAPI;
import xaero.pac.common.server.claims.api.IServerClaimsManagerAPI;

import java.util.UUID;

/**
 * Who owns the OPAC claim at a position (1.3.141: a report's case shows it for where the reporter and the target were).
 * Only loaded when OPAC is: callers check {@link OpacCompat#LOADED} and catch {@link RuntimeException} and
 * {@link LinkageError}, so a different OPAC API never breaks the case. In-memory lookups on the server thread.
 */
public final class OpacClaimOwner {

    /** OPAC's own owner ids for server claims and expired claims ({@code PlayerConfig}, not API). */
    private static final UUID SERVER_CLAIM = new UUID(0, 0), EXPIRED_CLAIM = new UUID(0, 1);

    private OpacClaimOwner() {
    }

    /**
     * {@code state}: "unclaimed", "server", "expired" or "owned"; for an owned claim {@code owner} (uuid), {@code name}
     * (OPAC's name for them, maybe "") and {@code party} (their OPAC party's name, "" for none or when parties are off).
     */
    public static CompoundTag at(MinecraftServer server, ResourceLocation dimension, BlockPos pos) {
        OpenPACServerAPI api = OpenPACServerAPI.get(server);
        IServerClaimsManagerAPI claims = api.getServerClaimsManager();
        IPlayerChunkClaimAPI claim = claims.get(dimension, pos);
        CompoundTag tag = new CompoundTag();
        if (claim == null || claim.getPlayerId() == null) {
            tag.putString("state", "unclaimed");
            return tag;
        }
        UUID owner = claim.getPlayerId();
        if (owner.equals(SERVER_CLAIM)) {
            tag.putString("state", "server");
            return tag;
        }
        if (owner.equals(EXPIRED_CLAIM)) {
            tag.putString("state", "expired");
            return tag;
        }
        tag.putString("state", "owned");
        tag.putUUID("owner", owner);
        String name = "";
        if (claims.hasPlayerInfo(owner)) {
            String known = claims.getPlayerInfo(owner).getPlayerUsername();
            name = known == null ? "" : known;
        }
        tag.putString("name", name);
        String party = "";
        try {
            var found = api.getPartyManager().getPartyByMember(owner);
            if (found != null && found.getDefaultName() != null) {
                party = found.getDefaultName();
            }
        } catch (RuntimeException e) {
            // Parties off, or Eden's guilds are the party system: no party name.
        }
        tag.putString("party", party);
        return tag;
    }
}
