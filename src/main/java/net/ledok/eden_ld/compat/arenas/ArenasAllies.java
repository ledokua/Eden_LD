package net.ledok.eden_ld.compat.arenas;

import net.ledok.arenas_ld.api.ArenasApi;
import net.ledok.eden_ld.hub.ally.AllyPayloads.State;
import net.ledok.eden_ld.hub.ally.AllySync;

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The only class using ArenasApi 4.62.1's ally calls: who is in a run and how they are, for Eden's ally frames, and no
 * Arenas sidebar for players who get the frames.
 */
final class ArenasAllies {

    private ArenasAllies() {
    }

    static void register() {
        ArenasApi.setAllyFramesHost(AllySync::shownTo);
        AllySync.runs(server -> {
            Map<UUID, List<ArenasApi.RunAlly>> runs = ArenasApi.runAllies(server);
            // A run's members share one list: convert each once.
            Map<List<ArenasApi.RunAlly>, List<AllySync.Member>> converted = new IdentityHashMap<>();
            Map<UUID, List<AllySync.Member>> members = new HashMap<>();
            runs.forEach((player, run) -> members.put(player,
                    converted.computeIfAbsent(run, list -> list.stream().map(ArenasAllies::member).toList())));
            return members;
        });
    }

    private static AllySync.Member member(ArenasApi.RunAlly ally) {
        State state = switch (ally.state()) {
            case ALIVE -> State.ALIVE;
            case DOWNED -> State.DOWNED;
            case OUT -> State.OUT;
            case OFFLINE -> State.OFFLINE;
        };
        return new AllySync.Member(ally.player(), ally.name(), state, ally.secondsLeft());
    }
}
