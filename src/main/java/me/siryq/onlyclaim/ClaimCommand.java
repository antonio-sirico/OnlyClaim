package me.siryq.onlyclaim;

import org.bukkit.Location;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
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
    private static final int DELETE_CONFIRM_SECONDS = 15;

    /** Eliminazioni in attesa di conferma (territori con sottoclaim). */
    private final Map<UUID, Claim> pendingDeletes = new HashMap<>();
    private final Map<UUID, Long> pendingDeleteTimes = new HashMap<>();

    /** Ridimensionamenti in attesa di conferma (sottoclaim o home che finirebbero fuori). */
    private final Map<UUID, String> pendingResizes = new HashMap<>();
    private final Map<UUID, Long> pendingResizeTimes = new HashMap<>();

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
            case "list" -> openList(player, args);
            case "info" -> showInfo(player, args);
            case "sethome" -> setHome(player);
            case "resize" -> resizeClaim(player, args);
            case "adminclaim" -> createAdminClaim(player, args);
            case "trust" -> trustPlayer(player, args, Claim.TRUST_MEMBER);
            case "guest" -> trustPlayer(player, args, Claim.TRUST_GUEST);
            case "untrust" -> untrustPlayer(player, args);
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
                    "rename", "help", "flag", "rtp", "home", "tp", "list", "info", "sethome", "resize",
                    "trust", "guest", "untrust"));
            if (player.hasPermission("onlyclaim.admin.reload")) subCommands.add("reload");
            if (plugin.getConfigManager().isAdmin(player)) subCommands.add("adminclaim");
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
        if (sub.equals("list")) {
            if (args.length == 2 && admin) return filterTabs(cm.getOwnerNames(player.getUniqueId()), args[1]);
            return new ArrayList<>();
        }

        // /oc trust|guest|untrust <giocatore> [nome]  oppure  <giocatore> <proprietario> <nome> (admin)
        if (List.of("trust", "guest", "untrust").contains(sub)) {
            if (args.length == 2) {
                List<String> online = new ArrayList<>();
                for (Player p : Bukkit.getOnlinePlayers()) if (!p.equals(player)) online.add(p.getName());
                return filterTabs(online, args[1]);
            }
            if (args.length == 3) {
                List<String> options = new ArrayList<>(ownNames);
                if (admin) options.addAll(cm.getOwnerNames(player.getUniqueId()));
                return filterTabs(options, args[2]);
            }
            if (args.length == 4 && admin) {
                UUID owner = cm.findOwnerByName(args[2]);
                if (owner != null) return filterTabs(cm.getClaimNames(owner), args[3]);
            }
            return new ArrayList<>();
        }

        // /oc home <proprietario> <nome>: anche i claim in cui si è fidati
        if ((sub.equals("home") || sub.equals("tp")) && !admin) {
            List<Claim> trustedClaims = cm.getTrustedClaims(player.getUniqueId());
            if (args.length == 2) {
                Set<String> options = new LinkedHashSet<>(ownNames);
                for (Claim c : trustedClaims) {
                    String ownerName = cm.getOwnerName(c.getOwner());
                    if (ownerName != null) options.add(ownerName);
                }
                return filterTabs(new ArrayList<>(options), args[1]);
            }
            if (args.length == 3) {
                UUID owner = cm.findOwnerByName(args[1]);
                List<String> names = new ArrayList<>();
                for (Claim c : trustedClaims) if (c.getOwner().equals(owner)) names.add(c.getName());
                return filterTabs(names, args[2]);
            }
            return new ArrayList<>();
        }

        if (List.of("delete", "remove", "home", "tp", "view", "info", "resize").contains(sub)) {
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
            claim = plugin.getClaimManager().getClaimAtColumn(player.getLocation());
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

        if (plugin.getResizeTarget(player.getUniqueId()) != null) plugin.clearSelection(player.getUniqueId());
        plugin.setPendingName(player.getUniqueId(), customName);
        if (!hasClaimTool(player)) giveClaimTool(player);

        String msg = plugin.getConfigManager().getMessage("pending-name-set")
                .replace("{name}", customName);
        player.sendMessage(msg);
    }

    private void confirmClaim(Player player) {
        // Durante un ridimensionamento /oc confirm applica i nuovi confini
        Claim resizing = plugin.getResizeTarget(player.getUniqueId());
        if (resizing != null) {
            applyResize(player, resizing);
            return;
        }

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
                || plugin.getPendingName(uuid) != null
                || plugin.getResizeTarget(uuid) != null;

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

        if (!checkWorldAllowed(player, selection[0])) return false;
        if (!checkMinSize(player, selection[0], selection[1])) return false;

        // Il nome potrebbe essere stato usato nel frattempo per un altro claim del giocatore
        if (plugin.getClaimManager().exists(player.getUniqueId(), name)) {
            player.sendMessage(plugin.getConfigManager().getMessage("claim-already-exists"));
            plugin.playSound(player, Sound.ENTITY_VILLAGER_NO);
            return false;
        }

        if (!checkMaxClaims(player)) return false;

        int area = calculateArea(selection[0], selection[1]);
        if (!plugin.getClaimManager().fitsLimit(player, area, null)) {
            sendLimitExceeded(player, area, null);
            return false;
        }

        if (isAreaOverlapping(selection[0], selection[1])) {
            player.sendMessage(plugin.getConfigManager().getMessage("area-overlapping"));
            plugin.playSound(player, Sound.ENTITY_VILLAGER_NO);
            return false;
        }

        Claim newClaim = new Claim(player.getUniqueId(), name, selection[0], selection[1], false);
        plugin.getClaimManager().applyDepth(newClaim, selection[0], selection[1], true);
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
            targetClaim = plugin.getClaimManager().getClaimAtColumn(player.getLocation());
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

        // Un territorio con sottoclaim va confermato ripetendo il comando entro DELETE_CONFIRM_SECONDS
        if (!targetClaim.isSubClaim() && !targetClaim.getSubClaims().isEmpty()) {
            UUID uuid = player.getUniqueId();
            Long requestedAt = pendingDeleteTimes.get(uuid);
            boolean confirmed = pendingDeletes.get(uuid) == targetClaim
                    && requestedAt != null
                    && System.currentTimeMillis() - requestedAt <= DELETE_CONFIRM_SECONDS * 1000L;

            if (!confirmed) {
                pendingDeletes.put(uuid, targetClaim);
                pendingDeleteTimes.put(uuid, System.currentTimeMillis());
                player.sendMessage(plugin.getConfigManager().getMessage("delete-confirm")
                        .replace("{name}", targetClaim.getName())
                        .replace("{subs}", String.valueOf(targetClaim.getSubClaims().size()))
                        .replace("{seconds}", String.valueOf(DELETE_CONFIRM_SECONDS)));
                plugin.playSound(player, Sound.BLOCK_NOTE_BLOCK_BASS);
                return;
            }
            pendingDeletes.remove(uuid);
            pendingDeleteTimes.remove(uuid);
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
            claim = plugin.getClaimManager().getClaimAtColumn(player.getLocation());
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

        ClaimManager cm = plugin.getClaimManager();
        boolean admin = plugin.getConfigManager().isAdmin(player);
        Claim claim;
        if (args.length >= 3 && !admin && !args[1].equalsIgnoreCase(player.getName())) {
            // /oc home <proprietario> <nome>: claim di un altro in cui si è fidati (membro o ospite)
            UUID owner = cm.findOwnerByName(args[1]);
            claim = owner == null ? null : cm.findOwnedClaim(owner, args[2]);
            if (claim == null || cm.getEffectiveTrust(claim, player.getUniqueId()) == null) {
                player.sendMessage(plugin.getConfigManager().getMessage("claim-not-found"));
                return;
            }
        } else {
            claim = findClaimFromArgs(player, args);
            if (claim == null) return;
        }

        // Serve il permesso del tipo di claim E bisogna esserne il proprietario, un fidato o admin
        String perm = claim.isSubClaim() ? "onlyclaim.tp.subclaim" : "onlyclaim.tp.claim";
        boolean allowed = claim.getOwner().equals(player.getUniqueId()) || admin
                || cm.getEffectiveTrust(claim, player.getUniqueId()) != null;
        if (!player.hasPermission(perm) || !allowed) {
            player.sendMessage(plugin.getConfigManager().getMessage("no-permission"));
            return;
        }

        // Teletrasporto al centro del claim, nel mondo del claim (non in quello del giocatore)
        org.bukkit.World world = claim.getWorld();
        if (world == null) {
            player.sendMessage(plugin.getConfigManager().getMessage("claim-not-found"));
            return;
        }
        // Home impostata con /oc sethome, altrimenti un punto sicuro vicino al centro
        Location destination = claim.getHome();
        if (destination == null) destination = findSafeHome(claim, world);
        if (destination == null) {
            player.sendMessage(plugin.getConfigManager().getMessage("home-no-safe-spot").replace("{name}", claim.getName()));
            plugin.playSound(player, Sound.ENTITY_VILLAGER_NO);
            return;
        }
        plugin.startHomeTeleport(player, destination, claim.getName());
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
        Claim parentClaim = plugin.getClaimManager().getMainClaimAtColumn(player.getLocation());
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

        if (!parentClaim.containsColumn(selection[0]) || !parentClaim.containsColumn(selection[1])) {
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

        Claim claim = plugin.getClaimManager().getClaimAtColumn(player.getLocation());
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

    // =====================================================================
    // NUOVI COMANDI 1.7.0
    // =====================================================================

    /**
     * /oc list              -> menu dei propri territori
     * /oc list <giocatore>  -> menu dei territori di un altro giocatore (solo admin)
     */
    private void openList(Player player, String[] args) {
        if (!player.hasPermission("onlyclaim.command.list")) {
            player.sendMessage(plugin.getConfigManager().getMessage("no-permission"));
            return;
        }

        if (args.length < 2 || args[1].equalsIgnoreCase(player.getName())) {
            plugin.getGuiManager().openClaimsMenu(player);
            return;
        }

        if (!plugin.getConfigManager().isAdmin(player)) {
            player.sendMessage(plugin.getConfigManager().getMessage("no-permission"));
            return;
        }

        UUID owner = plugin.getClaimManager().findOwnerByName(args[1]);
        if (owner == null) {
            player.sendMessage(plugin.getConfigManager().getMessage("player-no-claims").replace("{player}", args[1]));
            return;
        }
        plugin.getGuiManager().openClaimsMenu(player, owner, 0);
    }

    /**
     * /oc info [nome] - informazioni e flag del claim in cui ci si trova o di un proprio claim
     * (gli admin possono usare /oc info <giocatore> <nome>).
     */
    private void showInfo(Player player, String[] args) {
        Claim claim;
        if (args.length < 2) {
            claim = plugin.getClaimManager().getClaimAtColumn(player.getLocation());
            if (claim == null) {
                player.sendMessage(plugin.getConfigManager().getMessage("not-in-any-claim"));
                return;
            }
        } else {
            claim = findClaimFromArgs(player, args);
            if (claim == null) return;
        }

        ConfigManager cfg = plugin.getConfigManager();
        ClaimManager cm = plugin.getClaimManager();

        String ownerName = cm.getOwnerName(claim.getOwner());
        if (ownerName == null) ownerName = cfg.getMessageRaw("unknown-player");

        String type;
        if (cm.isServerClaim(claim)) {
            type = cfg.getMessageRaw("info-type-server");
        } else if (claim.isSubClaim()) {
            Claim parent = cm.getParent(claim);
            type = cfg.getMessageRaw("info-type-subclaim").replace("{parent}", parent == null ? "?" : parent.getName());
        } else {
            type = cfg.getMessageRaw("info-type-claim");
        }

        String home = cfg.getMessageRaw(claim.getHome() != null ? "info-home-set" : "info-home-center");
        String subs = claim.isSubClaim() ? "-" : String.valueOf(claim.getSubClaims().size());

        // Fidati effettivi (per i sottoclaim anche quelli ereditati dal principale)
        List<String> trustedNames = new ArrayList<>();
        for (Map.Entry<UUID, String> entry : cm.getEffectiveTrusted(claim).entrySet()) {
            String name = Bukkit.getOfflinePlayer(entry.getKey()).getName();
            String levelKey = Claim.TRUST_MEMBER.equals(entry.getValue()) ? "trust-level-member" : "trust-level-guest";
            trustedNames.add(cfg.getMessageRaw("info-trusted-entry")
                    .replace("{player}", name == null ? "?" : name)
                    .replace("{level}", cfg.getMessageRaw(levelKey)));
        }
        String trustedText = trustedNames.isEmpty() ? cfg.getMessageRaw("info-trusted-none") : String.join("§7, ", trustedNames);

        // I sottoclaim seguono il fondo del claim principale
        Claim depthSource = claim.isSubClaim() && cm.getParent(claim) != null ? cm.getParent(claim) : claim;
        String depth = depthSource.getMinY() == null
                ? cfg.getMessageRaw("info-depth-full")
                : cfg.getMessageRaw("info-depth-from").replace("{y}", String.valueOf(depthSource.getMinY()));

        player.sendMessage(cfg.getMessageRaw("info-header").replace("{name}", claim.getName()));
        for (String line : cfg.getMessageList("info-lines")) {
            player.sendMessage(line
                    .replace("{name}", claim.getName())
                    .replace("{owner}", ownerName)
                    .replace("{type}", type)
                    .replace("{world}", claim.getWorldName())
                    .replace("{x1}", String.valueOf(claim.getMinX()))
                    .replace("{z1}", String.valueOf(claim.getMinZ()))
                    .replace("{x2}", String.valueOf(claim.getMaxX()))
                    .replace("{z2}", String.valueOf(claim.getMaxZ()))
                    .replace("{chunks}", ClaimManager.formatChunks(claim.getArea()))
                    .replace("{subs}", subs)
                    .replace("{home}", home)
                    .replace("{depth}", depth)
                    .replace("{trusted}", trustedText));
        }

        for (String flag : Claim.FLAGS) {
            boolean value = claim.getFlag(flag, cfg.getDefaultFlag(flag));
            String valueText = cfg.getMessageRaw(value ? "info-flag-true" : "info-flag-false");
            if (!claim.isFlagSet(flag)) valueText += cfg.getMessageRaw("info-flag-default");
            player.sendMessage(cfg.getMessageRaw("info-flag-line")
                    .replace("{flag}", flag)
                    .replace("{value}", valueText));
        }
    }

    /**
     * /oc sethome - imposta la home del claim (o sottoclaim) in cui ci si trova.
     */
    private void setHome(Player player) {
        Claim claim = plugin.getClaimManager().getClaimAtColumn(player.getLocation());
        if (claim == null) {
            player.sendMessage(plugin.getConfigManager().getMessage("not-in-any-claim"));
            return;
        }
        if (!claim.getOwner().equals(player.getUniqueId()) && !plugin.getConfigManager().isAdmin(player)) {
            player.sendMessage(plugin.getConfigManager().getMessage("no-permission"));
            return;
        }

        claim.setHome(player.getLocation());
        plugin.getClaimManager().saveClaims();
        player.sendMessage(plugin.getConfigManager().getMessage("home-set").replace("{name}", claim.getName()));
        plugin.playSound(player, Sound.ENTITY_EXPERIENCE_ORB_PICKUP);
    }

    /**
     * /oc resize [nome] - ridimensiona o sposta un territorio.
     * 1) /oc resize [nome]: lo strumento viene collegato al claim (il bordo del limite conta i suoi chunk come liberi);
     * 2) si selezionano i due nuovi angoli;
     * 3) /oc resize (o /oc confirm) applica i nuovi confini.
     * Senza nome: il claim in modifica, altrimenti il proprio claim/sottoclaim in cui ci si trova.
     * Admin: /oc resize <giocatore> <nome>.
     */
    private void resizeClaim(Player player, String[] args) {
        ClaimManager cm = plugin.getClaimManager();
        UUID uuid = player.getUniqueId();
        Claim current = plugin.getResizeTarget(uuid);

        Claim claim;
        if (args.length < 2 && current != null) {
            claim = current;
        } else if (args.length < 2) {
            claim = cm.getClaimAtColumn(player.getLocation());
            if (claim == null) {
                player.sendMessage(plugin.getConfigManager().getMessage("not-in-any-claim"));
                return;
            }
            // Senza nome solo i propri claim (come /oc delete)
            if (!claim.getOwner().equals(uuid)) {
                player.sendMessage(plugin.getConfigManager().getMessage("no-permission"));
                return;
            }
        } else {
            claim = findClaimFromArgs(player, args);
            if (claim == null) return;
            if (!claim.getOwner().equals(uuid) && !plugin.getConfigManager().isAdmin(player)) {
                player.sendMessage(plugin.getConfigManager().getMessage("no-permission"));
                return;
            }
        }

        Location[] selection = plugin.getSelection(uuid);
        boolean selectionReady = claim == current
                && selection != null && selection[0] != null && selection[1] != null;

        if (!selectionReady) {
            // Inizio del ridimensionamento: selezione nuova, strumento collegato al claim
            plugin.clearSelection(uuid);
            plugin.clearPendingName(uuid);
            plugin.setResizeTarget(uuid, claim);
            if (!hasClaimTool(player)) giveClaimTool(player);
            player.sendMessage(plugin.getConfigManager().getMessage("resize-started").replace("{name}", claim.getName()));
            plugin.playSound(player, Sound.UI_BUTTON_CLICK);
            return;
        }

        applyResize(player, claim);
    }

    /**
     * Applica la selezione come nuovi confini del claim in modifica.
     * Se dei sottoclaim o la home finiscono fuori, chiede conferma (ripetere il comando entro
     * DELETE_CONFIRM_SECONDS): i sottoclaim esterni vengono eliminati e la home torna al centro.
     */
    private void applyResize(Player player, Claim claim) {
        ClaimManager cm = plugin.getClaimManager();
        UUID uuid = player.getUniqueId();

        Location[] selection = plugin.getSelection(uuid);
        if (selection == null || selection[0] == null || selection[1] == null) {
            player.sendMessage(plugin.getConfigManager().getMessage("select-points-first"));
            plugin.playSound(player, Sound.ENTITY_VILLAGER_NO);
            return;
        }
        if (!isSameWorld(selection[0], selection[1])) {
            player.sendMessage(plugin.getConfigManager().getMessage("selection-different-worlds"));
            return;
        }
        if (!selection[0].getWorld().getName().equals(claim.getWorldName())) {
            player.sendMessage(plugin.getConfigManager().getMessage("resize-wrong-world"));
            return;
        }

        int minX = Math.min(selection[0].getBlockX(), selection[1].getBlockX());
        int minZ = Math.min(selection[0].getBlockZ(), selection[1].getBlockZ());
        int maxX = Math.max(selection[0].getBlockX(), selection[1].getBlockX());
        int maxZ = Math.max(selection[0].getBlockZ(), selection[1].getBlockZ());
        int newArea = calculateArea(selection[0], selection[1]);

        List<Claim> lostSubs = new ArrayList<>();
        if (claim.isSubClaim()) {
            Claim parent = cm.getParent(claim);
            if (parent == null || minX < parent.getMinX() || maxX > parent.getMaxX() || minZ < parent.getMinZ() || maxZ > parent.getMaxZ()) {
                player.sendMessage(plugin.getConfigManager().getMessage("subclaim-out-of-bounds"));
                return;
            }
            for (Claim sibling : parent.getSubClaims()) {
                if (sibling != claim && sibling.intersects(claim.getWorldName(), minX, minZ, maxX, maxZ)) {
                    player.sendMessage(plugin.getConfigManager().getMessage("area-overlapping"));
                    return;
                }
            }
        } else {
            if (!checkMinSize(player, selection[0], selection[1])) return;

            if (cm.isOverlapping(claim.getWorldName(), minX, minZ, maxX, maxZ, claim)) {
                player.sendMessage(plugin.getConfigManager().getMessage("area-overlapping"));
                plugin.playSound(player, Sound.ENTITY_VILLAGER_NO);
                return;
            }
            // Stesso limite del bordo visivo: i chunk del claim in modifica contano come liberi
            if (!cm.fitsLimit(player, newArea, claim)) {
                sendLimitExceeded(player, newArea, claim);
                return;
            }
            for (Claim sub : claim.getSubClaims()) {
                if (!Claim.fitsInside(sub, minX, minZ, maxX, maxZ)) lostSubs.add(sub);
            }
        }
        boolean homeLost = claim.isHomeOutside(minX, minZ, maxX, maxZ);

        // Cosa si perde: conferma ripetendo il comando con la stessa selezione
        if (!lostSubs.isEmpty() || homeLost) {
            String key = System.identityHashCode(claim) + ":" + minX + ":" + minZ + ":" + maxX + ":" + maxZ;
            Long requestedAt = pendingResizeTimes.get(uuid);
            boolean confirmed = key.equals(pendingResizes.get(uuid))
                    && requestedAt != null
                    && System.currentTimeMillis() - requestedAt <= DELETE_CONFIRM_SECONDS * 1000L;

            if (!confirmed) {
                pendingResizes.put(uuid, key);
                pendingResizeTimes.put(uuid, System.currentTimeMillis());

                ConfigManager cfg = plugin.getConfigManager();
                player.sendMessage(cfg.getMessage("resize-confirm-header").replace("{name}", claim.getName()));
                if (!lostSubs.isEmpty()) {
                    List<String> names = new ArrayList<>();
                    for (Claim sub : lostSubs) names.add(sub.getName());
                    player.sendMessage(cfg.getMessageRaw("resize-lose-subclaims").replace("{subs}", String.join(", ", names)));
                }
                if (homeLost) player.sendMessage(cfg.getMessageRaw("resize-lose-home"));
                player.sendMessage(cfg.getMessageRaw("resize-confirm-repeat")
                        .replace("{seconds}", String.valueOf(DELETE_CONFIRM_SECONDS)));
                plugin.playSound(player, Sound.BLOCK_NOTE_BLOCK_BASS);
                return;
            }
        }
        pendingResizes.remove(uuid);
        pendingResizeTimes.remove(uuid);

        claim.getSubClaims().removeAll(lostSubs);
        claim.setBounds(selection[0], selection[1]); // la home fuori dai confini viene tolta: si torna al centro
        cm.applyDepth(claim, selection[0], selection[1], false);
        cm.saveClaims();

        player.sendMessage(plugin.getConfigManager().getMessage("claim-resized")
                .replace("{name}", claim.getName())
                .replace("{chunks}", ClaimManager.formatChunks(newArea)));
        plugin.playSound(player, Sound.ENTITY_EXPERIENCE_ORB_PICKUP);
        removeClaimTool(player);
        plugin.clearSelection(uuid);
    }

    /**
     * /oc adminclaim <nome> - zona protetta del server (es. spawn): non conta nei limiti di nessuno.
     */
    @SuppressWarnings("deprecation")
    private void createAdminClaim(Player player, String[] args) {
        if (!plugin.getConfigManager().isAdmin(player)) {
            player.sendMessage(plugin.getConfigManager().getMessage("no-permission"));
            return;
        }
        if (args.length < 2) {
            player.sendMessage(plugin.getConfigManager().getMessage("adminclaim-usage"));
            return;
        }

        Location[] selection = plugin.getSelection(player.getUniqueId());
        if (selection == null || selection[0] == null || selection[1] == null) {
            player.sendMessage(plugin.getConfigManager().getMessage("select-points-first"));
            return;
        }
        if (!isSameWorld(selection[0], selection[1])) {
            player.sendMessage(plugin.getConfigManager().getMessage("selection-different-worlds"));
            return;
        }

        String name = args[1];
        if (plugin.getClaimManager().exists(ClaimManager.SERVER_UUID, name)) {
            player.sendMessage(plugin.getConfigManager().getMessage("claim-already-exists"));
            return;
        }
        if (isAreaOverlapping(selection[0], selection[1])) {
            player.sendMessage(plugin.getConfigManager().getMessage("area-overlapping"));
            plugin.playSound(player, Sound.ENTITY_VILLAGER_NO);
            return;
        }

        plugin.getClaimManager().addClaim(new Claim(ClaimManager.SERVER_UUID, name, selection[0], selection[1], false));
        player.sendTitle(plugin.getConfigManager().getMessageRaw("claim-created"), "§f" + name, 10, 40, 10);
        plugin.playSound(player, Sound.ENTITY_EXPERIENCE_ORB_PICKUP);
        removeClaimTool(player);
        plugin.clearSelection(player.getUniqueId());
    }

    // =====================================================================
    // TRUST
    // =====================================================================

    /**
     * /oc trust|guest <giocatore> [nome] - dà accesso al claim indicato o a quello in cui ci si trova.
     * Admin: /oc trust <giocatore> <proprietario> <nome>.
     */
    private void trustPlayer(Player player, String[] args, String level) {
        if (args.length < 2) {
            player.sendMessage(plugin.getConfigManager().getMessage("trust-usage"));
            return;
        }
        Claim claim = findTrustClaim(player, args);
        if (claim == null) return;

        OfflinePlayer target = findKnownPlayer(args[1]);
        if (target == null) {
            player.sendMessage(plugin.getConfigManager().getMessage("player-never-joined").replace("{player}", args[1]));
            return;
        }
        if (target.getUniqueId().equals(claim.getOwner())) {
            player.sendMessage(plugin.getConfigManager().getMessage("trust-owner"));
            return;
        }

        claim.setTrust(target.getUniqueId(), level);
        plugin.getClaimManager().saveClaims();

        String levelKey = Claim.TRUST_MEMBER.equals(level) ? "trust-level-member" : "trust-level-guest";
        player.sendMessage(plugin.getConfigManager().getMessage("trust-added")
                .replace("{player}", target.getName() == null ? args[1] : target.getName())
                .replace("{level}", plugin.getConfigManager().getMessageRaw(levelKey))
                .replace("{name}", claim.getName()));
        plugin.playSound(player, Sound.ENTITY_EXPERIENCE_ORB_PICKUP);
    }

    /** /oc untrust <giocatore> [nome] - toglie l'accesso (in un sottoclaim solo lì). */
    private void untrustPlayer(Player player, String[] args) {
        if (args.length < 2) {
            player.sendMessage(plugin.getConfigManager().getMessage("untrust-usage"));
            return;
        }
        Claim claim = findTrustClaim(player, args);
        if (claim == null) return;

        OfflinePlayer target = findKnownPlayer(args[1]);
        if (target == null || !plugin.getClaimManager().untrust(claim, target.getUniqueId())) {
            player.sendMessage(plugin.getConfigManager().getMessage("trust-not-found")
                    .replace("{player}", args[1])
                    .replace("{name}", claim.getName()));
            return;
        }

        player.sendMessage(plugin.getConfigManager().getMessage("trust-removed")
                .replace("{player}", target.getName() == null ? args[1] : target.getName())
                .replace("{name}", claim.getName()));
        plugin.playSound(player, Sound.BLOCK_NOTE_BLOCK_BASS);
    }

    /**
     * Claim su cui gestire i fidati: quello in cui ci si trova (args = [cmd, giocatore]),
     * un proprio claim ([cmd, giocatore, nome]) o di un altro, solo admin ([cmd, giocatore, proprietario, nome]).
     * Solo il proprietario (o un admin) può gestire i fidati.
     */
    private Claim findTrustClaim(Player player, String[] args) {
        Claim claim;
        if (args.length < 3) {
            claim = plugin.getClaimManager().getClaimAtColumn(player.getLocation());
            if (claim == null) {
                player.sendMessage(plugin.getConfigManager().getMessage("not-in-any-claim"));
                return null;
            }
        } else {
            // Stesso schema degli altri comandi, saltando il nome del giocatore da fidare
            String[] shifted = new String[args.length - 1];
            shifted[0] = args[0];
            System.arraycopy(args, 2, shifted, 1, args.length - 2);
            claim = findClaimFromArgs(player, shifted);
            if (claim == null) return null;
        }

        if (!claim.getOwner().equals(player.getUniqueId()) && !plugin.getConfigManager().isAdmin(player)) {
            player.sendMessage(plugin.getConfigManager().getMessage("no-permission"));
            return null;
        }
        return claim;
    }

    /** Giocatore online o già entrato nel server almeno una volta (null altrimenti). */
    private OfflinePlayer findKnownPlayer(String name) {
        Player online = Bukkit.getPlayerExact(name);
        if (online != null) return online;
        return Bukkit.getOfflinePlayerIfCached(name);
    }

    /** Mondi in cui i claim sono disattivati (disabled-worlds); gli admin non hanno questo limite. */
    private boolean checkWorldAllowed(Player player, Location loc) {
        if (plugin.getConfigManager().isAdmin(player)) return true;
        String world = loc.getWorld().getName();
        for (String disabled : plugin.getConfig().getStringList("disabled-worlds")) {
            if (disabled.equalsIgnoreCase(world)) {
                player.sendMessage(plugin.getConfigManager().getMessage("world-disabled"));
                plugin.playSound(player, Sound.ENTITY_VILLAGER_NO);
                return false;
            }
        }
        return true;
    }

    /** Lato minimo dei territori (min-claim-size). */
    private boolean checkMinSize(Player player, Location p1, Location p2) {
        int min = plugin.getConfig().getInt("min-claim-size", 5);
        if (min <= 1) return true;

        int width = Math.abs(p1.getBlockX() - p2.getBlockX()) + 1;
        int length = Math.abs(p1.getBlockZ() - p2.getBlockZ()) + 1;
        if (width >= min && length >= min) return true;

        player.sendMessage(plugin.getConfigManager().getMessage("claim-too-small").replace("{min}", String.valueOf(min)));
        plugin.playSound(player, Sound.ENTITY_VILLAGER_NO);
        return false;
    }

    /**
     * Titolo "area troppo vasta" con chunk richiesti e disponibili.
     *
     * @param editing claim che si sta ridimensionando (null per un claim nuovo)
     */
    @SuppressWarnings("deprecation")
    private void sendLimitExceeded(Player player, int requestedArea, Claim editing) {
        int available = plugin.getClaimManager().getAvailableArea(player, editing);

        String title = plugin.getConfigManager().getMessageRaw("limit-exceeded");
        String sub = plugin.getConfigManager().getMessageRaw("limit-exceeded-chunks")
                .replace("{needed}", ClaimManager.formatChunks(requestedArea))
                .replace("{available}", ClaimManager.formatChunks(available));

        player.sendTitle(title, sub, 10, 70, 20);
        plugin.playSound(player, Sound.ENTITY_VILLAGER_NO);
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
                "help-cancel", "help-delete", "help-subclaim", "help-view", "help-rename", "help-flag", "help-list", "help-home", "help-rtp",
                "help-info", "help-sethome", "help-resize", "help-trust", "help-guest", "help-untrust"));
        if (player.hasPermission("onlyclaim.admin.reload")) keys.add("help-reload");
        if (plugin.getConfigManager().isAdmin(player)) keys.add("help-adminclaim");

        for (String key : keys) {
            player.sendMessage(plugin.getConfigManager().getMessageRaw(key));
        }
        plugin.playSound(player, Sound.BLOCK_CHEST_OPEN);
    }
}