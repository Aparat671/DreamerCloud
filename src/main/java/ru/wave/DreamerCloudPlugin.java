package ru.wave;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.util.*;

public final class DreamerCloudPlugin extends JavaPlugin implements Listener {

    private NamespacedKey dreamKey;
    private final Map<UUID, Long> cooldowns = new HashMap<>();
    private final Map<UUID, BukkitTask> flights = new HashMap<>();

    private static final double DAMAGE = 15.0;       // 15 HP = 7,5 сердец
    private static final long COOLDOWN_MS = 30_000;  // 30 секунд
    private static final int SEARCH_RADIUS = 15;     // где ищем ближайшего игрока
    private static final int RISE = 10;              // высота выброса вверх
    private static final int BOOM_RADIUS = 4;        // радиус взрыва облака

    @Override
    public void onEnable() {
        dreamKey = new NamespacedKey(this, "dreamer_cloud");
        getServer().getPluginManager().registerEvents(this, this);

        Objects.requireNonNull(getCommand("dreamercloud")).setExecutor((sender, cmd, label, args) -> {
            if (args.length == 1 && args[0].equalsIgnoreCase("give") && sender instanceof Player p) {
                p.getInventory().addItem(createScroll());
                p.sendMessage(ChatColor.AQUA + "Вы получили свиток «Облако мечтателя»!");
                return true;
            }
            sender.sendMessage(ChatColor.YELLOW + "Использование: /dreamercloud give");
            return true;
        });
    }

    private ItemStack createScroll() {
        ItemStack item = new ItemStack(Material.PAPER);
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(ChatColor.AQUA + "" + ChatColor.BOLD + "Облако мечтателя");
        meta.setLore(Arrays.asList(
                ChatColor.GRAY + "ПКМ - облако подхватит ближайшего игрока",
                ChatColor.GRAY + "и выбросит его на " + RISE + " блоков вверх.",
                ChatColor.GRAY + "На падении облако лопнет.",
                ChatColor.GRAY + "Урон: 15 HP. Перезарядка: 30 сек."
        ));
        meta.getPersistentDataContainer().set(dreamKey, PersistentDataType.BYTE, (byte) 1);
        item.setItemMeta(meta);
        return item;
    }

    @EventHandler
    public void onUse(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) return;
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;

        ItemStack item = e.getItem();
        if (item == null || !item.hasItemMeta()) return;
        if (!item.getItemMeta().getPersistentDataContainer().has(dreamKey, PersistentDataType.BYTE)) return;

        e.setCancelled(true);
        Player caster = e.getPlayer();

        long now = System.currentTimeMillis();
        long last = cooldowns.getOrDefault(caster.getUniqueId(), 0L);
        if (now - last < COOLDOWN_MS) {
            long left = (COOLDOWN_MS - (now - last)) / 1000 + 1;
            caster.sendMessage(ChatColor.RED + "Облако мечтателя еще не готово! Осталось " + left + " сек.");
            return;
        }

        Player target = null;
        double best = Double.MAX_VALUE;
        for (Player other : caster.getWorld().getPlayers()) {
            if (other.equals(caster) || !other.isOnline() || other.isDead()) continue;
            double d = other.getLocation().distance(caster.getLocation());
            if (d < SEARCH_RADIUS && d < best) {
                best = d;
                target = other;
            }
        }
        if (target == null) {
            caster.sendMessage(ChatColor.RED + "Поблизости нет игроков!");
            return;
        }
        if (flights.containsKey(target.getUniqueId())) {
            caster.sendMessage(ChatColor.RED + "Этот игрок уже летит в облаке мечтателя!");
            return;
        }

        cooldowns.put(caster.getUniqueId(), now);
        caster.sendMessage(ChatColor.AQUA + "Облако мечтателя подхватило " + target.getName() + "!");
        target.sendMessage(ChatColor.AQUA + "Вас подхватило облако мечтателя!");

        // Сначала гасим облако: тянем игрока к кастеру четыре тика
        final Player caught = target;
        final Location anchor = caster.getLocation().clone();

        final int[] suck = {0};
        BukkitTask[] suckRef = new BukkitTask[1];
        suckRef[0] = getServer().getScheduler().runTaskTimer(this, () -> {
            suck[0]++;
            if (!caught.isOnline()) { suckRef[0].cancel(); return; }
            if (suck[0] > 4) { suckRef[0].cancel(); return; }
            Vector pull = anchor.toVector().subtract(caught.getLocation().toVector());
            if (pull.lengthSquared() > 0.01) {
                pull.normalize().multiply(0.6);
                pull.setY(0.2);
                caught.setVelocity(pull);
            }
            caught.getWorld().spawnParticle(Particle.CLOUD, caught.getLocation(), 8, 0.3, 0.3, 0.3, 0.02);
        }, 1L, 1L);

        // Через 5 тиков подбрасываем вверх и запускаем слежение за полётом
        getServer().getScheduler().runTaskLater(this, () -> {
            if (!caught.isOnline()) return;
            caught.setVelocity(new Vector(0, 2.0, 0));
            caught.getWorld().spawnParticle(Particle.CLOUD, caught.getLocation(), 30, 0.5, 0.5, 0.5, 0.1);
            caught.getWorld().playSound(caught.getLocation(), Sound.ENTITY_ENDER_DRAGON_FLAP, 1f, 1.2f);

            Location start = caught.getLocation().clone();
            final long[] ticks = {0};
            BukkitTask[] watch = new BukkitTask[1];
            watch[0] = getServer().getScheduler().runTaskTimer(this, () -> {
                ticks[0] += 2;
                if (!caught.isOnline() || caught.isDead()) { watch[0].cancel(); return; }

                caught.getWorld().spawnParticle(Particle.CLOUD, caught.getLocation(), 10, 0.6, 0.6, 0.6, 0.05);

                double risen = caught.getLocation().getY() - start.getY();
                boolean startedFalling = caught.getVelocity().getY() <= 0.05 && risen > 2;
                boolean timeout = ticks[0] > 120;
                if (startedFalling || timeout) {
                    watch[0].cancel();
                    explode(caught, caster);
                }
            }, 4L, 2L);
            flights.put(caught.getUniqueId(), watch[0]);
        }, 5L);
    }

    private void explode(Player target, Player caster) {
        flights.remove(target.getUniqueId());
        Location loc = target.getLocation();
        World w = loc.getWorld();

        w.playSound(loc, Sound.ENTITY_GENERIC_EXPLODE, 2f, 0.8f);
        w.spawnParticle(Particle.EXPLOSION_EMITTER, loc, 1, 0, 0, 0, 0);
        w.spawnParticle(Particle.CLOUD, loc, 100, 2.5, 1.5, 2.5, 0.2);

        // Основной урон - игроку, которого поймало облако
        target.damage(DAMAGE, caster);
        target.setFallDistance(0);
        target.setVelocity(new Vector(0, 0.6, 0));

        // Соседей в радиусе тоже накрывает
        for (Player other : w.getPlayers()) {
            if (other.equals(target) || !other.isOnline()) continue;
            if (other.getLocation().distance(loc) <= BOOM_RADIUS) {
                other.damage(DAMAGE, caster);
            }
        }
    }
}
