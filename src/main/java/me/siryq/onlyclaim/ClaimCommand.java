package me.siryq.onlyclaim;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.stream.Collectors;

public class ClaimCommand implements CommandExecutor, TabCompleter {

    private static final int MAX_HOME_CHECKS = 300;

    private final OnlyClaim plugin;

    public ClaimCommand(OnlyClaim plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String[] args) {
        // Il comando reload è l'unico accessibile anche da console
        if (args.length > 0 && args[0].equalsIgnoreCase("reload")) {
            reloadPlugin(sender);
            return true;
        }

        // Controllo per tutti gli altri comandi (solo Player)
        if (!(sender instanceof Player player)) {
            sender.sendMessage(plugin.getConfigManager().getMessageRaw("only-players"));
            return true;
        }

        if (args.length == 0) {
            giveClaimTool(player);
            return true;
        }

        switch (args[0].toLowerCase()) {
            case "create" -> createNamedClaim(player, args);
            case "confirm" -> confirmClaim(player);
            case "cancel" -> cancelClaim(player);
            case "delete", "remove" -> deleteClaimByName(player, args);
            case "subclaim" -> confirmSubClaim(player, args);
            case "view" -> viewClaim(player, args);
            case "rename" -> renameClaim(player, args);
            case "help" -> sendHelp(player);
            case "flag" -> setClaimFlag(player, args);
            case "rtp" -> plugin.getRtpManager().teleportRandomly(player);
            case "home", "tp" -> teleportToClaim(player, args);
            case "list" -> {
                if (!player.hasPermission("onlyclaim.command.list")) {
                    player.sendMessage(plugin.getConfigManager().getMessage("no-permission"));
                } else {
                    plugin.getGuiManager().openClaimsMenu(player);
                }
            }
            default -> {
                // Comando sconosciuto: si mostra l'help invece di dare un altro tool
                player.sendMessage(plugin.getConfigManager().getMessage("unknown-command"));
                sendHelp(player);
            }
        }

        return true;
    }

    private void reloadPlugin(CommandSender sender) {
        if (!sender.hasPermission("onlyclaim.admin.reload")) {
            sender.sendMessage(plugin.getConfigManager().getMessage("no-permission"));
            return;
        }

        // Ricarica la config principale di Bukkit
        plugin.reloadConfig();

        // Ricarica i file gestiti dal tuo ConfigManager (config e lang)
        plugin.getConfigManager().reloadAll();
        plugin.startAutosave();

        sender.sendMessage(plugin.getConfigManager().getMessage("plugin-reloaded"));

        if (sender instanceof Player p) {
            plugin.playSound(p, Sound.BLOCK_NOTE_BLOCK_PLING);
        }
    }

