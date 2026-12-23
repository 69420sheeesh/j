package dev.antifly;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Boat;
import org.bukkit.entity.Player;
import org.bukkit.entity.Shulker;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerVelocityEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.BoundingBox;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public class AntiFly extends JavaPlugin implements Listener {
    private static final int GRACE_TICKS = 60;

    private static class State {
        Location last, safe;
        double takeoffY;
        int airTicks, hoverTicks, grace;
    }

    private final Map<UUID, State> states = new HashMap<>();
    private int maxAirTicks;
    private boolean exemptOps;
    private double maxSpeed;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        maxAirTicks = getConfig().getInt("max-air-seconds", 3) * 20;
        exemptOps = getConfig().getBoolean("exempt-ops", true);
        maxSpeed = getConfig().getDouble("max-speed-blocks-per-tick", 3.0);
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getScheduler().runTaskTimer(this,
                () -> getServer().getOnlinePlayers().forEach(this::check), 1L, 1L);
    }

    // Speed limit in any direction, including elytra. One move packet is normally one tick.
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        Player p = e.getPlayer();
        if (p.getAllowFlight() || (exemptOps && p.isOp())) return;
        if (e.getFrom().getWorld() != e.getTo().getWorld()) return;
        if (e.getFrom().distanceSquared(e.getTo()) <= maxSpeed * maxSpeed) return;
        e.setCancelled(true); // sends the player back to where they moved from
        getLogger().info("Rubberbanded " + p.getName() + " for speed");
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        states.remove(e.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent e) {
        states.remove(e.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onVelocity(PlayerVelocityEvent e) {
        grace(e.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        if (e.getEntity() instanceof Player p) grace(p);
    }

    private void grace(Player p) {
        states.computeIfAbsent(p.getUniqueId(), id -> new State()).grace = GRACE_TICKS;
    }

    private void check(Player p) {
        State s = states.computeIfAbsent(p.getUniqueId(), id -> new State());
        Location pos = p.getLocation();

        // New state, world change or large jump: start over
        if (s.last == null || s.last.getWorld() != pos.getWorld() || s.last.distanceSquared(pos) > 100) {
            s.safe = null;
            s.takeoffY = pos.getY();
            s.airTicks = 0;
            s.hoverTicks = 0;
            s.last = pos;
        }
        double dy = pos.getY() - s.last.getY();
        s.last = pos;

        if (p.getAllowFlight() || (exemptOps && p.isOp()) || p.isDead()) {
            reset(s, pos);
            return;
        }
        if (p.isGliding() || p.isRiptiding() || p.isInsideVehicle()
                || p.hasPotionEffect(PotionEffectType.LEVITATION)) {
            s.grace = GRACE_TICKS;
        }
        if (supported(p, s)) {
            reset(s, pos);
            return;
        }
        if (s.grace > 0) {
            s.grace--;
            s.takeoffY = pos.getY();
            s.airTicks = 0;
            s.hoverTicks = 0;
            return;
        }
        if (p.hasPotionEffect(PotionEffectType.SLOW_FALLING) && dy < 0) return;

        s.airTicks++;
        s.hoverTicks = dy > -0.08 ? s.hoverTicks + 1 : Math.max(0, s.hoverTicks - 1);

        PotionEffect jump = p.getPotionEffect(PotionEffectType.JUMP_BOOST);
        int bonus = jump == null ? 0 : 6 * (jump.getAmplifier() + 1);

        if (s.airTicks <= maxAirTicks + bonus) return;
        if (pos.getY() <= s.takeoffY - 0.5 && s.hoverTicks <= 10) return; // really falling

        Location target = s.safe != null ? s.safe.clone() : pos.clone().subtract(0, 2, 0);
        if (s.safe == null && !target.getBlock().isPassable()) target = pos.clone();
        target.setYaw(pos.getYaw());
        target.setPitch(pos.getPitch());
        p.teleport(target); // fires onTeleport, which clears the state
        getLogger().info("Rubberbanded " + p.getName() + " for flying");
    }

    // Checks the blocks and entities under the player; the client's onGround flag can be spoofed
    private boolean supported(Player p, State s) {
        if (p.isInWater() || p.isInLava() || p.isClimbing() || p.isSleeping()) return true;
        World w = p.getWorld();
        BoundingBox box = p.getBoundingBox().expand(0.05);
        boolean found = false;
        for (int x = floor(box.getMinX()); x <= floor(box.getMaxX()); x++) {
            for (int z = floor(box.getMinZ()); z <= floor(box.getMaxZ()); z++) {
                for (int y = floor(box.getMinY() - 0.55); y <= floor(box.getMaxY()); y++) {
                    Material m = w.getBlockAt(x, y, z).getType();
                    if (y <= floor(box.getMinY() + 0.1)) {
                        if (m == Material.SLIME_BLOCK || m == Material.HONEY_BLOCK
                                || m.name().endsWith("_BED")) s.grace = GRACE_TICKS;
                        if (!w.getBlockAt(x, y, z).isPassable()) found = true;
                    }
                    if (m == Material.COBWEB || m == Material.POWDER_SNOW) found = true;
                }
            }
        }
        return found || !w.getNearbyEntities(box.shift(0, -0.55, 0),
                e -> e instanceof Boat || e instanceof Shulker).isEmpty();
    }

    private void reset(State s, Location pos) {
        s.safe = pos;
        s.takeoffY = pos.getY();
        s.airTicks = 0;
        s.hoverTicks = 0;
    }

    private static int floor(double d) {
        return (int) Math.floor(d);
    }
}
