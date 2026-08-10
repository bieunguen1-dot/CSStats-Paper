package com.biu.csstats;

import org.bukkit.Bukkit;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.command.*;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerLevelChangeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.NamespacedKey;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.*;

public final class CSStatsPlugin extends JavaPlugin implements Listener, CommandExecutor, TabCompleter {
    private static final String DATA_KEY = "csstats.data";
    private final Map<UUID, Stats> stats = new HashMap<>();
    private NamespacedKey dataKey;

    @Override
    public void onEnable() {
        dataKey = new NamespacedKey(this, DATA_KEY);
        getServer().getPluginManager().registerEvents(this, this);
        PluginCommand cmd = getCommand("cs");
        if (cmd != null) {
            cmd.setExecutor(this);
            cmd.setTabCompleter(this);
        }
        for (Player p : Bukkit.getOnlinePlayers()) load(p);
        getLogger().info("CS Stats enabled.");
    }

    @Override
    public void onDisable() {
        for (Player p : Bukkit.getOnlinePlayers()) save(p);
    }

    private Stats get(Player p) {
        return stats.computeIfAbsent(p.getUniqueId(), id -> new Stats());
    }

    private int earned(Player p) {
        return Math.max(0, p.getLevel() / 5);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        load(e.getPlayer());
        syncStats(e.getPlayer());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        save(e.getPlayer());
        stats.remove(e.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onLevelChange(PlayerLevelChangeEvent e) {
        Player p = e.getPlayer();
        Bukkit.getScheduler().runTask(this, () -> {
            Stats s = get(p);
            int oldEarned = Math.max(0, e.getOldLevel() / 5);
            int newEarned = earned(p);

            if (newEarned < oldEarned) {
                int lost = oldEarned - newEarned;
                for (int i = 0; i < lost; i++) {
                    if (s.totalSpent() > 0) {
                        String removed = s.removeRandomSpentPoint();
                        p.sendMessage("§c[CS] Điểm của bạn đã bị trừ §e[-1] §c[" + removed + "]");
                    } else {
                        p.sendMessage("§c[CS] Bạn đã mất 1 điểm chưa sử dụng.");
                    }
                }
                save(p);
                syncStats(p);
            } else if (newEarned > oldEarned) {
                int gained = newEarned - oldEarned;
                p.sendMessage("§a[CS] Bạn nhận được §e+" + gained + " §ađiểm CS!");
            }
        });
    }

    private void load(Player p) {
        String raw = p.getPersistentDataContainer().get(dataKey, PersistentDataType.STRING);
        stats.put(p.getUniqueId(), Stats.fromString(raw));
        syncStats(p);
    }

    private void save(Player p) {
        Stats s = get(p);
        p.getPersistentDataContainer().set(dataKey, PersistentDataType.STRING,
                s.attack + ";" + s.defense + ";" + s.speed + ";" + s.luck);
    }

    private void syncStats(Player p) {
        Stats s = get(p);

        AttributeInstance health = p.getAttribute(Attribute.MAX_HEALTH);
        if (health != null) {
            setModifier(health, "CS Defense Health", s.defense * 1.0);
            double max = health.getValue();
            if (p.getHealth() > max) p.setHealth(max);
        }

        AttributeInstance armor = p.getAttribute(Attribute.ARMOR);
        if (armor != null) setModifier(armor, "CS Defense Armor", s.defense * 0.5);

        AttributeInstance attack = p.getAttribute(Attribute.ATTACK_DAMAGE);
        if (attack != null) setModifier(attack, "CS Attack", s.attack * 1.0);

        AttributeInstance luck = p.getAttribute(Attribute.LUCK);
        if (luck != null) setModifier(luck, "CS Luck", s.luck * 1.0);

        p.setWalkSpeed((float) Math.min(1.0, 0.2 * (1.0 + 0.05 * s.speed)));
    }

    private void setModifier(AttributeInstance inst, String name, double amount) {
        for (AttributeModifier m : new ArrayList<>(inst.getModifiers())) {
            if (m.getName().equals(name)) inst.removeModifier(m);
        }
        if (amount != 0) {
            inst.addModifier(new AttributeModifier(
                    new NamespacedKey(this, name.toLowerCase(Locale.ROOT).replace(" ", "_")),
                    amount,
                    AttributeModifier.Operation.ADD_NUMBER
            ));
        }
    }

    private boolean isOp(CommandSender sender) {
        return sender.isOp() || sender.hasPermission("csstats.admin");
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            help(sender);
            return true;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);

        if (sub.equals("stats")) {
            Player target;
            if (args.length >= 2) target = Bukkit.getPlayerExact(args[1]);
            else target = sender instanceof Player ? (Player) sender : null;

            if (target == null) {
                sender.sendMessage("§cKhông tìm thấy người chơi.");
                return true;
            }
            showStats(sender, target);
            return true;
        }

        if (sub.equals("check")) {
            if (!(sender instanceof Player p)) {
                sender.sendMessage("§cLệnh này cần người chơi.");
                return true;
            }
            Stats s = get(p);
            int available = Math.max(0, earned(p) - s.totalSpent());
            sender.sendMessage("§e[CS] §fĐiểm đã nhận: §a" + earned(p)
                    + " §f| Đã dùng: §c" + s.totalSpent()
                    + " §f| Còn lại: §b" + available);
            return true;
        }

        if (sub.equals("add")) {
            if (!(sender instanceof Player p)) return true;
            if (args.length < 3) {
                sender.sendMessage("§cDùng: /cs add <số điểm> <attack|defense|speed|luck>");
                return true;
            }
            int amount = parsePositive(sender, args[1]);
            if (amount < 0) return true;
            String stat = normalizeStat(args[2]);
            if (stat == null) {
                sender.sendMessage("§cStat phải là attack, defense, speed hoặc luck.");
                return true;
            }
            Stats s = get(p);
            int available = Math.max(0, earned(p) - s.totalSpent());
            if (amount > available) {
                sender.sendMessage("§cBạn không đủ điểm. Còn §e" + available + "§c điểm.");
                return true;
            }
            s.add(stat, amount);
            save(p);
            syncStats(p);
            sender.sendMessage("§a[CS] Đã cộng §e" + amount + " §ađiểm vào §e" + stat + "§a.");
            return true;
        }

        if (sub.equals("set")) {
            if (!isOp(sender)) {
                sender.sendMessage("§cBạn cần OP hoặc quyền csstats.admin.");
                return true;
            }
            if (args.length < 3) {
                sender.sendMessage("§cDùng: /cs set <số điểm> <attack|defense|speed|luck>");
                return true;
            }
            int amount = parsePositive(sender, args[1]);
            if (amount < 0) return true;
            String stat = normalizeStat(args[2]);
            if (stat == null) {
                sender.sendMessage("§cStat không hợp lệ.");
                return true;
            }
            if (!(sender instanceof Player p)) {
                sender.sendMessage("§cLệnh này cần người chơi.");
                return true;
            }
            Stats s = get(p);
            s.set(stat, amount);
            save(p);
            syncStats(p);
            sender.sendMessage("§a[CS] Đã set §e" + stat + " §a= §e" + amount + "§a.");
            return true;
        }

        if (sub.equals("back")) {
            if (!(sender instanceof Player p)) return true;
            Stats s = get(p);
            int refund = s.totalSpent();
            s.clear();
            save(p);
            syncStats(p);
            sender.sendMessage("§a[CS] Đã hoàn lại §e" + refund + " §ađiểm đã cộng.");
            return true;
        }

        if (sub.equals("reset")) {
            if (!(sender instanceof Player p)) return true;
            Stats s = get(p);
            s.clear();
            save(p);
            syncStats(p);
            sender.sendMessage("§a[CS] Đã reset toàn bộ stat. Điểm chưa dùng vẫn được giữ.");
            return true;
        }

        help(sender);
        return true;
    }

    private int parsePositive(CommandSender sender, String raw) {
        try {
            int n = Integer.parseInt(raw);
            if (n < 0) throw new NumberFormatException();
            return n;
        } catch (NumberFormatException ex) {
            sender.sendMessage("§cSố điểm không hợp lệ.");
            return -1;
        }
    }

    private String normalizeStat(String raw) {
        return switch (raw.toLowerCase(Locale.ROOT)) {
            case "attack", "atk" -> "attack";
            case "defense", "def", "defence" -> "defense";
            case "speed", "spd" -> "speed";
            case "luck", "lck" -> "luck";
            default -> null;
        };
    }

    private void showStats(CommandSender sender, Player p) {
        Stats s = get(p);
        sender.sendMessage("§6===== CS Stats: " + p.getName() + " =====");
        sender.sendMessage("§cAttack: §f" + s.attack);
        sender.sendMessage("§bDefense: §f" + s.defense);
        sender.sendMessage("§aSpeed: §f" + s.speed);
        sender.sendMessage("§dLuck: §f" + s.luck);
        sender.sendMessage("§eĐiểm đã nhận: §f" + earned(p));
        sender.sendMessage("§eĐiểm đã dùng: §f" + s.totalSpent());
        sender.sendMessage("§eĐiểm còn lại: §f" + Math.max(0, earned(p) - s.totalSpent()));
    }

    private void help(CommandSender sender) {
        sender.sendMessage("§6===== CS Stats =====");
        sender.sendMessage("§e/cs add <amount> <attack|defense|speed|luck>");
        sender.sendMessage("§e/cs stats [player]");
        sender.sendMessage("§e/cs check");
        sender.sendMessage("§e/cs back");
        sender.sendMessage("§e/cs reset");
        sender.sendMessage("§e/cs set <amount> <stat> §7(OP)");
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) return partial(args[0], List.of("add","set","stats","check","back","reset"));
        if (args.length == 2 && (args[0].equalsIgnoreCase("add") || args[0].equalsIgnoreCase("set")))
            return partial(args[1], List.of("1","2","5","10"));
        if (args.length == 3 && (args[0].equalsIgnoreCase("add") || args[0].equalsIgnoreCase("set")))
            return partial(args[2], List.of("attack","defense","speed","luck"));
        return Collections.emptyList();
    }

