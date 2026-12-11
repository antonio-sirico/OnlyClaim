package me.siryq.onlyclaim;

import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.EnderDragon;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Hanging;
import org.bukkit.entity.Monster;
import org.bukkit.entity.Player;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Tameable;
import org.bukkit.block.data.Directional;
import org.bukkit.event.block.BlockDispenseEvent;
import org.bukkit.event.entity.AreaEffectCloudApplyEvent;
import org.bukkit.event.entity.PotionSplashEvent;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.event.vehicle.VehicleDamageEvent;
import org.bukkit.event.vehicle.VehicleDestroyEvent;
import org.bukkit.event.world.StructureGrowEvent;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectTypeCategory;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.hanging.HangingBreakByEntityEvent;
import org.bukkit.event.hanging.HangingBreakEvent;
import org.bukkit.event.hanging.HangingPlaceEvent;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;

public class ProtectionListener implements Listener {

    private final OnlyClaim plugin;

    public ProtectionListener(OnlyClaim plugin) {
        this.plugin = plugin;
    }

    // =====================================================================
    // BLOCCHI (rottura / piazzamento / secchi)
    // =====================================================================

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        Player player = event.getPlayer();
        if (canDoAction(player, event.getBlock().getLocation(), "block-break")) return;

        event.setCancelled(true);
        denyBuild(player);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockPlace(BlockPlaceEvent event) {
        Player player = event.getPlayer();
        if (canDoAction(player, event.getBlock().getLocation(), "block-place")) return;

        event.setCancelled(true);
        denyBuild(player);
    }

