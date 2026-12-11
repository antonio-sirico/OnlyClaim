package me.siryq.onlyclaim;

import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

public class OnlyClaim extends JavaPlugin {

    private static OnlyClaim instance;
    private ClaimManager claimManager;
    private ConfigManager configManager;
    private ClaimToolListener claimToolListener;
    private RTPManager rtpManager;
    private GUIManager guiManager;

    private final Map<UUID, Integer> particleTasks = new HashMap<>();
    private final Map<UUID, String> pendingNames = new HashMap<>();
    private final Map<UUID, Claim> viewedClaims = new HashMap<>();
    private final Map<UUID, Integer> pendingHomes = new HashMap<>();
    private int autosaveTaskId = -1;
    private final NamespacedKey claimToolKey = new NamespacedKey(this, "claim_tool");

    /** Claim che il giocatore sta ridimensionando/spostando con lo strumento (/oc resize <nome>). */
    private final Map<UUID, Claim> resizeTargets = new HashMap<>();

    public void setResizeTarget(UUID uuid, Claim claim) { resizeTargets.put(uuid, claim); }
    public void clearResizeTarget(UUID uuid) { resizeTargets.remove(uuid); }

    /** Claim in ridimensionamento, o null (anche se nel frattempo è stato eliminato). */
    public Claim getResizeTarget(UUID uuid) {
        Claim claim = resizeTargets.get(uuid);
        if (claim != null && !claimManager.isRegistered(claim)) {
            resizeTargets.remove(uuid);
            return null;
        }
        return claim;
    }

    public void setPendingName(UUID uuid, String name) { pendingNames.put(uuid, name); }
    public String getPendingName(UUID uuid) { return pendingNames.get(uuid); }
    public void clearPendingName(UUID uuid) { pendingNames.remove(uuid); }

    @Override
    public void onEnable() {
        instance = this;

        // 1. Inizializzazione Configurazione (Sempre per prima)
        this.configManager = new ConfigManager(this);

        // 2. Inizializzazione Manager Dati
        this.claimManager = new ClaimManager(this);
        this.rtpManager = new RTPManager(this);
        this.guiManager = new GUIManager(this);

        // 3. Registrazione Listener
        this.claimToolListener = new ClaimToolListener(this);
        getServer().getPluginManager().registerEvents(this.claimToolListener, this);
        getServer().getPluginManager().registerEvents(new ProtectionListener(this), this);

        // Registro la GUI come listener solo se la classe implementa effettivamente Listener
        getServer().getPluginManager().registerEvents(this.guiManager, this);

        // 4. Registrazione Comandi e TabCompleter
        if (getCommand("onlyclaim") != null) {
            ClaimCommand cmd = new ClaimCommand(this);
            Objects.requireNonNull(getCommand("onlyclaim")).setExecutor(cmd);
            Objects.requireNonNull(getCommand("onlyclaim")).setTabCompleter(cmd);
        }

        // 5. Salvataggio automatico
        startAutosave();

        // Guida visiva durante la selezione (bordo del limite / del claim principale)
        Bukkit.getScheduler().scheduleSyncRepeatingTask(this, new SelectionGuide(this), 20L, SelectionGuide.PERIOD_TICKS);

        // 6. Scadenza dei territori inattivi: controllo dopo 1 minuto dall'avvio e poi ogni 6 ore
        Bukkit.getScheduler().scheduleSyncRepeatingTask(this, () -> {
            int removed = claimManager.removeExpiredClaims(getConfig().getInt("claim-expiration-days", 0));
            if (removed > 0) getLogger().info("Eliminati " + removed + " territori di giocatori inattivi.");
        }, 20L * 60, 20L * 60 * 60 * 6);

        String version = getDescription().getVersion();
        Bukkit.getConsoleSender().sendMessage("");
        Bukkit.getConsoleSender().sendMessage("§b§lOnlyClaim §8» §aPlugin abilitato con successo! §7(v" + version + ")");
        Bukkit.getConsoleSender().sendMessage("§b§lOnlyClaim §8» §fInterfaccia GUI e Visualizer: §aATTIVI");
        Bukkit.getConsoleSender().sendMessage("");
    }

