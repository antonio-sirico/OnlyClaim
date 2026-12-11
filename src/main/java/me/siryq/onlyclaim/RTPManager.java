package me.siryq.onlyclaim;

import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

public class RTPManager {

    private static final int MAX_ATTEMPTS = 20;
    private static final int MIN_RANGE = 100;

    private final OnlyClaim plugin;
    private final Map<UUID, Long> rtpCooldowns = new HashMap<>();
    /** Giocatori con una ricerca in corso: evita di avviarne più di una alla volta. */
    private final Set<UUID> searching = new HashSet<>();
    private final Random random = new Random();

    public RTPManager(OnlyClaim plugin) {
        this.plugin = plugin;
    }

    public void teleportRandomly(Player player) {
        UUID uuid = player.getUniqueId();

        // 1. Controllo Permessi
        if (!player.hasPermission("onlyclaim.command.rtp")) {
            player.sendMessage(plugin.getConfigManager().getMessage("no-permission"));
            return;
        }

        if (searching.contains(uuid)) return;

        // 2. Gestione Cooldown
        if (!player.hasPermission("onlyclaim.rtp.bypass")) {
            int cooldownTime = plugin.getConfig().getInt("rtp-cooldown", 60);
            Long lastUse = rtpCooldowns.get(uuid);
            if (lastUse != null) {
                long secondsLeft = (lastUse / 1000 + cooldownTime) - (System.currentTimeMillis() / 1000);
                if (secondsLeft > 0) {
                    player.sendMessage(rtpMessage("rtp-cooldown-msg").replace("{time}", String.valueOf(secondsLeft)));
                    return;
                }
            }
        }

        player.sendMessage(rtpMessage("rtp-searching"));

        int range = Math.max(MIN_RANGE, plugin.getConfig().getInt("rtp-range", 5000));
        searching.add(uuid);
        tryLocation(player, player.getWorld(), range, 0);
    }

    /**
     * Prova una posizione casuale; il chunk viene caricato in modo asincrono
     * così il server non si blocca durante la ricerca.
     */
    private void tryLocation(Player player, World world, int range, int attempt) {
        if (!player.isOnline()) {
            searching.remove(player.getUniqueId());
            return;
        }

        if (attempt >= MAX_ATTEMPTS) {
            searching.remove(player.getUniqueId());
            player.sendMessage(rtpMessage("rtp-no-location"));
            plugin.playSound(player, Sound.ENTITY_VILLAGER_NO);
            return;
        }

        int x = random.nextInt(range * 2 + 1) - range;
        int z = random.nextInt(range * 2 + 1) - range;

        world.getChunkAtAsync(x >> 4, z >> 4).thenAccept(chunk -> {
            Location safe = findSafeSpot(world, x, z);
            if (safe == null) {
                tryLocation(player, world, range, attempt + 1);
                return;
            }
            teleport(player, safe);
        });
    }

    private void teleport(Player player, Location loc) {
        player.teleportAsync(loc).thenAccept(success -> {
            searching.remove(player.getUniqueId());
            if (!success) {
                player.sendMessage(rtpMessage("rtp-no-location"));
                return;
            }

            rtpCooldowns.put(player.getUniqueId(), System.currentTimeMillis());

            String title = plugin.getConfigManager().getMessageRaw("rtp-title");
            String sub = plugin.getConfigManager().getMessageRaw("rtp-subtitle");
            player.sendTitle(title, sub, 10, 40, 10);
            plugin.playSound(player, Sound.ENTITY_ENDERMAN_TELEPORT);
        });
    }

    /** Punto sicuro fuori dai claim nella colonna (x, z), o null. */
    private Location findSafeSpot(World world, int x, int z) {
        Location loc = SafeLocation.findInColumn(world, x, z);
        if (loc == null || plugin.getClaimManager().getClaimAtColumn(loc) != null) return null;
        return loc;
    }

    /** Messaggio RTP con il solo prefisso RTP (al posto di quello principale del plugin). */
    private String rtpMessage(String key) {
        String prefix = plugin.getConfigManager().getMessageRaw("rtp-prefix");
        return plugin.getConfigManager().getMessageRaw(key).replace("{prefix}", prefix);
    }
}
