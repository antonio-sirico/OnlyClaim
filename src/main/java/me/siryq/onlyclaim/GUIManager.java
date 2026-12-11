package me.siryq.onlyclaim;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

public class GUIManager implements Listener {

    private static final int SIZE = 18;
    private static final int ITEMS_PER_PAGE = 9;
    private static final int SLOT_PREV = 9;
    private static final int SLOT_CENTER = 13;
    private static final int SLOT_NEXT = 17;

    private final OnlyClaim plugin;

    public GUIManager(OnlyClaim plugin) {
        this.plugin = plugin;
    }

    /**
     * Identifica i menu del plugin (al posto del titolo) e ricorda pagina e claim mostrati.
     */
    private static final class ClaimMenu implements InventoryHolder {
        private final Claim parent;          // null = menu principale
        private final int page;
        private final List<Claim> shown;     // claim nella pagina, nell'ordine degli slot
        private Inventory inventory;

        private ClaimMenu(Claim parent, int page, List<Claim> shown) {
            this.parent = parent;
            this.page = page;
            this.shown = shown;
        }

        @Override
        public @NotNull Inventory getInventory() {
            return inventory;
        }
    }

    // =====================================================================
    // APERTURA MENU
    // =====================================================================

    public void openClaimsMenu(Player player) {
        openClaimsMenu(player, 0);
    }

    /**
     * Menu principale con i territori del giocatore (Grass Blocks).
     */
    public void openClaimsMenu(Player player, int page) {
        List<Claim> myClaims = plugin.getClaimManager().getAllClaims().stream()
                .filter(c -> c.getOwner().equals(player.getUniqueId()))
                .collect(Collectors.toList());

        int maxPage = maxPage(myClaims.size());
        page = Math.max(0, Math.min(page, maxPage));
        List<Claim> pageClaims = pageOf(myClaims, page);

        // Totale calcolato come il limite reale: blocchi totali / 256
        int totalArea = plugin.getClaimManager().getTotalUsedArea(player.getUniqueId());
        String totalUsed = formatChunks(totalArea);
        int maxLimit = plugin.getClaimManager().getMaxChunksForPlayer(player);
        String maxLimitStr = (maxLimit == ClaimManager.UNLIMITED) ? "∞" : String.valueOf(maxLimit);

        String rawTitle = plugin.getConfigManager().getMessageRaw("gui-main-title");
        ClaimMenu menu = new ClaimMenu(null, page, pageClaims);
        Inventory gui = Bukkit.createInventory(menu, SIZE, rawTitle.isEmpty() ? "I tuoi Territori" : rawTitle);
        menu.inventory = gui;

        for (int i = 0; i < pageClaims.size(); i++) {
            Claim c = pageClaims.get(i);
            String itemName = plugin.getConfigManager().getMessageRaw("gui-item-claim-name")
                    .replace("{name}", c.getName());

            List<String> lore = plugin.getConfigManager().getMessageList("gui-item-claim-lore").stream()
                    .map(s -> s
                            .replace("{chunks}", formatChunks(c.getArea()))
                            .replace("{total_used}", totalUsed)
                            .replace("{max_chunks}", maxLimitStr)
                            .replace("{subs}", String.valueOf(c.getSubClaims().size())))
                    .collect(Collectors.toList());

            gui.setItem(i, createItem(Material.GRASS_BLOCK, itemName, lore));
        }

        setupNavigation(gui, page, maxPage, false);
        player.openInventory(gui);
    }

    /**
     * Menu dei sottoclaim di un territorio (Dirt).
     */
    public void openSubClaimsMenu(Player player, Claim parent, int page) {
        List<Claim> subs = parent.getSubClaims();
        int maxPage = maxPage(subs.size());
        page = Math.max(0, Math.min(page, maxPage));
        List<Claim> pageSubs = pageOf(subs, page);

        String rawTitle = plugin.getConfigManager().getMessageRaw("gui-sub-title").replace("{parent}", parent.getName());
        ClaimMenu menu = new ClaimMenu(parent, page, pageSubs);
        Inventory gui = Bukkit.createInventory(menu, SIZE, rawTitle.isEmpty() ? "Sottoclaim" : rawTitle);
        menu.inventory = gui;

        for (int i = 0; i < pageSubs.size(); i++) {
            Claim sub = pageSubs.get(i);
            String itemName = plugin.getConfigManager().getMessageRaw("gui-item-sub-name")
                    .replace("{name}", sub.getName());

            List<String> lore = plugin.getConfigManager().getMessageList("gui-item-sub-lore").stream()
                    .map(s -> s
                            .replace("{chunks}", formatChunks(sub.getArea()))
                            .replace("{x}", String.valueOf(sub.getMinX()))
                            .replace("{z}", String.valueOf(sub.getMinZ())))
                    .collect(Collectors.toList());

            gui.setItem(i, createItem(Material.DIRT, itemName, lore));
        }

        setupNavigation(gui, page, maxPage, true);
        player.openInventory(gui);
    }

