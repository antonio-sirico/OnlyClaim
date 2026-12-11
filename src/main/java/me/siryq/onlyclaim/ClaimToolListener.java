package me.siryq.onlyclaim;

import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.ItemStack;

import java.util.*;

public class ClaimToolListener implements Listener {

    private final OnlyClaim plugin;
    // Mappa che memorizza temporaneamente i due punti selezionati per ogni giocatore
    private final Map<UUID, Location[]> selections = new HashMap<>();

    public ClaimToolListener(OnlyClaim plugin) {
        this.plugin = plugin;
    }

    @EventHandler
    public void onInteract(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        ItemStack item = event.getItem();

        // 1. Controllo validità dell'oggetto (deve essere il Claim Tool)
        if (!plugin.isClaimTool(item)) return;

        // 2. Controllo se ha cliccato un blocco
        if (event.getClickedBlock() == null) return;

        // Impediamo alla zappa di arare il terreno o attivare altri eventi
        event.setCancelled(true);

        Location clickedLoc = event.getClickedBlock().getLocation();
        UUID uuid = player.getUniqueId();

        // Inizializza l'array se è la prima volta che il giocatore seleziona
        selections.putIfAbsent(uuid, new Location[2]);
        Location[] currentSel = selections.get(uuid);

        // 3. Il nuovo punto deve restare nel limite dei chunk rispetto all'altro punto già scelto.
        //    Se lo supera viene rifiutato e l'altro punto resta selezionato.
        boolean isPos1 = event.getAction() == Action.LEFT_CLICK_BLOCK;
        Location otherPoint = isPos1 ? currentSel[1] : currentSel[0];
        if (otherPoint != null && exceedsLimit(player, otherPoint, clickedLoc)) return;

        // Gestione Sinistro (Pos 1) e Destro (Pos 2)
        if (event.getAction() == Action.LEFT_CLICK_BLOCK) {
            currentSel[0] = clickedLoc;
            player.sendMessage(plugin.getConfigManager().getMessage("pos-1-set"));
        } else if (event.getAction() == Action.RIGHT_CLICK_BLOCK) {
            currentSel[1] = clickedLoc;
            player.sendMessage(plugin.getConfigManager().getMessage("pos-2-set"));
        }

        // 4. Gestione Visualizzatore Particelle
        if (currentSel[0] != null && currentSel[1] != null) {
            plugin.startVisualizer(player, currentSel[0], currentSel[1], org.bukkit.Color.YELLOW);

            String pendingName = plugin.getPendingName(player.getUniqueId());
            String nameToShow;

            nameToShow = Objects.requireNonNullElseGet(pendingName, () -> plugin.getConfigManager().getMessageRaw("default-claim-name-format")
                    .replace("{player}", player.getName()));

            // Recuperiamo la lista dal config e la inviamo riga per riga
            List<String> summary = plugin.getConfigManager().getMessageList("selection-summary");
            for (String line : summary) {
                player.sendMessage(line.replace("{name}", nameToShow));
            }

            // Chunk della selezione e chunk ancora disponibili per il giocatore
            ClaimManager cm = plugin.getClaimManager();
            int area = (Math.abs(currentSel[0].getBlockX() - currentSel[1].getBlockX()) + 1)
                    * (Math.abs(currentSel[0].getBlockZ() - currentSel[1].getBlockZ()) + 1);
            int maxChunks = cm.getMaxChunksForPlayer(player);
            String available = maxChunks == ClaimManager.UNLIMITED
                    ? "∞"
                    : ClaimManager.formatChunks(Math.max(0, maxChunks * 256 - cm.getTotalUsedArea(uuid)));

            player.sendMessage(plugin.getConfigManager().getMessage("selection-budget")
                    .replace("{chunks}", ClaimManager.formatChunks(area))
                    .replace("{available}", available));
        }
    }

    /**
     * true (e messaggio al giocatore) se il rettangolo tra i due punti supera i chunk disponibili.
     * Stesso calcolo della guida visiva: se il punto è dentro il bordo rosso, qui viene accettato.
     * Non si applica ai sottoclaim (primo punto dentro un proprio claim), che non consumano chunk.
     */
    private boolean exceedsLimit(Player player, Location anchor, Location newPoint) {
        if (!anchor.getWorld().equals(newPoint.getWorld())) return false; // gestito alla creazione

        ClaimManager cm = plugin.getClaimManager();
        Claim editing = plugin.getResizeTarget(player.getUniqueId());
        if (editing != null) {
            if (editing.isSubClaim()) return false; // i sottoclaim non consumano chunk
        } else {
            Claim ownClaim = cm.getMainClaimAtColumn(anchor);
            if (ownClaim != null && ownClaim.getOwner().equals(player.getUniqueId())) return false;
        }

        int area = (Math.abs(anchor.getBlockX() - newPoint.getBlockX()) + 1)
                * (Math.abs(anchor.getBlockZ() - newPoint.getBlockZ()) + 1);
        if (cm.fitsLimit(player, area, editing)) return false;
        int available = cm.getAvailableArea(player, editing);

        player.sendMessage(plugin.getConfigManager().getMessage("selection-too-big")
                .replace("{needed}", ClaimManager.formatChunks(area))
                .replace("{available}", ClaimManager.formatChunks(available)));
        plugin.playSound(player, org.bukkit.Sound.ENTITY_VILLAGER_NO);
        return true;
    }

    /**
     * Permette alle altre classi (OnlyClaim e ClaimCommand) di accedere alle selezioni attive.
     */
    public Map<UUID, Location[]> getSelections() {
        return selections;
    }
}