    @Override
    public @Nullable List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, @NotNull String[] args) {
        if (!(sender instanceof Player player)) return null;

        if (args.length == 1) {
            List<String> subCommands = new ArrayList<>(List.of("create", "confirm", "cancel", "delete", "remove", "subclaim", "view",
                    "rename", "help", "flag", "rtp", "home", "tp", "list"));
            if (player.hasPermission("onlyclaim.admin.reload")) subCommands.add("reload");
            return filterTabs(subCommands, args[0]);
        }

        String sub = args[0].toLowerCase();

        ClaimManager cm = plugin.getClaimManager();
        boolean admin = plugin.getConfigManager().isAdmin(player);
        List<String> ownNames = cm.getClaimNames(player.getUniqueId());
        List<String> bool = List.of("true", "false");

        // /oc flag <flag> <valore>                        (claim in cui ti trovi)
        // /oc flag <nome> <flag> <valore>                 (tuo claim)
        // /oc flag <giocatore> <nome> <flag> <valore>     (claim di un altro, solo admin)
        if (sub.equals("flag")) {
            if (args.length == 2) {
                List<String> options = new ArrayList<>(Claim.FLAGS);
                options.addAll(ownNames);
                if (admin) options.addAll(cm.getOwnerNames(player.getUniqueId()));
                return filterTabs(options, args[1]);
            }
            String first = args[1];
            boolean flagFirst = Claim.FLAGS.contains(first.toLowerCase());
            boolean ownClaim = !flagFirst && containsIgnoreCase(ownNames, first);
            UUID otherOwner = (!flagFirst && !ownClaim && admin) ? cm.findOwnerByName(first) : null;

            if (args.length == 3) {
                if (flagFirst) return filterTabs(bool, args[2]);
                if (ownClaim) return filterTabs(Claim.FLAGS, args[2]);
                if (otherOwner != null) return filterTabs(cm.getClaimNames(otherOwner), args[2]);
            }
            if (args.length == 4) {
                if (ownClaim) return filterTabs(bool, args[3]);
                if (otherOwner != null) return filterTabs(Claim.FLAGS, args[3]);
            }
            if (args.length == 5 && otherOwner != null) {
                return filterTabs(bool, args[4]);
            }
            return new ArrayList<>();
        }

        // /oc <comando> <nome>  oppure  /oc <comando> <giocatore> <nome> (solo admin)
        if (List.of("delete", "remove", "home", "tp", "view").contains(sub)) {
            if (args.length == 2) {
                List<String> options = new ArrayList<>(ownNames);
                if (admin) options.addAll(cm.getOwnerNames(player.getUniqueId()));
                return filterTabs(options, args[1]);
            }
            if (args.length == 3 && admin) {
                UUID owner = cm.findOwnerByName(args[1]);
                if (owner != null) return filterTabs(cm.getClaimNames(owner), args[2]);
            }
        }

        return new ArrayList<>();
    }

    /**
     * /oc <comando> <nome>              -> proprio claim
     * /oc <comando> <giocatore> <nome>  -> claim di un altro giocatore (solo admin)
     */
    private Claim findClaimFromArgs(Player player, String[] args) {
        return args.length >= 3
                ? findClaim(player, args[1], args[2])
                : findClaim(player, null, args[1]);
    }

    private boolean containsIgnoreCase(List<String> list, String value) {
        return list.stream().anyMatch(s -> s.equalsIgnoreCase(value));
    }

    /**
     * Trova un claim per nome.
     * - ownerName null (o il proprio nome): SOLO tra i claim del giocatore, anche se è admin.
     * - ownerName di un altro giocatore: claim di quel giocatore (solo admin).
     * Invia già il messaggio d'errore e restituisce null se non trovato o non permesso.
     */
    private Claim findClaim(Player player, String ownerName, String claimName) {
        ClaimManager cm = plugin.getClaimManager();
        UUID owner;

        if (ownerName == null || ownerName.equalsIgnoreCase(player.getName())) {
            owner = player.getUniqueId();
        } else {
            if (!plugin.getConfigManager().isAdmin(player)) {
                player.sendMessage(plugin.getConfigManager().getMessage("no-permission"));
                return null;
            }
            owner = cm.findOwnerByName(ownerName);
        }

        Claim claim = owner == null ? null : cm.findOwnedClaim(owner, claimName);
        if (claim == null) {
            player.sendMessage(plugin.getConfigManager().getMessage("claim-not-found"));
        }
        return claim;
    }

    private List<String> filterTabs(List<String> list, String input) {
        return list.stream()
                .filter(s -> s.toLowerCase().startsWith(input.toLowerCase()))
                .collect(Collectors.toList());
    }

    /**
     * /oc flag <flag> <true|false>                     -> claim/sottoclaim in cui si trova il giocatore
     * /oc flag <nome> <flag> <true|false>              -> proprio claim/sottoclaim
     * /oc flag <giocatore> <nome> <flag> <true|false>  -> claim di un altro giocatore (solo admin)
     */
    private void setClaimFlag(Player player, String[] args) {
        Claim claim;
        String flagArg;
        String valueArg;

        if (args.length == 3) {
            claim = plugin.getClaimManager().getClaimAt(player.getLocation());
            if (claim == null) {
                player.sendMessage(plugin.getConfigManager().getMessage("not-in-any-claim"));
                return;
            }
            flagArg = args[1];
            valueArg = args[2];
        } else if (args.length == 4) {
            claim = findClaim(player, null, args[1]);
            if (claim == null) return;
            flagArg = args[2];
            valueArg = args[3];
        } else if (args.length >= 5) {
            claim = findClaim(player, args[1], args[2]);
            if (claim == null) return;
            flagArg = args[3];
            valueArg = args[4];
        } else {
            player.sendMessage(plugin.getConfigManager().getMessage("flag-usage"));
            return;
        }

        if (!claim.getOwner().equals(player.getUniqueId()) && !plugin.getConfigManager().isAdmin(player)) {
            player.sendMessage(plugin.getConfigManager().getMessage("no-permission"));
            return;
        }

        String flag = flagArg.toLowerCase();
        if (!Claim.FLAGS.contains(flag)) {
            player.sendMessage(plugin.getConfigManager().getMessage("flag-invalid")
                    .replace("{flags}", String.join(", ", Claim.FLAGS)));
            return;
        }

        if (!valueArg.equalsIgnoreCase("true") && !valueArg.equalsIgnoreCase("false")) {
            player.sendMessage(plugin.getConfigManager().getMessage("flag-usage"));
            return;
        }
        boolean value = Boolean.parseBoolean(valueArg);

        claim.setFlag(flag, value);
        plugin.getClaimManager().saveClaims();

        String msg = plugin.getConfigManager().getMessage("flag-updated")
                .replace("{flag}", flag)
                .replace("{value}", String.valueOf(value))
                .replace("{name}", claim.getName());
        player.sendMessage(msg);
        plugin.playSound(player, Sound.BLOCK_NOTE_BLOCK_CHIME);
    }

    private void createNamedClaim(Player player, String[] args) {
        if (args.length < 2) {
            player.sendMessage(plugin.getConfigManager().getMessage("create-usage"));
            return;
        }
        String customName = args[1];
        if (plugin.getClaimManager().exists(player.getUniqueId(), customName)) {
            player.sendMessage(plugin.getConfigManager().getMessage("claim-already-exists"));
            return;
        }

        if (!checkMaxClaims(player)) return;

        plugin.setPendingName(player.getUniqueId(), customName);
        if (!hasClaimTool(player)) giveClaimTool(player);

        String msg = plugin.getConfigManager().getMessage("pending-name-set")
                .replace("{name}", customName);
        player.sendMessage(msg);
    }

    private void confirmClaim(Player player) {
        String finalName = plugin.getPendingName(player.getUniqueId());

        if (finalName == null) {
            String format = plugin.getConfigManager().getMessageRaw("default-claim-name-format");
            finalName = plugin.getClaimManager().generateUniqueName(player.getUniqueId(), format.replace("{player}", player.getName()));
        }

        // Il nome scelto con /oc create resta valido se la creazione fallisce (es. area sovrapposta)
        if (processClaimCreation(player, finalName)) {
            plugin.clearPendingName(player.getUniqueId());
        }
    }

    /**
     * /oc cancel - annulla la creazione in corso: toglie lo strumento, la selezione,
     * le particelle e il nome impostato con /oc create.
     */
    private void cancelClaim(Player player) {
        UUID uuid = player.getUniqueId();
        boolean hadSomething = hasClaimTool(player)
                || plugin.getSelection(uuid) != null
                || plugin.getPendingName(uuid) != null;

        if (!hadSomething) {
            player.sendMessage(plugin.getConfigManager().getMessage("nothing-to-cancel"));
            return;
        }

        removeClaimTool(player);
        plugin.clearSelection(uuid);
        plugin.clearPendingName(uuid);

        player.sendMessage(plugin.getConfigManager().getMessage("claim-cancelled"));
        plugin.playSound(player, Sound.BLOCK_NOTE_BLOCK_BASS);
    }

    /**
     * @return true se il claim è stato creato
     */
    @SuppressWarnings("deprecation")
    private boolean processClaimCreation(Player player, String name) {
        Location[] selection = plugin.getSelection(player.getUniqueId());
        if (selection == null || selection[0] == null || selection[1] == null) {
            player.sendMessage(plugin.getConfigManager().getMessage("select-points-first"));
            plugin.playSound(player, Sound.ENTITY_VILLAGER_NO);
            return false;
        }

        if (!isSameWorld(selection[0], selection[1])) {
            player.sendMessage(plugin.getConfigManager().getMessage("selection-different-worlds"));
            plugin.playSound(player, Sound.ENTITY_VILLAGER_NO);
            return false;
        }

        // Il nome potrebbe essere stato usato nel frattempo per un altro claim del giocatore
        if (plugin.getClaimManager().exists(player.getUniqueId(), name)) {
            player.sendMessage(plugin.getConfigManager().getMessage("claim-already-exists"));
            plugin.playSound(player, Sound.ENTITY_VILLAGER_NO);
            return false;
        }

        if (!checkMaxClaims(player)) return false;

        int area = calculateArea(selection[0], selection[1]);
        if (!plugin.getClaimManager().canClaimMore(player, area)) {
            String maxBlocks = String.valueOf(plugin.getClaimManager().getMaxChunksForPlayer(player) * 256);
            String title = plugin.getConfigManager().getMessageRaw("limit-exceeded");
            String sub = plugin.getConfigManager().getMessageRaw("limit-exceeded-sub").replace("{max}", maxBlocks);

            player.sendTitle(title, sub, 10, 70, 20);
            plugin.playSound(player, Sound.ENTITY_VILLAGER_NO);
            return false;
        }

        if (isAreaOverlapping(selection[0], selection[1])) {
            player.sendMessage(plugin.getConfigManager().getMessage("area-overlapping"));
            plugin.playSound(player, Sound.ENTITY_VILLAGER_NO);
            return false;
        }

        Claim newClaim = new Claim(player.getUniqueId(), name, selection[0], selection[1], false);
        plugin.getClaimManager().addClaim(newClaim);

        player.sendTitle(plugin.getConfigManager().getMessageRaw("claim-created"), "§f" + name, 10, 40, 10);
        plugin.playSound(player, Sound.ENTITY_EXPERIENCE_ORB_PICKUP);
        removeClaimTool(player);
        plugin.clearSelection(player.getUniqueId());
        return true;
    }

    private void deleteClaimByName(Player player, String[] args) {
        Claim targetClaim;

        if (args.length < 2) {
            targetClaim = plugin.getClaimManager().getClaimAt(player.getLocation());
            if (targetClaim == null) {
                player.sendMessage(plugin.getConfigManager().getMessage("delete-usage"));
                return;
            }
            // Senza nome si cancellano solo i propri claim, anche da admin:
            // per quelli altrui serve /oc delete <giocatore> <nome>
            if (!targetClaim.getOwner().equals(player.getUniqueId())) {
                // Solo l'admin può usare la forma con il giocatore: agli altri basta "nessun permesso"
                String key = plugin.getConfigManager().isAdmin(player) ? "delete-not-yours" : "no-permission";
                player.sendMessage(plugin.getConfigManager().getMessage(key));
                return;
            }
        } else {
            targetClaim = findClaimFromArgs(player, args);
            if (targetClaim == null) return;
        }

        if (!targetClaim.getOwner().equals(player.getUniqueId()) && !plugin.getConfigManager().isAdmin(player)) {
            player.sendMessage(plugin.getConfigManager().getMessage("no-permission"));
            return;
        }

        String name = targetClaim.getName();
        plugin.getClaimManager().removeClaim(targetClaim);
        player.sendMessage(plugin.getConfigManager().getMessage("claim-deleted").replace("{name}", name));
        plugin.playSound(player, Sound.ENTITY_BLAZE_HURT);
        plugin.stopVisualizer(player.getUniqueId());
    }

    private void viewClaim(Player player, String[] args) {
        Claim claim;
        if (args.length < 2) {
            claim = plugin.getClaimManager().getClaimAt(player.getLocation());
            if (claim == null) {
                player.sendMessage(plugin.getConfigManager().getMessage("not-in-any-claim"));
                return;
            }
        } else {
            claim = findClaimFromArgs(player, args);
            if (claim == null) return;
        }

        plugin.viewClaim(player, claim);
    }

    private void teleportToClaim(Player player, String[] args) {
        if (args.length < 2) {
            player.sendMessage(plugin.getConfigManager().getMessage("home-usage"));
            return;
        }

        Claim claim = findClaimFromArgs(player, args);
        if (claim == null) return;

        // Serve il permesso del tipo di claim E bisogna esserne il proprietario (o admin)
        String perm = claim.isSubClaim() ? "onlyclaim.tp.subclaim" : "onlyclaim.tp.claim";
        boolean isOwner = claim.getOwner().equals(player.getUniqueId());
        if (!player.hasPermission(perm) || (!isOwner && !plugin.getConfigManager().isAdmin(player))) {
            player.sendMessage(plugin.getConfigManager().getMessage("no-permission"));
            return;
        }

        // Teletrasporto al centro del claim, nel mondo del claim (non in quello del giocatore)
        org.bukkit.World world = claim.getWorld();
        if (world == null) {
            player.sendMessage(plugin.getConfigManager().getMessage("claim-not-found"));
            return;
        }
        Location destination = findSafeHome(claim, world);
        if (destination == null) {
            player.sendMessage(plugin.getConfigManager().getMessage("home-no-safe-spot").replace("{name}", claim.getName()));
            plugin.playSound(player, Sound.ENTITY_VILLAGER_NO);
            return;
        }
        player.teleport(destination);
        player.sendMessage(plugin.getConfigManager().getMessage("teleported-to").replace("{name}", claim.getName()));
        plugin.playSound(player, Sound.ENTITY_ENDERMAN_TELEPORT);
    }

    /**
     * Punto sicuro dentro il claim: prima il centro, poi a spirale verso l'esterno
     * (niente lava/acqua, nel Nether sotto il tetto di bedrock).
     */
    private Location findSafeHome(Claim claim, org.bukkit.World world) {
        int centerX = Math.floorDiv(claim.getMinX() + claim.getMaxX(), 2);
        int centerZ = Math.floorDiv(claim.getMinZ() + claim.getMaxZ(), 2);
        int maxRadius = Math.max(claim.getMaxX() - claim.getMinX(), claim.getMaxZ() - claim.getMinZ()) / 2 + 1;
        int checks = 0;

        for (int radius = 0; radius <= maxRadius; radius++) {
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    // Solo il "bordo" del quadrato di questo raggio (i punti interni sono già stati provati)
                    if (Math.abs(dx) != radius && Math.abs(dz) != radius) continue;
                    int x = centerX + dx;
                    int z = centerZ + dz;
                    if (x < claim.getMinX() || x > claim.getMaxX() || z < claim.getMinZ() || z > claim.getMaxZ()) continue;

                    // Limite ai controlli: nei claim enormi evita di caricare troppi chunk
                    if (++checks > MAX_HOME_CHECKS) return null;
                    Location safe = SafeLocation.findInColumn(world, x, z);
                    if (safe != null) return safe;
                }
            }
        }
        return null;
    }

    @SuppressWarnings("deprecation")
    private void giveClaimTool(Player player) {
        if (!player.hasPermission("onlyclaim.command.tool")) {
            player.sendMessage(plugin.getConfigManager().getMessage("no-permission"));
            return;
        }

        // Un solo tool per giocatore
        if (hasClaimTool(player)) {
            player.sendMessage(plugin.getConfigManager().getMessage("tool-already-owned"));
            return;
        }

        if (!hasHotbarSpace(player)) {
            player.sendMessage(plugin.getConfigManager().getMessage("hotbar-full"));
            return;
        }

        ItemStack tool = plugin.createClaimTool();
        player.getInventory().addItem(tool);
        player.sendMessage(plugin.getConfigManager().getMessage("tool-received"));
        plugin.playSound(player, Sound.ENTITY_ITEM_PICKUP);
    }

    @SuppressWarnings("deprecation")
    /**
     * /oc subclaim [nome] - se il nome manca viene generato dal formato in lingua (es. Casa_SUB, Casa_SUB_1...).
     */
    private void confirmSubClaim(Player player, String[] args) {
        Location[] selection = plugin.getSelection(player.getUniqueId());
        if (selection == null || selection[0] == null || selection[1] == null) {
            player.sendMessage(plugin.getConfigManager().getMessage("select-points-first"));
            return;
        }

        // Sempre il claim principale, anche se il giocatore si trova dentro un sottoclaim
        Claim parentClaim = plugin.getClaimManager().getMainClaimAt(player.getLocation());
        if (parentClaim == null || !parentClaim.getOwner().equals(player.getUniqueId())) {
            player.sendMessage(plugin.getConfigManager().getMessage("not-in-your-claim"));
            return;
        }

        if (!plugin.getClaimManager().canCreateSubClaims(player)) {
            player.sendMessage(plugin.getConfigManager().getMessage("no-subclaim-permission"));
            return;
        }

        int maxSubs = plugin.getClaimManager().getMaxSubClaimsForPlayer(player);
        if (maxSubs != ClaimManager.UNLIMITED && parentClaim.getSubClaims().size() >= maxSubs) {
            player.sendMessage(plugin.getConfigManager().getMessage("max-subclaims-reached"));
            return;
        }

        if (!parentClaim.contains(selection[0]) || !parentClaim.contains(selection[1])) {
            player.sendMessage(plugin.getConfigManager().getMessage("subclaim-out-of-bounds"));
            return;
        }

        String subName;
        if (args.length >= 2) {
            subName = args[1];
            if (plugin.getClaimManager().exists(player.getUniqueId(), subName)) {
                player.sendMessage(plugin.getConfigManager().getMessage("claim-already-exists"));
                return;
            }
        } else {
            subName = plugin.getClaimManager().generateUniqueName(player.getUniqueId(), plugin.getClaimManager().buildSubClaimBaseName(parentClaim));
        }

        Claim subClaim = new Claim(player.getUniqueId(), subName, selection[0], selection[1], true);

        // Un sottoclaim non può sovrapporsi a un altro sottoclaim dello stesso territorio
        for (Claim existing : parentClaim.getSubClaims()) {
            if (existing.intersects(subClaim.getWorldName(), subClaim.getMinX(), subClaim.getMinZ(), subClaim.getMaxX(), subClaim.getMaxZ())) {
                player.sendMessage(plugin.getConfigManager().getMessage("area-overlapping"));
                plugin.playSound(player, Sound.ENTITY_VILLAGER_NO);
                return;
            }
        }

        if (!parentClaim.addSubClaim(subClaim)) {
            player.sendMessage(plugin.getConfigManager().getMessage("not-in-your-claim"));
            return;
        }
        plugin.getClaimManager().saveClaims();

        player.sendTitle(plugin.getConfigManager().getMessageRaw("subclaim-created"), "§f" + subName, 10, 40, 10);
        plugin.playSound(player, Sound.ENTITY_EXPERIENCE_ORB_PICKUP);
        removeClaimTool(player);
        plugin.clearSelection(player.getUniqueId());
    }

    private void renameClaim(Player player, String[] args) {
        if (args.length < 2) {
            player.sendMessage(plugin.getConfigManager().getMessage("rename-usage"));
            return;
        }

        Claim claim = plugin.getClaimManager().getClaimAt(player.getLocation());
        if (claim == null || (!claim.getOwner().equals(player.getUniqueId()) && !plugin.getConfigManager().isAdmin(player))) {
            player.sendMessage(plugin.getConfigManager().getMessage("no-permission"));
            return;
        }

        // Il nuovo nome non deve essere usato da un ALTRO territorio/sottoclaim dello stesso proprietario
        Claim existing = plugin.getClaimManager().findOwnedClaim(claim.getOwner(), args[1]);
        if (existing != null && existing != claim) {
            player.sendMessage(plugin.getConfigManager().getMessage("claim-already-exists"));
            return;
        }

        claim.setName(args[1]);
        plugin.getClaimManager().saveClaims();
        player.sendMessage(plugin.getConfigManager().getMessage("claim-renamed").replace("{name}", args[1]));
        plugin.playSound(player, Sound.ENTITY_EXPERIENCE_ORB_PICKUP);
    }

    /** Rimuove il tool da tutto l'inventario (non solo dalla hotbar). */
    private void removeClaimTool(Player player) {
        ItemStack[] contents = player.getInventory().getContents();
        for (int i = 0; i < contents.length; i++) {
            if (isClaimTool(contents[i])) {
                player.getInventory().setItem(i, null);
            }
        }
    }

    private boolean hasClaimTool(Player player) {
        for (ItemStack item : player.getInventory().getContents()) {
            if (isClaimTool(item)) return true;
        }
        return false;
    }

    private boolean isClaimTool(ItemStack item) {
        return plugin.isClaimTool(item);
    }

    private boolean hasHotbarSpace(Player player) {
        for (int i = 0; i < 9; i++) {
            ItemStack item = player.getInventory().getItem(i);
            if (item == null || item.getType() == Material.AIR) return true;
        }
        return false;
    }

    /**
     * Controlla il limite max-claims dei gruppi e avvisa il giocatore se è stato raggiunto.
     */
    private boolean checkMaxClaims(Player player) {
        if (plugin.getClaimManager().canCreateMoreClaims(player)) return true;

        player.sendMessage(plugin.getConfigManager().getMessage("max-claims-reached")
                .replace("{max}", String.valueOf(plugin.getClaimManager().getMaxClaimsForPlayer(player))));
        plugin.playSound(player, Sound.ENTITY_VILLAGER_NO);
        return false;
    }

    private int calculateArea(Location p1, Location p2) {
        return (Math.abs(p1.getBlockX() - p2.getBlockX()) + 1) * (Math.abs(p1.getBlockZ() - p2.getBlockZ()) + 1);
    }

    /**
     * Controlla l'intersezione reale tra rettangoli (non solo gli angoli),
     * così un claim non può contenere o attraversare un claim esistente.
     */
    private boolean isAreaOverlapping(Location p1, Location p2) {
        return plugin.getClaimManager().isOverlapping(
                p1.getWorld().getName(),
                Math.min(p1.getBlockX(), p2.getBlockX()),
                Math.min(p1.getBlockZ(), p2.getBlockZ()),
                Math.max(p1.getBlockX(), p2.getBlockX()),
                Math.max(p1.getBlockZ(), p2.getBlockZ()));
    }

    private boolean isSameWorld(Location p1, Location p2) {
        return p1.getWorld() != null && p1.getWorld().equals(p2.getWorld());
    }

    private void sendHelp(Player player) {
        List<String> keys = new ArrayList<>(List.of("help-header", "help-tool", "help-create", "help-confirm",
                "help-cancel", "help-delete", "help-subclaim", "help-view", "help-rename", "help-flag", "help-list", "help-home", "help-rtp"));
        if (player.hasPermission("onlyclaim.admin.reload")) keys.add("help-reload");

        for (String key : keys) {
            player.sendMessage(plugin.getConfigManager().getMessageRaw(key));
        }
        plugin.playSound(player, Sound.BLOCK_CHEST_OPEN);
    }
}