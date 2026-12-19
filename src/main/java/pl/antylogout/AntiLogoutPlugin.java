package pl.antylogout;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class AntiLogoutPlugin extends JavaPlugin implements Listener, TabExecutor {

    private static final String ADMIN = "antylogout.admin";
    private static final String BYPASS = "antylogout.bypass";

    private final Map<UUID, Long> tagged = new HashMap<>();
    private final Map<UUID, Long> msgCooldown = new HashMap<>();
    private final Set<String> blockedRegions = new HashSet<>();
    private final Set<String> blockedCmds = new HashSet<>();
    private RegionChecker regions;

    // ================= start =================

    @Override
    public void onEnable() {
        saveDefaultConfig();
        loadSettings();

        if (Bukkit.getPluginManager().getPlugin("WorldGuard") != null) {
            try {
                regions = new WgChecker();
            } catch (Throwable t) {
                getLogger().warning("Nie udalo sie podpiac WorldGuarda: " + t.getMessage());
            }
        } else if (!blockedRegions.isEmpty()) {
            getLogger().warning("blocked-regions ustawione, ale WorldGuard nie jest zainstalowany - blokada regionow wylaczona.");
        }

        Bukkit.getPluginManager().registerEvents(this, this);
        var cmd = getCommand("antylogout");
        if (cmd != null) {
            cmd.setExecutor(this);
            cmd.setTabCompleter(this);
        }
        Bukkit.getScheduler().runTaskTimer(this, this::tick, 20L, 20L);
    }

    private void loadSettings() {
        blockedRegions.clear();
        for (String s : getConfig().getStringList("blocked-regions")) {
            blockedRegions.add(s.toLowerCase(Locale.ROOT));
        }
        blockedCmds.clear();
        for (String s : getConfig().getStringList("blocked-commands")) {
            String c = s.toLowerCase(Locale.ROOT);
            if (c.startsWith("/")) c = c.substring(1);
            blockedCmds.add(c);
        }
    }

    // ================= pomocnicze =================

    private static Component color(String raw) {
        return LegacyComponentSerializer.legacyAmpersand().deserialize(raw);
    }

    private String raw(String key) {
        return getConfig().getString("messages." + key, "");
    }

    private void send(Player p, String key, long seconds) {
        String raw = raw(key);
        if (raw.isEmpty()) return;
        p.sendMessage(color(raw.replace("%time%", String.valueOf(seconds)).replace("%player%", p.getName())));
    }

    private boolean isTagged(UUID id) {
        Long t = tagged.get(id);
        return t != null && t > System.currentTimeMillis();
    }

    private long secondsLeft(UUID id) {
        Long t = tagged.get(id);
        if (t == null) return 0;
        long left = t - System.currentTimeMillis();
        return left <= 0 ? 0 : (left + 999) / 1000;
    }

    private void tag(Player p, boolean force) {
        if (!force && p.hasPermission(BYPASS)) return;
        long dur = getConfig().getLong("combat-duration", 15);
        boolean was = isTagged(p.getUniqueId());
        tagged.put(p.getUniqueId(), System.currentTimeMillis() + dur * 1000L);
        if (!was) send(p, "tagged", dur);
    }

    // ================= zegar =================

    private void tick() {
        boolean bar = getConfig().getBoolean("actionbar", true);
        long now = System.currentTimeMillis();
        Iterator<Map.Entry<UUID, Long>> it = tagged.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, Long> en = it.next();
            Player p = Bukkit.getPlayer(en.getKey());
            if (p == null) {
                it.remove();
                continue;
            }
            long left = en.getValue() - now;
            if (left <= 0) {
                it.remove();
                send(p, "ended", 0);
                if (bar) p.sendActionBar(Component.empty());
            } else if (bar) {
                String raw = raw("actionbar");
                if (!raw.isEmpty()) {
                    p.sendActionBar(color(raw.replace("%time%", String.valueOf((left + 999) / 1000))));
                }
            }
        }
    }

    // ================= eventy =================

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent e) {
        if (!(e.getEntity() instanceof Player victim)) return;

        Player attacker = null;
        Entity d = e.getDamager();
        if (d instanceof Player direct) {
            attacker = direct;
        } else if (d instanceof Projectile proj && proj.getShooter() instanceof Player shooter) {
            attacker = shooter;
        }
        if (attacker == null || attacker.equals(victim)) return;

        tag(victim, false);
        tag(attacker, false);
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        tagged.remove(e.getEntity().getUniqueId());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        boolean wasTagged = isTagged(p.getUniqueId());
        tagged.remove(p.getUniqueId());
        msgCooldown.remove(p.getUniqueId());

        if (!wasTagged) return;
        if (!getConfig().getBoolean("kill-on-logout", true)) return;
        if (p.hasPermission(BYPASS)) return;

        PlayerQuitEvent.QuitReason reason = e.getReason();
        if (reason == PlayerQuitEvent.QuitReason.KICKED || reason == PlayerQuitEvent.QuitReason.ERRORED) return;

        String raw = raw("logout-broadcast");
        if (!raw.isEmpty()) {
            Bukkit.broadcast(color(raw.replace("%player%", p.getName())));
        }
        p.setHealth(0.0);
    }

    @EventHandler(ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        if (regions == null || blockedRegions.isEmpty()) return;
        if (!e.hasChangedBlock()) return;
        Player p = e.getPlayer();
        if (!isTagged(p.getUniqueId())) return;

        Location to = e.getTo();
        if (!regions.isBlocked(to, blockedRegions)) return;
        // jesli gracz juz jest w zablokowanym regionie, pozwol mu wyjsc
        if (regions.isBlocked(e.getFrom(), blockedRegions)) return;

        e.setCancelled(true);

        long now = System.currentTimeMillis();
        Long last = msgCooldown.get(p.getUniqueId());
        if (last == null || now - last > 1500) {
            msgCooldown.put(p.getUniqueId(), now);
            String raw = raw("region-blocked");
            if (!raw.isEmpty()) p.sendActionBar(color(raw));
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent e) {
        Player p = e.getPlayer();
        if (!isTagged(p.getUniqueId())) return;

        String msg = e.getMessage();
        if (msg.length() < 2) return;
        String first = msg.substring(1).split(" ")[0].toLowerCase(Locale.ROOT);
        int idx = first.indexOf(':');
        if (idx >= 0) first = first.substring(idx + 1);

        if (blockedCmds.contains(first)) {
            e.setCancelled(true);
            send(p, "command-blocked", secondsLeft(p.getUniqueId()));
        }
    }

    // ================= komenda =================

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!sender.hasPermission(ADMIN)) {
            String raw = raw("no-permission");
            if (!raw.isEmpty()) sender.sendMessage(color(raw));
            return true;
        }
        if (args.length == 0) {
            sender.sendMessage(Component.text("/antylogout reload | check <gracz> | clear <gracz> | tag <gracz>", NamedTextColor.YELLOW));
            return true;
        }

        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "reload" -> {
                reloadConfig();
                loadSettings();
                String raw = raw("reloaded");
                sender.sendMessage(raw.isEmpty() ? Component.text("Przeladowano.", NamedTextColor.GREEN) : color(raw));
            }
            case "check" -> {
                Player t = target(sender, args);
                if (t == null) return true;
                long s = secondsLeft(t.getUniqueId());
                sender.sendMessage(Component.text(t.getName() + (s > 0 ? " jest w walce jeszcze " + s + " s." : " nie jest w walce."),
                        NamedTextColor.YELLOW));
            }
            case "clear" -> {
                Player t = target(sender, args);
                if (t == null) return true;
                tagged.remove(t.getUniqueId());
                sender.sendMessage(Component.text("Zdjeto walke z " + t.getName() + ".", NamedTextColor.GREEN));
            }
            case "tag" -> {
                Player t = target(sender, args);
                if (t == null) return true;
                tag(t, true);
                sender.sendMessage(Component.text("Oznaczono " + t.getName() + " jako walczacego.", NamedTextColor.GREEN));
            }
            default -> sender.sendMessage(Component.text("Nieznana podkomenda.", NamedTextColor.RED));
        }
        return true;
    }

    private Player target(CommandSender sender, String[] args) {
        if (args.length < 2) {
            sender.sendMessage(Component.text("Podaj nick gracza.", NamedTextColor.RED));
            return null;
        }
        Player t = Bukkit.getPlayerExact(args[1]);
        if (t == null) sender.sendMessage(Component.text("Gracz nie jest online.", NamedTextColor.RED));
        return t;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String alias, String[] args) {
        if (!sender.hasPermission(ADMIN)) return List.of();
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            for (String s : List.of("reload", "check", "clear", "tag")) {
                if (s.startsWith(args[0].toLowerCase(Locale.ROOT))) out.add(s);
            }
        } else if (args.length == 2 && !args[0].equalsIgnoreCase("reload")) {
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (p.getName().toLowerCase(Locale.ROOT).startsWith(args[1].toLowerCase(Locale.ROOT))) out.add(p.getName());
            }
        }
        return out;
    }
}
