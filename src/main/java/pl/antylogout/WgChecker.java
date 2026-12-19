package pl.antylogout;

import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldguard.WorldGuard;
import com.sk89q.worldguard.protection.ApplicableRegionSet;
import com.sk89q.worldguard.protection.managers.RegionManager;
import com.sk89q.worldguard.protection.regions.ProtectedRegion;
import com.sk89q.worldguard.protection.regions.RegionContainer;
import org.bukkit.Location;

import java.util.Locale;
import java.util.Set;

final class WgChecker implements RegionChecker {

    @Override
    public boolean isBlocked(Location loc, Set<String> regionIds) {
        if (loc == null || loc.getWorld() == null) return false;
        RegionContainer container = WorldGuard.getInstance().getPlatform().getRegionContainer();
        RegionManager rm = container.get(BukkitAdapter.adapt(loc.getWorld()));
        if (rm == null) return false;
        ApplicableRegionSet set = rm.getApplicableRegions(BukkitAdapter.asBlockVector(loc));
        for (ProtectedRegion r : set) {
            if (regionIds.contains(r.getId().toLowerCase(Locale.ROOT))) return true;
        }
        return false;
    }
}