    /**
     * (Ri)avvia il salvataggio automatico ogni 'autosave-interval' minuti (0 = disattivato).
     * Richiamato anche da /oc reload per applicare il nuovo intervallo.
     */
    public void startAutosave() {
        if (autosaveTaskId != -1) {
            Bukkit.getScheduler().cancelTask(autosaveTaskId);
            autosaveTaskId = -1;
        }

        int minutes = getConfig().getInt("autosave-interval", 10);
        if (minutes <= 0) return;

        long ticks = minutes * 60L * 20L;
        autosaveTaskId = Bukkit.getScheduler().scheduleSyncRepeatingTask(this, () -> claimManager.saveClaims(), ticks, ticks);
    }

    @Override
    public void onDisable() {
        // Ferma i task particelle
        for (int taskId : particleTasks.values()) {
            Bukkit.getScheduler().cancelTask(taskId);
        }
        particleTasks.clear();

        // Salvataggio sicuro
        if (claimManager != null) {
            claimManager.saveClaims();
            Bukkit.getConsoleSender().sendMessage("§b§lOnlyClaim §8» §eDati salvati correttamente.");
        }
    }

    // --- SISTEMA DI VISUALIZZAZIONE PARTICELLE ---

    /** Durata massima di /oc view (la selezione con il tool invece resta finché non si crea il claim). */
    private static final int VIEW_DURATION_SECONDS = 60;

    /**
     * Particelle della selezione con il tool: restano attive finché il claim non viene creato
     * o la selezione non viene cancellata.
     */
    public void startVisualizer(Player player, Location p1, Location p2, Color color) {
        startVisualizer(player, p1, p2, color, 0);
    }

    /**
     * @param durationSeconds dopo quanti secondi spegnere le particelle (0 = mai)
     */
    private void startVisualizer(Player player, Location p1, Location p2, Color color, int durationSeconds) {
        UUID uuid = player.getUniqueId();
        stopVisualizer(uuid);

        int[] runs = {0};
        int taskId = Bukkit.getScheduler().scheduleSyncRepeatingTask(this, () -> {
            if (!player.isOnline() || (durationSeconds > 0 && runs[0]++ >= durationSeconds)) {
                stopVisualizer(uuid);
                return;
            }
            spawnBorderParticles(player, p1, p2, color);
        }, 0L, 20L);

        particleTasks.put(uuid, taskId);
    }

    /**
     * Mostra i confini di un claim (/oc view o click nella GUI).
     * Si spegne dopo VIEW_DURATION_SECONDS o quando il giocatore esce dal claim.
     *
     * @return false se il claim è in un altro mondo (il messaggio viene già inviato)
     */
    public boolean viewClaim(Player player, Claim claim) {
        World world = claim.getWorld();
        if (world == null || !world.equals(player.getWorld())) {
            player.sendMessage(configManager.getMessage("view-other-world").replace("{name}", claim.getName()));
            return false;
        }

        Location loc1 = new Location(world, claim.getMinX(), 0, claim.getMinZ());
        Location loc2 = new Location(world, claim.getMaxX(), 0, claim.getMaxZ());
        startVisualizer(player, loc1, loc2, Color.LIME, VIEW_DURATION_SECONDS);
        viewedClaims.put(player.getUniqueId(), claim);

        player.sendMessage(configManager.getMessage("viewing-claim").replace("{name}", claim.getName()));
        return true;
    }

    /** Claim che il giocatore sta visualizzando con /oc view (null se nessuno). */
    public Claim getViewedClaim(UUID uuid) {
        return viewedClaims.get(uuid);
    }

    public void stopVisualizer(UUID uuid) {
        viewedClaims.remove(uuid);
        Integer taskId = particleTasks.remove(uuid);
        if (taskId != null) {
            Bukkit.getScheduler().cancelTask(taskId);
        }
    }

    public void spawnBorderParticles(Player player, Location p1, Location p2, Color color) {
        if (p1 == null || p2 == null) return;
        // Le particelle si vedono solo se il giocatore è nello stesso mondo del bordo
        if (p1.getWorld() != null && !p1.getWorld().equals(player.getWorld())) return;

        double minX = Math.min(p1.getX(), p2.getX());
        double maxX = Math.max(p1.getX(), p2.getX()) + 1;
        double minZ = Math.min(p1.getZ(), p2.getZ());
        double maxZ = Math.max(p1.getZ(), p2.getZ()) + 1;
        double y = player.getLocation().getY() + 1.1;

        Particle.DustOptions dustOptions = new Particle.DustOptions(color, 1.5f);

        for (double x = minX; x <= maxX; x += 0.5) {
            player.spawnParticle(Particle.DUST, x, y, minZ, 1, dustOptions);
            player.spawnParticle(Particle.DUST, x, y, maxZ, 1, dustOptions);
        }
        for (double z = minZ; z <= maxZ; z += 0.5) {
            player.spawnParticle(Particle.DUST, minX, y, z, 1, dustOptions);
            player.spawnParticle(Particle.DUST, maxX, y, z, 1, dustOptions);
        }
    }