    /**
     * Riga di navigazione (slot 9-17): le frecce compaiono solo se esiste un'altra pagina.
     */
    private void setupNavigation(Inventory gui, int page, int maxPage, boolean isSubMenu) {
        if (page > 0) {
            gui.setItem(SLOT_PREV, createItem(Material.ARROW, plugin.getConfigManager().getMessageRaw("gui-nav-prev"), null));
        }

        if (isSubMenu) {
            gui.setItem(SLOT_CENTER, createItem(Material.DARK_OAK_DOOR, plugin.getConfigManager().getMessageRaw("gui-nav-back"), null));
        } else {
            gui.setItem(SLOT_CENTER, createItem(Material.BARRIER, plugin.getConfigManager().getMessageRaw("gui-nav-close"), null));
        }

        if (page < maxPage) {
            gui.setItem(SLOT_NEXT, createItem(Material.ARROW, plugin.getConfigManager().getMessageRaw("gui-nav-next"), null));
        }
    }

    // =====================================================================
    // CLICK
    // =====================================================================

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof ClaimMenu menu)) return;

        // Nessun oggetto può entrare o uscire dal menu (anche con shift-click dall'inventario)
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player)) return;
        if (event.getClickedInventory() != event.getView().getTopInventory()) return;

        int slot = event.getSlot();

        if (slot < ITEMS_PER_PAGE) {
            if (slot >= menu.shown.size()) return;
            Claim clicked = menu.shown.get(slot);

            if (menu.parent == null) {
                plugin.playSound(player, Sound.UI_BUTTON_CLICK);
                openSubClaimsMenu(player, clicked, 0);
            } else {
                // Click su un sottoclaim: ne mostra i confini
                player.closeInventory();
                plugin.viewClaim(player, clicked);
            }
            return;
        }

        ItemStack item = event.getCurrentItem();
        if (item == null || item.getType() == Material.AIR) return;

        switch (slot) {
            case SLOT_PREV -> changePage(player, menu, menu.page - 1);
            case SLOT_NEXT -> changePage(player, menu, menu.page + 1);
            case SLOT_CENTER -> {
                if (menu.parent == null) {
                    player.closeInventory();
                } else {
                    plugin.playSound(player, Sound.UI_BUTTON_CLICK);
                    openClaimsMenu(player);
                }
            }
            default -> { }
        }
    }

    /** Il trascinamento di oggetti dentro il menu farebbe sparire gli oggetti. */
    @EventHandler
    public void onInventoryDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof ClaimMenu) {
            event.setCancelled(true);
        }
    }

    private void changePage(Player player, ClaimMenu menu, int newPage) {
        plugin.playSound(player, Sound.UI_BUTTON_CLICK);
        if (menu.parent == null) {
            openClaimsMenu(player, newPage);
        } else {
            openSubClaimsMenu(player, menu.parent, newPage);
        }
    }

    // =====================================================================
    // UTILITY
    // =====================================================================

    private int maxPage(int totalItems) {
        return Math.max(0, (totalItems - 1) / ITEMS_PER_PAGE);
    }

    private List<Claim> pageOf(List<Claim> all, int page) {
        int from = page * ITEMS_PER_PAGE;
        int to = Math.min(from + ITEMS_PER_PAGE, all.size());
        return from >= to ? new ArrayList<>() : new ArrayList<>(all.subList(from, to));
    }

    /**
     * Chunk occupati da un'area in blocchi (256 blocchi = 1 chunk), es. "4" oppure "1.5".
     * Stesso calcolo del limite, così i numeri mostrati tornano sempre.
     */
    private String formatChunks(int area) {
        if (area % 256 == 0) return String.valueOf(area / 256);
        return String.format(Locale.ROOT, "%.1f", area / 256.0);
    }

    @SuppressWarnings("deprecation")
    private ItemStack createItem(Material mat, String name, List<String> lore) {
        ItemStack item = new ItemStack(mat);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(ChatColor.translateAlternateColorCodes('&', name));
            if (lore != null) meta.setLore(lore);
            item.setItemMeta(meta);
        }
        return item;
    }
}
