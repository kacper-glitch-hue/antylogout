package pl.antylogout;

import org.bukkit.Location;

import java.util.Set;

/** Odseparowane od WorldGuarda, zeby plugin dzialal tez bez niego. */
interface RegionChecker {
    boolean isBlocked(Location loc, Set<String> regionIds);
}
