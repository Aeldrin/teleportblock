package com.aeldrin.teleportblock.compat.ftbteams;

import dev.ftb.mods.ftbteams.api.FTBTeamsAPI;

import java.util.UUID;

// Совместимость с FTB Teams (2.3) - для приватных пар: команда владельца тоже может ими пользоваться.
// Отдельный класс, а не часть FTBChunksCompat: FTB Teams бывает установлен без FTB Chunks.
// Вызывать только под ModList.isLoaded("ftbteams").
// У FTB Teams у каждого игрока есть своя "личная" команда; arePlayersInSameTeam сравнивает
// текущие команды игроков, поэтому для игроков без общей команды вернёт false.
public class FTBTeamsCompat {

    public static boolean areTeammates(UUID player, UUID owner) {
        FTBTeamsAPI.API api = FTBTeamsAPI.api();
        return api.isManagerLoaded() && api.getManager().arePlayersInSameTeam(player, owner);
    }
}
