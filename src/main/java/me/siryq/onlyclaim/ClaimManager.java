package me.siryq.onlyclaim;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import java.io.*;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.*;

public class ClaimManager {

    /** Valore usato nel config.yml per indicare "nessun limite". */
    public static final int UNLIMITED = -1;

    private final OnlyClaim plugin;
    private List<Claim> claims;
    private final File dataFile;
    private final File backupFile;
    private final File tempFile;

    public ClaimManager(OnlyClaim plugin) {
        this.plugin = plugin;
        this.claims = new ArrayList<>();
        this.dataFile = new File(plugin.getDataFolder(), "claims.dat");
        this.backupFile = new File(plugin.getDataFolder(), "claims.dat.bak");
        this.tempFile = new File(plugin.getDataFolder(), "claims.dat.tmp");
        loadClaims();
    }

    /**
     * Salva la lista dei claim in formato binario .dat in modo sicuro:
     * 1. scrive in claims.dat.tmp (se il server si spegne a metà, claims.dat resta intatto)
     * 2. copia l'ultimo claims.dat valido in claims.dat.bak
     * 3. sostituisce claims.dat con il file appena scritto
     */
    public void saveClaims() {
        // Gestione corretta della creazione cartella con controllo errore
        if (!plugin.getDataFolder().exists()) {
            if (!plugin.getDataFolder().mkdirs()) {
                plugin.getLogger().severe("ERRORE CRITICO: Impossibile creare la cartella OnlyClaim!");
                return;
            }
        }

        try (ObjectOutputStream oos = new ObjectOutputStream(new FileOutputStream(tempFile))) {
            oos.writeObject(claims);
        } catch (IOException e) {
            plugin.getLogger().severe("Errore critico nel salvataggio claims.dat: " + e.getMessage());
            return;
        }

        try {
            // claims.dat qui è sempre valido: se era illeggibile è stato messo da parte da loadClaims()
            if (dataFile.exists()) {
                Files.copy(dataFile.toPath(), backupFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
            try {
                Files.move(tempFile.toPath(), dataFile.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tempFile.toPath(), dataFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            plugin.getLogger().severe("Errore critico nel salvataggio claims.dat: " + e.getMessage());
        }
    }

    /**
     * Carica claims.dat. Se è illeggibile avvisa in console, lo mette da parte
     * (claims.dat.corrupt-<data>) e carica i claim da claims.dat.bak.
     * Il prossimo salvataggio ricrea claims.dat senza toccare il backup.
     */
    private void loadClaims() {
        if (dataFile.exists()) {
            try {
                this.claims = readClaims(dataFile);
                plugin.getLogger().info("Database caricato: " + claims.size() + " claim attivi.");
                fixDuplicateNames();
                return;
            } catch (IOException | ClassNotFoundException | ClassCastException e) {
                plugin.getLogger().severe("Impossibile leggere claims.dat: il file potrebbe essere corrotto (" + e.getMessage() + ").");
                setAsideCorruptFile();
            }
        }

        if (backupFile.exists()) {
            try {
                this.claims = readClaims(backupFile);
                plugin.getLogger().warning("Claim caricati dal backup claims.dat.bak: " + claims.size() + " claim attivi.");
                fixDuplicateNames();
                return;
            } catch (IOException | ClassNotFoundException | ClassCastException e) {
                plugin.getLogger().severe("Impossibile leggere anche il backup claims.dat.bak (" + e.getMessage() + ").");
            }
        }

        this.claims = new ArrayList<>();
    }

    @SuppressWarnings("unchecked")
    private List<Claim> readClaims(File file) throws IOException, ClassNotFoundException {
        try (ObjectInputStream ois = new ObjectInputStream(new FileInputStream(file))) {
            Object obj = ois.readObject();
            if (!(obj instanceof List)) throw new IOException("contenuto non valido");
            return new ArrayList<>((List<Claim>) obj);
        }
    }

    /**
     * Rinomina il claims.dat illeggibile, così il prossimo salvataggio non lo copia sopra il backup buono.
     */
    private void setAsideCorruptFile() {
        String stamp = new java.text.SimpleDateFormat("yyyyMMdd-HHmmss").format(new Date());
        File corrupt = new File(plugin.getDataFolder(), "claims.dat.corrupt-" + stamp);
        try {
            Files.move(dataFile.toPath(), corrupt.toPath(), StandardCopyOption.REPLACE_EXISTING);
            plugin.getLogger().warning("Il file illeggibile è stato rinominato in " + corrupt.getName());
        } catch (IOException e) {
            plugin.getLogger().severe("Impossibile rinominare claims.dat corrotto: " + e.getMessage());
        }
    }

    /**
     * Migrazione: le versioni precedenti chiamavano tutti i sottoclaim "Sottoclaim".
     * Ogni nome duplicato viene rinominato con un nome univoco, così /oc flag, /oc delete
     * e /oc home possono raggiungerli.
     */
    private void fixDuplicateNames() {
        // I nomi devono essere unici solo tra i claim dello STESSO proprietario
        Map<UUID, Set<String>> seenByOwner = new HashMap<>();
        int renamed = 0;

        for (Claim main : claims) {
            Set<String> seen = seenByOwner.computeIfAbsent(main.getOwner(), k -> new HashSet<>());
            if (!seen.add(main.getName().toLowerCase())) {
                main.setName(generateUniqueName(main.getName(), seen));
                seen.add(main.getName().toLowerCase());
                renamed++;
            }
        }
        for (Claim main : claims) {
            Set<String> seen = seenByOwner.get(main.getOwner());
            for (Claim sub : main.getSubClaims()) {
                if (!seen.add(sub.getName().toLowerCase())) {
                    sub.setName(generateUniqueName(buildSubClaimBaseName(main), seen));
                    seen.add(sub.getName().toLowerCase());
                    renamed++;
                }
            }
        }

        if (renamed > 0) {
            plugin.getLogger().info("Rinominati " + renamed + " territori/sottoclaim con nome duplicato.");
            saveClaims();
        }
    }

    // =====================================================================
    // RICERCA
    // =====================================================================

    public Claim getClaimAt(Location loc) {
        for (Claim claim : claims) {
            if (claim.contains(loc)) {
                for (Claim sub : claim.getSubClaims()) {
                    if (sub.contains(loc)) return sub;
                }
                return claim;
            }
        }
        return null;
    }

    /**
     * Restituisce sempre il claim PRINCIPALE in quella posizione (mai un sottoclaim).
     */
    public Claim getMainClaimAt(Location loc) {
        for (Claim claim : claims) {
            if (claim.contains(loc)) return claim;
        }
        return null;
    }

    /**
     * Verifica se un rettangolo si sovrappone (anche parzialmente) a un claim principale esistente.
     */
    public boolean isOverlapping(String world, int minX, int minZ, int maxX, int maxZ) {
        for (Claim claim : claims) {
            if (claim.intersects(world, minX, minZ, maxX, maxZ)) return true;
        }
        return false;
    }

    /**
     * Cerca un territorio o sottoclaim per nome tra quelli di UN proprietario.
     */
    public Claim findOwnedClaim(UUID owner, String name) {
        for (Claim main : claims) {
            if (!main.getOwner().equals(owner)) continue;
            if (main.getName().equalsIgnoreCase(name)) return main;
            for (Claim sub : main.getSubClaims()) {
                if (sub.getName().equalsIgnoreCase(name)) return sub;
            }
        }
        return null;
    }

    /**
     * UUID di un proprietario di claim a partire dal suo nome (solo tra chi possiede claim).
     */
    public UUID findOwnerByName(String ownerName) {
        for (Claim main : claims) {
            String name = getOwnerName(main.getOwner());
            if (name != null && name.equalsIgnoreCase(ownerName)) return main.getOwner();
        }
        return null;
    }

    public String getOwnerName(UUID owner) {
        return Bukkit.getOfflinePlayer(owner).getName();
    }

    /**
     * Nomi dei giocatori che possiedono almeno un claim (escluso 'exclude'), per il tab-complete degli admin.
     */
    public List<String> getOwnerNames(UUID exclude) {
        Set<String> names = new LinkedHashSet<>();
        for (Claim main : claims) {
            if (main.getOwner().equals(exclude)) continue;
            String name = getOwnerName(main.getOwner());
            if (name != null) names.add(name);
        }
        return new ArrayList<>(names);
    }

    /**
     * Nomi di tutti i territori e sottoclaim di un proprietario.
     */
    public List<String> getClaimNames(UUID owner) {
        List<String> names = new ArrayList<>();
        for (Claim main : claims) {
            if (!main.getOwner().equals(owner)) continue;
            names.add(main.getName());
            for (Claim sub : main.getSubClaims()) names.add(sub.getName());
        }
        return names;
    }

    /**
     * true se il proprietario ha già un territorio O un sottoclaim con questo nome.
     */
    public boolean exists(UUID owner, String name) {
        return findOwnedClaim(owner, name) != null;
    }

    /**
     * Restituisce il nome base se libero per quel proprietario, altrimenti base_1, base_2, ...
     */
    public String generateUniqueName(UUID owner, String base) {
        String name = base;
        int count = 1;
        while (exists(owner, name)) {
            name = base + "_" + count++;
        }
        return name;
    }

    private String generateUniqueName(String base, Set<String> taken) {
        String name = base;
        int count = 1;
        while (taken.contains(name.toLowerCase())) {
            name = base + "_" + count++;
        }
        return name;
    }

    /**
     * Nome base per un nuovo sottoclaim, dal formato in lingua (es. "Casa_SUB").
     */
    public String buildSubClaimBaseName(Claim parent) {
        String format = plugin.getConfigManager().getMessageRaw("default-subclaim-name-format");
        if (format.isEmpty()) format = "{parent}_SUB";
        return format.replace("{parent}", parent.getName());
    }

    // =====================================================================
    // MODIFICA
    // =====================================================================

    public void addClaim(Claim claim) {
        this.claims.add(claim);
        saveClaims();
    }

    public void removeClaim(Claim claim) {
        for (Claim main : claims) {
            if (main.getSubClaims().remove(claim)) {
                saveClaims();
                return;
            }
        }
        if (claims.remove(claim)) {
            saveClaims();
        }
    }

    // =====================================================================
    // LIMITI DEI GRUPPI
    // =====================================================================

    /**
     * Legge un limite numerico dai gruppi del config.yml.
     * Vince il valore più alto tra i gruppi di cui il player ha il permesso;
     * -1 (in un qualsiasi gruppo) o il permesso admin = nessun limite.
     *
     * @param fallback valore usato se il player non appartiene a nessun gruppo
     */
    private int getGroupLimit(Player player, String key, int fallback) {
        if (plugin.getConfigManager().isAdmin(player)) return UNLIMITED;

        ConfigurationSection groups = plugin.getConfig().getConfigurationSection("groups");
        if (groups == null) return fallback;

        int max = 0;
        boolean matched = false;

        for (String group : groups.getKeys(false)) {
            String perm = groups.getString(group + ".permission");
            if (perm == null || !player.hasPermission(perm)) continue;

            matched = true;
            int value = groups.getInt(group + "." + key, 0);
            if (value == UNLIMITED) return UNLIMITED;
            max = Math.max(max, value);
        }

        return matched ? max : fallback;
    }

    public int getMaxChunksForPlayer(Player player) {
        return getGroupLimit(player, "max-chunks", 4);
    }

    public int getMaxClaimsForPlayer(Player player) {
        return getGroupLimit(player, "max-claims", 1);
    }

    /**
     * true se ALMENO uno dei gruppi del player permette i sottoclaim.
     */
    public boolean canCreateSubClaims(Player player) {
        if (plugin.getConfigManager().isAdmin(player)) return true;

        ConfigurationSection groups = plugin.getConfig().getConfigurationSection("groups");
        if (groups == null) return false;

        for (String group : groups.getKeys(false)) {
            String perm = groups.getString(group + ".permission");
            if (perm != null && player.hasPermission(perm) && groups.getBoolean(group + ".allow-subclaims", false)) {
                return true;
            }
        }
        return false;
    }

    public int getMaxSubClaimsForPlayer(Player player) {
        return getGroupLimit(player, "max-subclaims", 0);
    }

    /**
     * Numero di territori principali posseduti dal giocatore.
     */
    public int getClaimCount(UUID ownerUUID) {
        return (int) claims.stream().filter(c -> c.getOwner().equals(ownerUUID)).count();
    }

    public boolean canCreateMoreClaims(Player player) {
        int max = getMaxClaimsForPlayer(player);
        return max == UNLIMITED || getClaimCount(player.getUniqueId()) < max;
    }

    /**
     * Calcola l'area totale occupata da un giocatore (solo claim principali).
     */
    public int getTotalUsedArea(UUID ownerUUID) {
        return claims.stream()
                .filter(c -> c.getOwner().equals(ownerUUID))
                .mapToInt(Claim::getArea)
                .sum();
    }

    /**
     * Verifica se il giocatore può claimare un'area aggiuntiva.
     */
    public boolean canClaimMore(Player player, int areaRichiesta) {
        int maxChunks = getMaxChunksForPlayer(player);
        if (maxChunks == UNLIMITED) return true;

        int maxBlocksAllowed = maxChunks * 256;
        int currentArea = getTotalUsedArea(player.getUniqueId());

        return (currentArea + areaRichiesta) <= maxBlocksAllowed;
    }

    public List<Claim> getAllClaims() {
        return new ArrayList<>(claims);
    }
}