    private List<String> partial(String prefix, List<String> values) {
        List<String> out = new ArrayList<>();
        for (String v : values) if (v.startsWith(prefix.toLowerCase(Locale.ROOT))) out.add(v);
        return out;
    }

    private static final class Stats {
        int attack, defense, speed, luck;

        int totalSpent() { return attack + defense + speed + luck; }

        void add(String stat, int n) {
            switch (stat) {
                case "attack" -> attack += n;
                case "defense" -> defense += n;
                case "speed" -> speed += n;
                case "luck" -> luck += n;
            }
        }

        void set(String stat, int n) {
            switch (stat) {
                case "attack" -> attack = n;
                case "defense" -> defense = n;
                case "speed" -> speed = n;
                case "luck" -> luck = n;
            }
        }

        void clear() { attack = defense = speed = luck = 0; }

        String removeRandomSpentPoint() {
            List<String> nonzero = new ArrayList<>();
            if (attack > 0) nonzero.add("attack");
            if (defense > 0) nonzero.add("defense");
            if (speed > 0) nonzero.add("speed");
            if (luck > 0) nonzero.add("luck");
            String chosen = nonzero.get(new Random().nextInt(nonzero.size()));
            set(chosen, get(chosen) - 1);
            return chosen;
        }

        int get(String stat) {
            return switch (stat) {
                case "attack" -> attack;
                case "defense" -> defense;
                case "speed" -> speed;
                case "luck" -> luck;
                default -> 0;
            };
        }

        static Stats fromString(String raw) {
            Stats s = new Stats();
            if (raw == null || raw.isBlank()) return s;
            String[] a = raw.split(";");
            if (a.length == 4) {
                try {
                    s.attack = Math.max(0, Integer.parseInt(a[0]));
                    s.defense = Math.max(0, Integer.parseInt(a[1]));
                    s.speed = Math.max(0, Integer.parseInt(a[2]));
                    s.luck = Math.max(0, Integer.parseInt(a[3]));
                } catch (NumberFormatException ignored) {}
            }
            return s;
        }
    }
}
