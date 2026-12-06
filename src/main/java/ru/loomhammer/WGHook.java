package ru.loomhammer;

import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldguard.WorldGuard;
import com.sk89q.worldguard.protection.regions.RegionContainer;
import com.sk89q.worldguard.protection.regions.RegionQuery;
import org.bukkit.Location;

/** Обёртка над WorldGuard. Класс грузится только если WorldGuard установлен. */
public class WGHook {

    private final RegionContainer container = WorldGuard.getInstance().getPlatform().getRegionContainer();

    /** true - в этой точке есть хотя бы один регион. */
    public boolean isProtected(Location loc) {
        RegionQuery query = container.createQuery();
        return query.getApplicableRegions(BukkitAdapter.adapt(loc)).size() > 0;
    }
}
