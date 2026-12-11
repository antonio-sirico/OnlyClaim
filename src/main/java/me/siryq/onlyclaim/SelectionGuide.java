package me.siryq.onlyclaim;

import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.entity.Player;

/**
 * Guida visiva durante la selezione con lo strumento, attiva dopo il primo punto
 * e solo con lo strumento in mano:
 * - claim nuovo: bordo esatto dell'area raggiungibile con i chunk disponibili, disegnato solo
 *   intorno al giocatore, più un indicatore nella barra sopra l'hotbar;
 * - sottoclaim (primo punto dentro un proprio claim): bordo del claim principale.
 * Il bordo usa lo stesso calcolo del controllo sul secondo punto, quindi non può essere diverso.
 */
public class SelectionGuide implements Runnable {

    /** Ogni quanti tick aggiornare la guida. */
    public static final long PERIOD_TICKS = 10L;

    /** Raggio (in blocchi) intorno al giocatore in cui viene disegnato il bordo del limite. */
    private static final int DRAW_RADIUS = 20;

    /** Oltre questo lato il bordo del claim principale viene mostrato solo agli angoli. */
    private static final int FULL_BORDER_MAX_SIDE = 64;

    /** Distanza entro cui si vedono gli angoli di un claim grande. */
    private static final int CORNER_VIEW_DISTANCE = 40;

    private static final Particle.DustOptions LIMIT_DUST = new Particle.DustOptions(Color.RED, 1.2f);
    private static final Particle.DustOptions PARENT_DUST = new Particle.DustOptions(Color.AQUA, 1.2f);

    private final OnlyClaim plugin;

    public SelectionGuide(OnlyClaim plugin) {
        this.plugin = plugin;
    }

    @Override
    public void run() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (!plugin.isClaimTool(player.getInventory().getItemInMainHand())) continue;

            Location[] selection = plugin.getSelection(player.getUniqueId());
            if (selection == null) continue;

            // Il primo punto impostato fa da riferimento
            Location anchor = selection[0] != null ? selection[0] : selection[1];
            if (anchor == null || !anchor.getWorld().equals(player.getWorld())) continue;

            ClaimManager cm = plugin.getClaimManager();
            Claim editing = plugin.getResizeTarget(player.getUniqueId());
            if (editing != null) {
                // Ridimensionamento: sottoclaim -> bordo del principale; claim -> limite con i suoi chunk liberati
                Claim parent = editing.isSubClaim() ? cm.getParent(editing) : null;
                if (parent != null) showSubClaimGuide(player, anchor, parent);
                else showLimitGuide(player, anchor, editing);
                continue;
            }

