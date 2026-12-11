package me.siryq.onlyclaim;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;

import java.util.Set;

/**
 * Ricerca di punti sicuri dove teletrasportare un giocatore (usato da RTP e /oc home).
 */
public final class SafeLocation {

    /** Blocchi su cui non far mai atterrare il giocatore. */
    private static final Set<Material> UNSAFE_GROUND = Set.of(
            Material.LAVA, Material.WATER, Material.MAGMA_BLOCK, Material.CACTUS,
            Material.FIRE, Material.SOUL_FIRE, Material.CAMPFIRE, Material.SOUL_CAMPFIRE,
            Material.POWDER_SNOW, Material.SWEET_BERRY_BUSH, Material.POINTED_DRIPSTONE
    );

    /** Nel Nether si cerca sotto il tetto di bedrock. */
    private static final int NETHER_MAX_Y = 120;

    private SafeLocation() { }

    /**
     * Punto sicuro nella colonna (x, z): pavimento solido e due blocchi liberi sopra.
     * Nel Nether si cerca sotto il tetto, negli altri mondi sulla superficie.
     *
     * @return la posizione (centrata nel blocco, ai piedi del giocatore) o null se la colonna non è sicura
     */
    public static Location findInColumn(World world, int x, int z) {
        if (!world.getWorldBorder().isInside(new Location(world, x, 0, z))) return null;

        if (world.getEnvironment() == World.Environment.NETHER) {
            for (int y = NETHER_MAX_Y; y > world.getMinHeight() + 1; y--) {
                if (isSafe(world, x, y, z)) return new Location(world, x + 0.5, y + 1, z + 0.5);
            }
            return null;
        }

        int y = world.getHighestBlockYAt(x, z);
        return isSafe(world, x, y, z) ? new Location(world, x + 0.5, y + 1, z + 0.5) : null;
    }

    /** Il blocco a 'y' è un pavimento sicuro e i due blocchi sopra sono liberi. */
    private static boolean isSafe(World world, int x, int y, int z) {
        Block ground = world.getBlockAt(x, y, z);
        Block feet = ground.getRelative(0, 1, 0);
        Block head = ground.getRelative(0, 2, 0);

        return ground.getType().isSolid()
                && !UNSAFE_GROUND.contains(ground.getType())
                && feet.isPassable() && !feet.isLiquid() && !UNSAFE_GROUND.contains(feet.getType())
                && head.isPassable() && !head.isLiquid();
    }
}