    // --- TELETRASPORTO HOME (con attesa) ---

    /**
     * Teletrasporta alla home dopo 'home-warmup' secondi senza muoversi.
     * Admin e chi ha onlyclaim.home.bypass vengono teletrasportati subito.
     */
    public void startHomeTeleport(Player player, Location destination, String claimName) {
        UUID uuid = player.getUniqueId();
        cancelPendingHome(uuid);

        int warmup = getConfig().getInt("home-warmup", 3);
        if (warmup <= 0 || player.hasPermission("onlyclaim.home.bypass") || configManager.isAdmin(player)) {
            completeHomeTeleport(player, destination, claimName);
            return;
        }

        player.sendMessage(configManager.getMessage("home-warmup").replace("{seconds}", String.valueOf(warmup)));
        int taskId = Bukkit.getScheduler().scheduleSyncDelayedTask(this, () -> {
            pendingHomes.remove(uuid);
            if (player.isOnline()) completeHomeTeleport(player, destination, claimName);
        }, warmup * 20L);
        pendingHomes.put(uuid, taskId);
    }

    private void completeHomeTeleport(Player player, Location destination, String claimName) {
        player.teleport(destination);
        player.sendMessage(configManager.getMessage("teleported-to").replace("{name}", claimName));
        playSound(player, Sound.ENTITY_ENDERMAN_TELEPORT);
    }

    public boolean hasPendingHome(UUID uuid) {
        return pendingHomes.containsKey(uuid);
    }

    /** Annulla un teletrasporto home in attesa (es. il giocatore si è mosso o è uscito). */
    public void cancelPendingHome(UUID uuid) {
        Integer taskId = pendingHomes.remove(uuid);
        if (taskId != null) Bukkit.getScheduler().cancelTask(taskId);
    }

    // --- STRUMENTO DI CLAIM ---

    /**
     * Crea lo strumento di claim, marcato con un tag invisibile: viene riconosciuto
     * anche se nel file di lingua cambiano nome o descrizione.
     */
    @SuppressWarnings("deprecation")
    public ItemStack createClaimTool() {
        ItemStack tool = new ItemStack(Material.GOLDEN_HOE);
        ItemMeta meta = tool.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(configManager.getMessageRaw("claim-tool-name"));
            meta.setLore(configManager.getMessageLines("claim-tool-lore"));
            meta.getPersistentDataContainer().set(claimToolKey, PersistentDataType.BYTE, (byte) 1);
            tool.setItemMeta(meta);
        }
        return tool;
    }

    /**
     * true se l'oggetto è lo strumento di claim (tag invisibile, oppure nome per gli strumenti
     * dati dalle versioni precedenti).
     */
    @SuppressWarnings("deprecation")
    public boolean isClaimTool(ItemStack item) {
        if (item == null || item.getType() != Material.GOLDEN_HOE || !item.hasItemMeta()) return false;
        ItemMeta meta = item.getItemMeta();
        if (meta.getPersistentDataContainer().has(claimToolKey, PersistentDataType.BYTE)) return true;
        return meta.getDisplayName().equals(configManager.getMessageRaw("claim-tool-name"));
    }

    // --- UTILS ---

    public void playSound(Player player, Sound sound) {
        player.playSound(player.getLocation(), sound, 1.0f, 1.0f);
    }

    public Location[] getSelection(UUID uuid) {
        return claimToolListener != null ? claimToolListener.getSelections().get(uuid) : null;
    }

    public void clearSelection(UUID uuid) {
        if (claimToolListener != null) claimToolListener.getSelections().remove(uuid);
        resizeTargets.remove(uuid);
        stopVisualizer(uuid);
    }

    // --- GETTER ---

    public static OnlyClaim getInstance() { return instance; }
    public ClaimManager getClaimManager() { return claimManager; }
    public ConfigManager getConfigManager() { return configManager; }
    public RTPManager getRtpManager() { return rtpManager; }
    public GUIManager getGuiManager() { return guiManager; }
}