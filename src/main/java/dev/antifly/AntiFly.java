package dev.antifly;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.plugin.java.JavaPlugin;

public class AntiFly extends JavaPlugin implements Listener {
    @Override
    public void onEnable() {
        saveDefaultConfig();
        getServer().getPluginManager().registerEvents(this, this);
    }

    @EventHandler(ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        Player p = e.getPlayer();
        if (p.getAllowFlight() || (p.isOp() && getConfig().getBoolean("exempt-ops", true))) return;
        if (e.getFrom().getWorld() != e.getTo().getWorld()) return;

        double max = getConfig().getDouble("max-speed-blocks-per-tick", 3.0);
        if (e.getFrom().distanceSquared(e.getTo()) > max * max) e.setCancelled(true);
    }
}
