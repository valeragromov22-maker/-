package ru.loomhammer;

import io.papermc.paper.entity.TeleportFlag;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Vector;

import java.util.*;

public class LoomHammer extends JavaPlugin implements Listener {

    private static class Ride {
        ArmorStand stand;
        List<BlockDisplay> displays = new ArrayList<>();
        List<Vector> offsets = new ArrayList<>();
        long lastShot = 0;
        int age = 0;
        boolean flying;
    }

    private static final BlockFace[] DIRS = {
            BlockFace.UP, BlockFace.DOWN, BlockFace.NORTH,
            BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST
    };
    private static final BlockFace[] AXES = {BlockFace.UP, BlockFace.EAST, BlockFace.SOUTH};

    private final Map<UUID, Ride> rides = new HashMap<>();
    private WGHook wg;
    private NamespacedKey projKey;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        projKey = new NamespacedKey(this, "hammer_shot");
        if (getServer().getPluginManager().getPlugin("WorldGuard") != null) {
            wg = new WGHook();
            getLogger().info("WorldGuard найден - регионы защищены от взрывов.");
        } else {
            getLogger().warning("WorldGuard не найден - защита регионов НЕ работает!");
        }
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getScheduler().runTaskTimer(this, this::tick, 1L, 1L);
    }

    @Override
    public void onDisable() {
        for (Ride r : new ArrayList<>(rides.values())) cleanup(r);
        rides.clear();
    }

    private String msg(String path) {
        return ChatColor.translateAlternateColorCodes('&', getConfig().getString(path, ""));
    }

    private boolean prot(Location loc) {
        return wg != null && wg.isProtected(loc);
    }

    // ---------- посадка и стрельба ----------

    @EventHandler
    public void onInteract(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) return;
        Player p = e.getPlayer();
        Action a = e.getAction();
        Ride r = rides.get(p.getUniqueId());

        if (r != null) {
            e.setCancelled(true);
            if (a != Action.PHYSICAL) shoot(p, r);
            return;
        }

        if (a != Action.RIGHT_CLICK_BLOCK || !p.isSneaking()) return;
        if (!p.getInventory().getItemInMainHand().getType().isAir()) return;
        if (!p.hasPermission("loomhammer.use")) return;
        if (e.getClickedBlock() == null) return;
        tryMount(p, e.getClickedBlock());
    }

    /** F (смена рук) - стоять на месте / лететь. */
    @EventHandler
    public void onSwap(PlayerSwapHandItemsEvent e) {
        Ride r = rides.get(e.getPlayer().getUniqueId());
        if (r == null) return;
        e.setCancelled(true);
        r.flying = !r.flying;
        e.getPlayer().sendActionBar(r.flying
                ? Component.text("Полёт", NamedTextColor.GREEN)
                : Component.text("Стоим на месте", NamedTextColor.YELLOW));
    }

    /** Собирает связную (по граням) группу блоков одного материала. null если слишком большая. */
    private Set<Block> flood(Block start, Material m, int cap) {
        Set<Block> seen = new HashSet<>();
        Deque<Block> q = new ArrayDeque<>();
        seen.add(start);
        q.add(start);
        while (!q.isEmpty()) {
            Block b = q.poll();
            for (BlockFace f : DIRS) {
                Block n = b.getRelative(f);
                if (n.getType() == m && seen.add(n)) {
                    if (seen.size() > cap) return null;
                    q.add(n);
                }
            }
        }
        return seen;
    }

    private void tryMount(Player p, Block clicked) {
        Material m = clicked.getType();
        if (m.isAir()) return;

        int minH = getConfig().getInt("min-shaft-height", 3);
        int maxH = getConfig().getInt("max-shaft-height", 12);

        Set<Block> set = flood(clicked, m, maxH + 3);
        if (set == null) return;
        int h = set.size() - 3;
        if (h < minH || h > maxH) return;

        for (Block b : set) {
            for (BlockFace d : DIRS) {
                // ствол от основания b в направлении d длиной h
                boolean ok = true;
                for (int k = 1; k <= h; k++) {
                    if (!set.contains(b.getRelative(d, k))) { ok = false; break; }
                }
                if (!ok) continue;

                for (BlockFace a : AXES) {
                    // перекладина перпендикулярна стволу
                    int dot = a.getModX() * d.getModX() + a.getModY() * d.getModY() + a.getModZ() * d.getModZ();
                    if (dot != 0) continue;
                    Block left = b.getRelative(a);
                    Block right = b.getRelative(a.getOppositeFace());
                    if (!set.contains(left) || !set.contains(right)) continue;

                    // размер множества точно равен 3 + h, значит форма - ровно "молоток"
                    Block seatBlock;
                    if (d == BlockFace.UP) seatBlock = b.getRelative(d, h);
                    else if (d == BlockFace.DOWN) seatBlock = b;
                    else seatBlock = b.getRelative(d, (h + 1) / 2);

                    if (!p.hasPermission("loomhammer.bypass")) {
                        for (Block bl : set) {
                            if (prot(bl.getLocation())) {
                                p.sendMessage(msg("no-build-message"));
                                return;
                            }
                        }
                    }
                    mount(p, m, seatBlock, set);
                    return;
                }
            }
        }
    }

    private void mount(Player p, Material m, Block seatBlock, Set<Block> blocks) {
        World w = seatBlock.getWorld();
        Location seat = new Location(w, seatBlock.getX() + 0.5, seatBlock.getY() + 1, seatBlock.getZ() + 0.5);

        Ride r = new Ride();
        r.flying = getConfig().getBoolean("start-flying", false);
        r.stand = w.spawn(seat, ArmorStand.class, s -> {
            s.setInvisible(true);
            s.setGravity(false);
            s.setMarker(true);
            s.setSilent(true);
            s.setInvulnerable(true);
        });

        for (Block bl : blocks) {
            Vector off = new Vector(bl.getX() - seat.getX(), bl.getY() - seat.getY(), bl.getZ() - seat.getZ());
            Location dl = seat.clone().add(off);
            dl.setYaw(0);
            dl.setPitch(0);
            BlockDisplay d = w.spawn(dl, BlockDisplay.class, bd -> {
                bd.setBlock(m.createBlockData());
                bd.setTeleportDuration(1);
            });
            r.displays.add(d);
            r.offsets.add(off);
        }

        for (Block bl : blocks) bl.setType(Material.AIR);

        r.stand.addPassenger(p);
        rides.put(p.getUniqueId(), r);
        p.sendMessage(ChatColor.GREEN + "Вы сели! F - стоять/лететь, ЛКМ/ПКМ - огонь, Shift - слезть.");
    }

    private void shoot(Player p, Ride r) {
        long now = System.currentTimeMillis();
        if (now - r.lastShot < getConfig().getLong("cooldown-ms", 600)) return;
        r.lastShot = now;

        Vector dir = p.getEyeLocation().getDirection().normalize();
        Location from = p.getEyeLocation().add(dir.clone().multiply(1.5));
        p.getWorld().spawn(from, Snowball.class, sb -> {
            sb.setShooter(p);
            sb.setVelocity(dir.clone().multiply(2.5));
            sb.getPersistentDataContainer().set(projKey, PersistentDataType.BYTE, (byte) 1);
        });
        p.getWorld().playSound(from, Sound.ENTITY_SNOWBALL_THROW, 1f, 0.6f);
        p.getWorld().spawnParticle(Particle.CLOUD, from, 8, 0.2, 0.2, 0.2, 0.02);
    }

    // ---------- попадание снаряда ----------

    @EventHandler
    public void onHit(ProjectileHitEvent e) {
        if (!(e.getEntity() instanceof Snowball s)) return;
        if (!s.getPersistentDataContainer().has(projKey, PersistentDataType.BYTE)) return;

        Location loc;
        if (e.getHitBlock() != null) {
            loc = e.getHitBlock().getLocation().add(0.5, 0.5, 0.5);
        } else if (e.getHitEntity() != null) {
            loc = e.getHitEntity().getLocation();
        } else {
            loc = s.getLocation();
        }

        Player shooter = (s.getShooter() instanceof Player pl) ? pl : null;
        boolean bypass = shooter != null && shooter.hasPermission("loomhammer.bypass");

        if (!bypass && prot(loc)) {
            if (shooter != null) shooter.sendMessage(msg("region-message"));
            loc.getWorld().spawnParticle(Particle.CLOUD, loc, 15, 0.3, 0.3, 0.3, 0.02);
            return;
        }

        explode(loc, shooter, bypass);
    }

    private void explode(Location c, Player shooter, boolean bypass) {
        World w = c.getWorld();
        int r = getConfig().getInt("explosion-radius", 4);

        for (int x = -r; x <= r; x++) {
            for (int y = -r; y <= r; y++) {
                for (int z = -r; z <= r; z++) {
                    if (x * x + y * y + z * z > r * r) continue;
                    Block b = w.getBlockAt(c.getBlockX() + x, c.getBlockY() + y, c.getBlockZ() + z);
                    Material t = b.getType();
                    if (t.isAir() || t.getHardness() < 0) continue; // бедрок и т.п.
                    if (!bypass && prot(b.getLocation())) continue;
                    b.setType(Material.AIR);
                }
            }
        }
        w.spawnParticle(Particle.CLOUD, c, 60, r / 2.0, r / 2.0, r / 2.0, 0.05);
        w.playSound(c, Sound.ENTITY_GENERIC_EXPLODE, 1.5f, 1f);

        // поджог области
        if (getConfig().getBoolean("fire-enabled", true)) {
            int fr = getConfig().getInt("fire-radius", 5);
            double chance = getConfig().getDouble("fire-chance", 0.35);
            Random rnd = new Random();
            for (int x = -fr; x <= fr; x++) {
                for (int y = -fr; y <= fr; y++) {
                    for (int z = -fr; z <= fr; z++) {
                        if (x * x + y * y + z * z > fr * fr) continue;
                        if (rnd.nextDouble() > chance) continue;
                        Block b = w.getBlockAt(c.getBlockX() + x, c.getBlockY() + y, c.getBlockZ() + z);
                        if (!b.getType().isAir()) continue;
                        if (!b.getRelative(BlockFace.DOWN).getType().isSolid()) continue;
                        if (!bypass && prot(b.getLocation())) continue;
                        b.setType(Material.FIRE);
                    }
                }
            }
            w.playSound(c, Sound.ITEM_FIRECHARGE_USE, 1f, 1f);
        }

        // урон игрокам
        double dr = getConfig().getDouble("damage-radius", 5);
        double max = getConfig().getDouble("max-damage", 12);
        boolean self = getConfig().getBoolean("self-damage", false);
        for (Entity en : w.getNearbyEntities(c, dr, dr, dr)) {
            if (!(en instanceof Player v)) continue;
            if (v.equals(shooter) && !self) continue;
            if (v.getGameMode() == GameMode.CREATIVE || v.getGameMode() == GameMode.SPECTATOR) continue;
            if (!bypass && prot(v.getLocation())) continue; // игроки в регионах не страдают
            Location vl = v.getLocation().add(0, 1, 0);
            double dist = vl.distance(c);
            if (dist > dr) continue;
            double dmg = Math.max(1.0, max * (1.0 - dist / dr));
            if (shooter != null) v.damage(dmg, shooter); else v.damage(dmg);
            if (getConfig().getBoolean("fire-enabled", true) && getConfig().getBoolean("fire-players", true)) {
                v.setFireTicks(getConfig().getInt("fire-players-ticks", 80));
            }
            Vector kb = vl.toVector().subtract(c.toVector());
            if (kb.lengthSquared() > 0.0001) v.setVelocity(v.getVelocity().add(kb.normalize().multiply(0.6).setY(0.4)));
        }
    }

    // ---------- полёт ----------

    private void tick() {
        double speed = getConfig().getDouble("speed", 0.5);

        for (Iterator<Map.Entry<UUID, Ride>> it = rides.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<UUID, Ride> en = it.next();
            Player p = Bukkit.getPlayer(en.getKey());
            Ride r = en.getValue();
            r.age++;

            if (p == null || !p.isOnline() || !r.stand.isValid()
                    || (r.age > 3 && !r.stand.getPassengers().contains(p))) {
                cleanup(r);
                it.remove();
                continue;
            }

            if (!r.flying) continue;

            Location cur = r.stand.getLocation();
            Vector dir = p.getLocation().getDirection().normalize();
            Location next = cur.clone().add(dir.clone().multiply(speed));
            next.setYaw(0);
            next.setPitch(0);

            // не пролетаем сквозь блоки: проверяем каждый блок конструкции
            boolean blocked = next.getBlock().getType().isSolid();
            if (!blocked) {
                for (Vector off : r.offsets) {
                    Location t = next.clone().add(off);
                    if (!t.getBlock().isPassable()) { blocked = true; break; }
                }
            }
            if (blocked) continue;

            r.stand.teleport(next, TeleportFlag.EntityState.RETAIN_PASSENGERS);

            for (int i = 0; i < r.displays.size(); i++) {
                BlockDisplay d = r.displays.get(i);
                if (!d.isValid()) continue;
                Location dl = next.clone().add(r.offsets.get(i));
                dl.setYaw(0);
                dl.setPitch(0);
                d.teleport(dl);
            }
        }
    }

    private void cleanup(Ride r) {
        for (BlockDisplay d : r.displays) if (d.isValid()) d.remove();
        if (r.stand != null && r.stand.isValid()) r.stand.remove();
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Ride r = rides.remove(e.getPlayer().getUniqueId());
        if (r != null) cleanup(r);
    }
}