            Claim ownClaim = cm.getMainClaimAtColumn(anchor);
            if (ownClaim != null && ownClaim.getOwner().equals(player.getUniqueId())) {
                showSubClaimGuide(player, anchor, ownClaim);
            } else {
                showLimitGuide(player, anchor, null);
            }
        }
    }

    // =====================================================================
    // CLAIM NUOVO: limite dei chunk
    // =====================================================================

    private void showLimitGuide(Player player, Location anchor, Claim editing) {
        ClaimManager cm = plugin.getClaimManager();
        int available = cm.getAvailableArea(player, editing);

        // Area che si otterrebbe mettendo il secondo punto dove si trova il giocatore
        int width = Math.abs(player.getLocation().getBlockX() - anchor.getBlockX()) + 1;
        int length = Math.abs(player.getLocation().getBlockZ() - anchor.getBlockZ()) + 1;
        int area = width * length;

        ConfigManager cfg = plugin.getConfigManager();
        String text;
        if (available == ClaimManager.UNLIMITED) {
            text = cfg.getMessageRaw("guide-unlimited");
        } else {
            text = cfg.getMessageRaw("guide-limit")
                    .replace("{status}", cfg.getMessageRaw(cm.fitsLimit(player, area, editing) ? "guide-ok" : "guide-over"))
                    .replace("{available}", ClaimManager.formatChunks(available));
            drawLimitBorder(player, anchor, available);
        }
        if (editing != null) text = cfg.getMessageRaw("guide-resize-prefix").replace("{name}", editing.getName()) + text;

        sendActionBar(player, text
                .replace("{width}", String.valueOf(width))
                .replace("{length}", String.valueOf(length))
                .replace("{chunks}", ClaimManager.formatChunks(area)));
    }

    /**
     * Disegna il bordo esatto dell'area valida per il secondo punto, solo entro DRAW_RADIUS
     * dal giocatore. Il bordo è "a scalini": per ogni colonna (e per ogni riga) si calcola
     * fin dove si può arrivare con i blocchi disponibili.
     */
    private void drawLimitBorder(Player player, Location anchor, int available) {
        int ax = anchor.getBlockX();
        int az = anchor.getBlockZ();
        int px = player.getLocation().getBlockX();
        int pz = player.getLocation().getBlockZ();
        double y = player.getLocation().getY() + 1.1;

        // Per ogni colonna x vicina: bordi nord/sud
        for (int x = px - DRAW_RADIUS; x <= px + DRAW_RADIUS; x++) {
            int reach = ClaimManager.maxReach(available, x - ax);
            if (reach < 0) continue;
            drawIfNear(player, x + 0.5, y, az - reach, px, pz);        // bordo nord (lato del blocco)
            drawIfNear(player, x + 0.5, y, az + reach + 1, px, pz);    // bordo sud
        }

        // Per ogni riga z vicina: bordi ovest/est
        for (int z = pz - DRAW_RADIUS; z <= pz + DRAW_RADIUS; z++) {
            int reach = ClaimManager.maxReach(available, z - az);
            if (reach < 0) continue;
            drawIfNear(player, ax - reach, y, z + 0.5, px, pz);        // bordo ovest
            drawIfNear(player, ax + reach + 1, y, z + 0.5, px, pz);    // bordo est
        }
    }

    private void drawIfNear(Player player, double x, double y, double z, int px, int pz) {
        if (Math.abs(x - px) > DRAW_RADIUS || Math.abs(z - pz) > DRAW_RADIUS) return;
        player.spawnParticle(Particle.DUST, x, y, z, 1, LIMIT_DUST);
    }

    // =====================================================================
    // SOTTOCLAIM: bordo del claim principale
    // =====================================================================

    private void showSubClaimGuide(Player player, Location anchor, Claim parent) {
        int width = Math.abs(player.getLocation().getBlockX() - anchor.getBlockX()) + 1;
        int length = Math.abs(player.getLocation().getBlockZ() - anchor.getBlockZ()) + 1;

        sendActionBar(player, plugin.getConfigManager().getMessageRaw("guide-subclaim")
                .replace("{parent}", parent.getName())
                .replace("{width}", String.valueOf(width))
                .replace("{length}", String.valueOf(length)));

        double minX = parent.getMinX();
        double maxX = parent.getMaxX() + 1;
        double minZ = parent.getMinZ();
        double maxZ = parent.getMaxZ() + 1;
        double y = player.getLocation().getY() + 1.1;

        boolean large = (maxX - minX) > FULL_BORDER_MAX_SIDE || (maxZ - minZ) > FULL_BORDER_MAX_SIDE;
        if (!large) {
            for (double x = minX; x <= maxX; x += 1) {
                player.spawnParticle(Particle.DUST, x, y, minZ, 1, PARENT_DUST);
                player.spawnParticle(Particle.DUST, x, y, maxZ, 1, PARENT_DUST);
            }
            for (double z = minZ; z <= maxZ; z += 1) {
                player.spawnParticle(Particle.DUST, minX, y, z, 1, PARENT_DUST);
                player.spawnParticle(Particle.DUST, maxX, y, z, 1, PARENT_DUST);
            }
            return;
        }

        // Claim grande: solo colonne di particelle agli angoli, e solo se il giocatore è vicino
        double[][] corners = {{minX, minZ}, {minX, maxZ}, {maxX, minZ}, {maxX, maxZ}};
        Location pl = player.getLocation();
        for (double[] corner : corners) {
            double dx = corner[0] - pl.getX();
            double dz = corner[1] - pl.getZ();
            if (dx * dx + dz * dz > CORNER_VIEW_DISTANCE * CORNER_VIEW_DISTANCE) continue;
            for (double cy = pl.getY() - 1; cy <= pl.getY() + 4; cy += 0.5) {
                player.spawnParticle(Particle.DUST, corner[0], cy, corner[1], 1, PARENT_DUST);
            }
        }
    }

    private void sendActionBar(Player player, String legacyText) {
        player.sendActionBar(LegacyComponentSerializer.legacySection().deserialize(legacyText));
    }
}
