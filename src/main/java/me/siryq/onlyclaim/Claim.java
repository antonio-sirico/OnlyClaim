package me.siryq.onlyclaim;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import java.io.Serial;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class Claim implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    /** Membro: può costruire, rompere e interagire come il proprietario (ma non gestire il claim). */
    public static final String TRUST_MEMBER = "member";
    /** Ospite: può solo interagire (porte, casse, leve...). */
    public static final String TRUST_GUEST = "guest";
    /** Solo nei sottoclaim: nessun accesso, anche se il giocatore è fidato nel claim principale. */
    public static final String TRUST_NONE = "none";

    /** Tutte le flag gestite dal plugin. */
    public static final List<String> FLAGS = List.of("tnt", "interact", "block-break", "block-place", "pvp");

    private final UUID owner;
    private String name;
    private final String worldName;

    private int minX, minZ;
    private int maxX, maxZ;

    private final Map<String, Boolean> flags;
    private final List<Claim> subClaims;
    private final boolean isSubClaim;

    // Home impostata con /oc sethome (null = centro del claim). Campi aggiunti nella 1.7.0:
    // i claim salvati con le versioni precedenti li caricano come null.
    private Double homeX, homeY, homeZ;
    /**
     * Giocatori fidati: UUID -> livello (TRUST_MEMBER, TRUST_GUEST, oppure TRUST_NONE nei sottoclaim
     * per togliere l'accesso ereditato dal claim principale). Null nei claim salvati prima della 1.8.0.
     */
    private Map<UUID, String> trusted;

    /** Fondo della protezione (null = tutta l'altezza, come i claim creati prima della 1.8.0). */
    private Integer minY;
    private Float homeYaw, homePitch;

    public Claim(UUID owner, String name, Location pos1, Location pos2, boolean isSubClaim) {
        this.owner = owner;
        this.name = name;
        this.worldName = pos1.getWorld().getName();
        this.isSubClaim = isSubClaim;

        this.minX = Math.min(pos1.getBlockX(), pos2.getBlockX());
        this.minZ = Math.min(pos1.getBlockZ(), pos2.getBlockZ());

        this.maxX = Math.max(pos1.getBlockX(), pos2.getBlockX());
        this.maxZ = Math.max(pos1.getBlockZ(), pos2.getBlockZ());

        this.flags = new HashMap<>();
        this.subClaims = new ArrayList<>();
    }

    /**
     * Verifica se una posizione si trova nel claim (anche su mondi diversi).
     */
    public boolean contains(Location loc) {
        if (!containsColumn(loc)) return false;
        // Sotto il fondo del claim (se impostato) la zona è libera
        return minY == null || loc.getBlockY() >= minY;
    }

    /** Come contains, ma ignorando l'altezza: true se la posizione è nella "colonna" del claim. */
    public boolean containsColumn(Location loc) {
        if (!loc.getWorld().getName().equals(this.worldName)) return false;

        // Usiamo blockX per essere sicuri di prendere l'intero blocco
        int x = loc.getBlockX();
        int z = loc.getBlockZ();

        return x >= minX && x <= maxX && z >= minZ && z <= maxZ;
    }

    // --- TRUST ---

    /** Livello impostato direttamente su questo claim (null se non impostato). */
    public String getTrustRaw(UUID player) {
        return trusted == null ? null : trusted.get(player);
    }

    public void setTrust(UUID player, String level) {
        if (trusted == null) trusted = new HashMap<>();
        trusted.put(player, level);
    }

    public void removeTrust(UUID player) {
        if (trusted != null) trusted.remove(player);
    }

    /** Fidati impostati direttamente su questo claim (copia). */
    public Map<UUID, String> getTrusted() {
        return trusted == null ? new HashMap<>() : new HashMap<>(trusted);
    }

    // --- PROFONDITÀ ---

    /** Y da cui parte la protezione, o null se il claim è protetto per tutta l'altezza. */
    public Integer getMinY() {
        return minY;
    }

    public void setMinY(Integer minY) {
        this.minY = minY;
    }

    /**
     * Verifica se un rettangolo (stesso mondo) si sovrappone anche solo parzialmente a questo claim.
     */
    public boolean intersects(String world, int otherMinX, int otherMinZ, int otherMaxX, int otherMaxZ) {
        if (!this.worldName.equals(world)) return false;
        return otherMinX <= this.maxX && otherMaxX >= this.minX
                && otherMinZ <= this.maxZ && otherMaxZ >= this.minZ;
    }

    /**
     * Nuovi confini del claim (/oc resize). La home viene rimossa se finisce fuori dall'area.
     */
    public void setBounds(Location pos1, Location pos2) {
        this.minX = Math.min(pos1.getBlockX(), pos2.getBlockX());
        this.minZ = Math.min(pos1.getBlockZ(), pos2.getBlockZ());
        this.maxX = Math.max(pos1.getBlockX(), pos2.getBlockX());
        this.maxZ = Math.max(pos1.getBlockZ(), pos2.getBlockZ());

        Location home = getHome();
        if (home != null && !contains(home)) clearHome();
    }

    /** true se la home impostata finirebbe fuori dai confini indicati (false se non c'è una home). */
    public boolean isHomeOutside(int minX, int minZ, int maxX, int maxZ) {
        if (homeX == null || homeZ == null) return false;
        int hx = (int) Math.floor(homeX);
        int hz = (int) Math.floor(homeZ);
        return hx < minX || hx > maxX || hz < minZ || hz > maxZ;
    }

    /** true se l'intero claim 'other' è contenuto nei confini indicati. */
    public static boolean fitsInside(Claim other, int minX, int minZ, int maxX, int maxZ) {
        return other.minX >= minX && other.maxX <= maxX && other.minZ >= minZ && other.maxZ <= maxZ;
    }

    // --- HOME ---

    public void setHome(Location loc) {
        this.homeX = loc.getX();
        this.homeY = loc.getY();
        this.homeZ = loc.getZ();
        this.homeYaw = loc.getYaw();
        this.homePitch = loc.getPitch();
    }

    public void clearHome() {
        this.homeX = this.homeY = this.homeZ = null;
        this.homeYaw = this.homePitch = null;
    }

    /** Home impostata dal proprietario, o null se non c'è (o il mondo non è caricato). */
    public Location getHome() {
        if (homeX == null || homeY == null || homeZ == null) return null;
        World world = getWorld();
        if (world == null) return null;
        return new Location(world, homeX, homeY, homeZ,
                homeYaw == null ? 0f : homeYaw, homePitch == null ? 0f : homePitch);
    }

    /**
     * Calcola l'area 2D (superficie).
     */
    public int getArea() {
        return ((maxX - minX) + 1) * ((maxZ - minZ) + 1);
    }

    // --- FLAGS ---
    public boolean getFlag(String flag, boolean defaultValue) {
        return flags.getOrDefault(flag, defaultValue);
    }

    /** true se la flag è stata impostata con /oc flag (altrimenti vale il default del config). */
    public boolean isFlagSet(String flag) {
        return flags.containsKey(flag);
    }

    public void setFlag(String flag, boolean value) {
        flags.put(flag, value);
    }

    // --- GETTER ---

    public UUID getOwner() {
        return owner;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public List<Claim> getSubClaims() {
        return subClaims;
    }

    /**
     * @return true se il sottoclaim è stato aggiunto, false se questo claim è a sua volta un sottoclaim.
     */
    public boolean addSubClaim(Claim subClaim) {
        if (this.isSubClaim) return false;
        this.subClaims.add(subClaim);
        return true;
    }

    /**
     * Calcola il centro geometrico del claim.
     * @param world Il mondo in cui si trova il claim.
     * @return La Location centrale (altezza safe basata sulla superficie).
     */
    public Location getCenter(org.bukkit.World world) {
        double centerX = (minX + maxX) / 2.0;
        double centerZ = (minZ + maxZ) / 2.0;

        // Otteniamo la coordinata Y più alta per evitare che il player soffochi o cada
        int safeY = world.getHighestBlockYAt((int) centerX, (int) centerZ) + 1;

        return new Location(world, centerX, safeY, centerZ);
    }

    public boolean isSubClaim() {
        return isSubClaim;
    }

    /**
     * Recupera l'oggetto World dal nome salvato.
     * Utile per le particelle e teletrasporti.
     */
    public World getWorld() {
        return Bukkit.getWorld(worldName);
    }

    public String getWorldName() {
        return worldName;
    }

    public int getMinX() { return minX; }
    public int getMaxX() { return maxX; }
    public int getMinZ() { return minZ; }
    public int getMaxZ() { return maxZ; }
}