    /** I secchi NON generano BlockPlaceEvent: vanno gestiti a parte. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBucketEmpty(PlayerBucketEmptyEvent event) {
        Player player = event.getPlayer();
        if (canDoAction(player, event.getBlock().getLocation(), "block-place")) return;

        event.setCancelled(true);
        denyBuild(player);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBucketFill(PlayerBucketFillEvent event) {
        Player player = event.getPlayer();
        if (canDoAction(player, event.getBlock().getLocation(), "block-break")) return;

        event.setCancelled(true);
        denyBuild(player);
    }

    // =====================================================================
    // INTERAZIONI CON BLOCCHI
    // =====================================================================

    /**
     * Click sinistro: NON viene gestito qui (ci pensa BlockBreakEvent con la flag block-break),
     * altrimenti la flag 'interact' bloccherebbe anche la rottura.
     * Click destro su un blocco interattivo (casse, porte, leve...): flag 'interact'.
     * Click destro con attrezzi che modificano il mondo (zappa, pala, ascia, farina d'ossa...): flag 'block-place'.
     * Il piazzamento normale dei blocchi viene lasciato a BlockPlaceEvent.
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onInteract(PlayerInteractEvent event) {
        Block block = event.getClickedBlock();
        if (block == null) return;

        Player player = event.getPlayer();
        Action action = event.getAction();

        // Piastre a pressione, fili, calpestio dei campi coltivati
        if (action == Action.PHYSICAL) {
            if (!canDoAction(player, block.getLocation(), "interact")) {
                event.setCancelled(true); // niente suono: scatterebbe ogni tick
            }
            return;
        }

        if (action != Action.RIGHT_CLICK_BLOCK) return;

        ItemStack item = event.getItem();
        boolean sneakingWithItem = player.isSneaking() && item != null && item.getType() != Material.AIR;

        // Blocco interattivo (se il player è accovacciato con un oggetto sta piazzando, non interagendo)
        if (block.getType().isInteractable() && !sneakingWithItem) {
            if (!canDoAction(player, block.getLocation(), "interact")) {
                event.setCancelled(true);
                plugin.playSound(player, Sound.ENTITY_VILLAGER_NO);
            }
            return;
        }

        // Oggetti che modificano il mondo senza generare BlockPlace/BlockBreak
        if (item != null && isWorldModifyingItem(item.getType())) {
            if (!canDoAction(player, block.getLocation(), "block-place")) {
                event.setCancelled(true);
                denyBuild(player);
            }
        }
    }

    private boolean isWorldModifyingItem(Material type) {
        String name = type.name();
        return name.endsWith("_HOE")
                || name.endsWith("_SHOVEL")
                || name.endsWith("_AXE")
                || name.endsWith("_SPAWN_EGG")
                || type == Material.BONE_MEAL
                || type == Material.HONEYCOMB
                || type == Material.BRUSH
                || type == Material.ARMOR_STAND
                || type == Material.END_CRYSTAL
                || name.endsWith("_BOAT")
                || name.endsWith("_RAFT")
                || name.endsWith("MINECART");
    }

    // =====================================================================
    // ENTITÀ (pvp, animali, armor stand, item frame, quadri)
    // =====================================================================

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntityDamageByEntity(EntityDamageByEntityEvent event) {
        Entity victim = event.getEntity();
        Player attacker = resolvePlayer(event.getDamager());

        // --- PVP ---
        if (victim instanceof Player victimPlayer) {
            if (attacker == null || attacker.equals(victimPlayer)) return;

            // Bloccato se la zona della vittima OPPURE quella dell'attaccante ha pvp=false
            if (!isPvpAllowed(victimPlayer.getLocation()) || !isPvpAllowed(attacker.getLocation())) {
                event.setCancelled(true);
            }
            return;
        }

        // I mostri ostili si possono sempre uccidere
        if (victim instanceof Monster) return;

        if (attacker == null) {
            // Esplosioni (creeper, TNT) su armor stand / item frame dentro un claim
            if (isExplosionCause(event.getCause()) && (victim instanceof ArmorStand || victim instanceof Hanging)) {
                Claim claim = plugin.getClaimManager().getClaimAt(victim.getLocation());
                if (claim != null && !isFlagEnabled(claim, "tnt")) event.setCancelled(true);
            }
            return;
        }

        // Armor stand e item frame sono "costruzioni", gli animali/villager "interazioni"
        String flag = (victim instanceof ArmorStand || victim instanceof Hanging) ? "block-break" : "interact";
        if (!canDoAction(attacker, victim.getLocation(), flag, false)) {
            event.setCancelled(true);
            plugin.playSound(attacker, Sound.ENTITY_VILLAGER_NO);
        }
    }

    /** Item frame (ruotare/inserire oggetti), villager, animali (leash, sella...). */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onInteractEntity(PlayerInteractEntityEvent event) {
        Entity target = event.getRightClicked();
        if (target instanceof Player || target instanceof Monster) return;

        Player player = event.getPlayer();
        if (canDoAction(player, target.getLocation(), "interact")) return;

        event.setCancelled(true);
        plugin.playSound(player, Sound.ENTITY_VILLAGER_NO);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onArmorStandManipulate(PlayerArmorStandManipulateEvent event) {
        Player player = event.getPlayer();
        if (canDoAction(player, event.getRightClicked().getLocation(), "interact")) return;

        event.setCancelled(true);
        plugin.playSound(player, Sound.ENTITY_VILLAGER_NO);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onHangingPlace(HangingPlaceEvent event) {
        Player player = event.getPlayer();
        if (player == null) return;
        if (canDoAction(player, event.getEntity().getLocation(), "block-place")) return;

        event.setCancelled(true);
        denyBuild(player);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onHangingBreak(HangingBreakEvent event) {
        Location loc = event.getEntity().getLocation();

        if (event instanceof HangingBreakByEntityEvent byEntity) {
            Player player = resolvePlayer(byEntity.getRemover());
            if (player != null) {
                if (!canDoAction(player, loc, "block-break")) {
                    event.setCancelled(true);
                    denyBuild(player);
                }
                return;
            }
        }

        Claim claim = plugin.getClaimManager().getClaimAt(loc);
        if (claim == null) return;

        switch (event.getCause()) {
            case EXPLOSION -> { if (!isFlagEnabled(claim, "tnt")) event.setCancelled(true); }
            case ENTITY -> event.setCancelled(true); // mob o proiettili non di player
            default -> { /* PHYSICS / OBSTRUCTION: il blocco di supporto è sparito, lasciamo fare */ }
        }
    }

    /** Endermen, wither, ravager, zombie che sfondano porte, drago... */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onMobGrief(EntityChangeBlockEvent event) {
        Entity entity = event.getEntity();
        if (!(entity instanceof Monster) && !(entity instanceof EnderDragon)) return;

        if (plugin.getClaimManager().getClaimAt(event.getBlock().getLocation()) != null) {
            event.setCancelled(true);
        }
    }

    /** Pozioni da lancio dannose su giocatori in zone con pvp disattivato. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPotionSplash(PotionSplashEvent event) {
        if (!(event.getPotion().getShooter() instanceof Player thrower)) return;
        if (!isHarmful(event.getPotion().getEffects())) return;

        for (LivingEntity target : event.getAffectedEntities()) {
            if (target instanceof Player victim && !victim.equals(thrower) && !isPvpAllowedBetween(thrower, victim)) {
                event.setIntensity(target, 0);
            }
        }
    }

    /** Pozioni persistenti (nuvole) dannose su giocatori in zone con pvp disattivato. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onLingeringPotion(AreaEffectCloudApplyEvent event) {
        if (!(event.getEntity().getSource() instanceof Player thrower)) return;

        List<PotionEffect> effects = new ArrayList<>(event.getEntity().getCustomEffects());
        if (event.getEntity().getBasePotionType() != null) {
            effects.addAll(event.getEntity().getBasePotionType().getPotionEffects());
        }
        if (!isHarmful(effects)) return;

        event.getAffectedEntities().removeIf(target ->
                target instanceof Player victim && !victim.equals(thrower) && !isPvpAllowedBetween(thrower, victim));
    }

    /** Canna da pesca usata per tirare un giocatore in una zona con pvp disattivato. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onFishPlayer(PlayerFishEvent event) {
        if (!(event.getCaught() instanceof Player victim)) return;
        Player fisher = event.getPlayer();
        if (victim.equals(fisher)) return;

        if (!isPvpAllowedBetween(fisher, victim)) {
            event.setCancelled(true);
        }
    }

    /** Barche e carrelli: colpirli dentro un claim altrui richiede block-break. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onVehicleDamage(VehicleDamageEvent event) {
        Player player = resolvePlayer(event.getAttacker());
        if (player == null) return;
        if (canDoAction(player, event.getVehicle().getLocation(), "block-break")) return;

        event.setCancelled(true);
        denyBuild(player);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onVehicleDestroy(VehicleDestroyEvent event) {
        Player player = resolvePlayer(event.getAttacker());
        if (player == null) return;
        if (canDoAction(player, event.getVehicle().getLocation(), "block-break")) return;

        event.setCancelled(true);
    }

    // =====================================================================
    // AMBIENTE (pistoni, liquidi, fuoco, esplosioni, dispenser, alberi)
    // =====================================================================

    /** Dispenser fuori dal claim che sparano lava, acqua, fuoco o altro verso l'interno. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDispense(BlockDispenseEvent event) {
        if (!(event.getBlock().getBlockData() instanceof Directional directional)) return;

        Block target = event.getBlock().getRelative(directional.getFacing());
        if (crossesIntoForeignClaim(event.getBlock().getLocation(), target.getLocation())) {
            event.setCancelled(true);
        }
    }

    /** Alberi e funghi giganti che crescendo entrerebbero in un claim altrui. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onStructureGrow(StructureGrowEvent event) {
        Location origin = event.getLocation();
        event.getBlocks().removeIf(state -> crossesIntoForeignClaim(origin, state.getLocation()));
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent event) {
        Location piston = event.getBlock().getLocation();
        BlockFace dir = event.getDirection();

        // La testa del pistone stessa
        if (crossesIntoForeignClaim(piston, event.getBlock().getRelative(dir).getLocation())) {
            event.setCancelled(true);
            return;
        }
        for (Block moved : event.getBlocks()) {
            if (crossesIntoForeignClaim(piston, moved.getLocation())
                    || crossesIntoForeignClaim(piston, moved.getRelative(dir).getLocation())) {
                event.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent event) {
        Location piston = event.getBlock().getLocation();
        BlockFace dir = event.getDirection();

        for (Block moved : event.getBlocks()) {
            if (crossesIntoForeignClaim(piston, moved.getLocation())
                    || crossesIntoForeignClaim(piston, moved.getRelative(dir).getLocation())
                    || crossesIntoForeignClaim(piston, moved.getRelative(dir.getOppositeFace()).getLocation())) {
                event.setCancelled(true);
                return;
            }
        }
    }

    /** Acqua/lava che scorrono da fuori verso dentro un claim. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onLiquidFlow(BlockFromToEvent event) {
        if (crossesIntoForeignClaim(event.getBlock().getLocation(), event.getToBlock().getLocation())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onIgnite(BlockIgniteEvent event) {
        Location loc = event.getBlock().getLocation();

        // Acceso da un giocatore (acciarino, palla di fuoco...): serve block-place
        Player player = event.getPlayer();
        if (player != null) {
            if (!canDoAction(player, loc, "block-place")) {
                event.setCancelled(true);
                denyBuild(player);
            }
            return;
        }

        Claim claim = plugin.getClaimManager().getClaimAt(loc);
        if (claim == null) return;

        // Propagazione del fuoco, lava, fulmini, palle di fuoco dei mob: mai dentro i claim
        BlockIgniteEvent.IgniteCause cause = event.getCause();
        if (cause == BlockIgniteEvent.IgniteCause.SPREAD
                || cause == BlockIgniteEvent.IgniteCause.LAVA
                || cause == BlockIgniteEvent.IgniteCause.LIGHTNING
                || cause == BlockIgniteEvent.IgniteCause.FIREBALL
                || event.getIgnitingBlock() == null) {
            event.setCancelled(true);
            return;
        }

        // Es. dispenser con acciarino: permesso solo se si trova nello stesso territorio
        if (crossesIntoForeignClaim(event.getIgnitingBlock().getLocation(), loc)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBurn(BlockBurnEvent event) {
        if (plugin.getClaimManager().getClaimAt(event.getBlock().getLocation()) != null) {
            event.setCancelled(true);
        }
    }

    /** TNT, creeper, wither skull... */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntityExplosion(EntityExplodeEvent event) {
        filterExplosion(event.blockList());
    }

    /** Letti nel Nether/End, respawn anchor... */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockExplosion(BlockExplodeEvent event) {
        filterExplosion(event.blockList());
    }

    private void filterExplosion(List<Block> blocks) {
        blocks.removeIf(block -> {
            Claim claim = plugin.getClaimManager().getClaimAt(block.getLocation());
            return claim != null && !isFlagEnabled(claim, "tnt");
        });
    }

    // =====================================================================
    // TITOLI ENTRATA / USCITA
    // =====================================================================

    @EventHandler
    public void onPlayerMove(PlayerMoveEvent event) {
        // Ottimizzazione: controlla solo se il giocatore ha cambiato blocco (X o Z)
        if (event.getFrom().getBlockX() == event.getTo().getBlockX() &&
                event.getFrom().getBlockZ() == event.getTo().getBlockZ()) return;

        Player player = event.getPlayer();

        // /oc home con attesa: muoversi annulla il teletrasporto
        if (plugin.hasPendingHome(player.getUniqueId())) {
            plugin.cancelPendingHome(player.getUniqueId());
            player.sendMessage(plugin.getConfigManager().getMessage("home-cancelled-moved"));
        }

        // Titoli di entrata/uscita in base alla colonna del claim (anche sotto il fondo)
        Claim fromClaim = plugin.getClaimManager().getClaimAtColumn(event.getFrom());
        Claim toClaim = plugin.getClaimManager().getClaimAtColumn(event.getTo());

        // CASO 1: Entrata in un nuovo claim o passaggio tra claim diversi
        if (toClaim != null && (fromClaim == null || !fromClaim.equals(toClaim))) {
            String ownerName = plugin.getClaimManager().getOwnerName(toClaim.getOwner());
            if (ownerName == null) ownerName = plugin.getConfigManager().getMessageRaw("unknown-player");

            String title = plugin.getConfigManager().getMessageRaw("enter-claim-title")
                    .replace("{name}", toClaim.getName())
                    .replace("{owner}", ownerName);

            String sub = plugin.getConfigManager().getMessageRaw("enter-claim-subtitle")
                    .replace("{name}", toClaim.getName())
                    .replace("{owner}", ownerName);

            player.sendTitle(title, sub, 10, 40, 10);
        }

        // CASO 2: Uscita da un claim verso la zona libera
        else if (toClaim == null && fromClaim != null) {
            String title = plugin.getConfigManager().getMessageRaw("exit-claim-title");
            String sub = plugin.getConfigManager().getMessageRaw("exit-claim-subtitle");

            player.sendTitle(title, sub, 10, 40, 10);
        }

        // /oc view si spegne quando si esce dal claim visualizzato
        // (le particelle della selezione con il tool invece restano)
        Claim viewed = plugin.getViewedClaim(player.getUniqueId());
        if (viewed != null && viewed.containsColumn(event.getFrom()) && !viewed.containsColumn(event.getTo())) {
            plugin.stopVisualizer(player.getUniqueId());
            player.sendMessage(plugin.getConfigManager().getMessage("view-stopped-exit"));
        }
    }

    // =====================================================================
    // PROFONDITÀ: il fondo del claim scende quando il proprietario lavora più in basso
    // =====================================================================

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockBreakExtend(BlockBreakEvent event) {
        extendFloorIfOwner(event.getPlayer(), event.getBlock().getLocation());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockPlaceExtend(BlockPlaceEvent event) {
        extendFloorIfOwner(event.getPlayer(), event.getBlock().getLocation());
    }

    private void extendFloorIfOwner(Player player, Location loc) {
        Claim claim = plugin.getClaimManager().getMainClaimAtColumn(loc);
        if (claim == null || !plugin.getClaimManager().canBuild(claim, player.getUniqueId())) return;
        if (!plugin.getClaimManager().extendFloor(claim, loc.getBlockY())) return;

        player.sendActionBar(LegacyComponentSerializer.legacySection().deserialize(
                plugin.getConfigManager().getMessageRaw("claim-floor-extended")
                        .replace("{name}", claim.getName())
                        .replace("{y}", String.valueOf(claim.getMinY()))));
    }

    /** Pulizia quando un giocatore esce dal server. */
    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        plugin.cancelPendingHome(event.getPlayer().getUniqueId());
        plugin.stopVisualizer(event.getPlayer().getUniqueId());
    }

    // =====================================================================
    // UTILITY
    // =====================================================================

    /**
     * Metodo di controllo permessi centralizzato.
     */
    private boolean canDoAction(Player player, Location loc, String flag) {
        return canDoAction(player, loc, flag, flag.equals("interact"));
    }

    /**
     * @param guestAllowed true se anche gli ospiti possono farlo (interazioni con porte, casse...)
     */
    private boolean canDoAction(Player player, Location loc, String flag, boolean guestAllowed) {
        if (plugin.getConfigManager().isAdmin(player)) return true;

        Claim claim = plugin.getClaimManager().getClaimAt(loc);
        if (claim == null) return true;

        // Il proprietario ha sempre accesso totale, i membri possono costruire e interagire
        if (plugin.getClaimManager().canBuild(claim, player.getUniqueId())) return true;
        if (guestAllowed && Claim.TRUST_GUEST.equals(plugin.getClaimManager().getEffectiveTrust(claim, player.getUniqueId()))) {
            return true;
        }

        // Controlla se la flag specifica è stata abilitata per i visitatori
        return isFlagEnabled(claim, flag);
    }

    /**
     * Valore della flag nel claim; se il claim non l'ha mai impostata con /oc flag
     * si usa il valore di default-flags del config.yml.
     */
    private boolean isFlagEnabled(Claim claim, String flag) {
        return claim.getFlag(flag, plugin.getConfigManager().getDefaultFlag(flag));
    }

    /** Il pvp tra due giocatori è permesso solo se lo è sia nella zona dell'attaccante sia in quella della vittima. */
    private boolean isPvpAllowedBetween(Player attacker, Player victim) {
        return isPvpAllowed(attacker.getLocation()) && isPvpAllowed(victim.getLocation());
    }

    private boolean isHarmful(java.util.Collection<PotionEffect> effects) {
        for (PotionEffect effect : effects) {
            if (effect.getType().getCategory() == PotionEffectTypeCategory.HARMFUL) return true;
        }
        return false;
    }

    private boolean isPvpAllowed(Location loc) {
        Claim claim = plugin.getClaimManager().getClaimAt(loc);
        return claim == null || isFlagEnabled(claim, "pvp");
    }

    /**
     * true se 'to' è dentro un claim che NON appartiene allo stesso proprietario di 'from'
     * (es. pistone o lava esterni che entrano in un territorio altrui).
     */
    private boolean crossesIntoForeignClaim(Location from, Location to) {
        Claim toClaim = plugin.getClaimManager().getClaimAt(to);
        if (toClaim == null) return false;

        Claim fromClaim = plugin.getClaimManager().getClaimAt(from);
        return fromClaim == null || !fromClaim.getOwner().equals(toClaim.getOwner());
    }

    /** Restituisce il player dietro un'entità (direttamente o come tiratore di un proiettile). */
    private Player resolvePlayer(Entity entity) {
        if (entity instanceof Player p) return p;
        if (entity instanceof Projectile projectile && projectile.getShooter() instanceof Player shooter) return shooter;
        // Animali addomesticati (es. lupi): conta il loro padrone
        if (entity instanceof Tameable tameable && tameable.getOwner() instanceof Player owner) return owner;
        return null;
    }

    private boolean isExplosionCause(EntityDamageEvent.DamageCause cause) {
        return cause == EntityDamageEvent.DamageCause.ENTITY_EXPLOSION
                || cause == EntityDamageEvent.DamageCause.BLOCK_EXPLOSION;
    }

    private void denyBuild(Player player) {
        player.sendMessage(plugin.getConfigManager().getMessage("cannot-build"));
        plugin.playSound(player, Sound.ENTITY_VILLAGER_NO);
    }
}
