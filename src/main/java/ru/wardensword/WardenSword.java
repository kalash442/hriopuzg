package ru.wardensword;

import net.kyori.adventure.text.Component;
import org.bukkit.*;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.*;

public class WardenSword extends JavaPlugin implements Listener {
    private final Map<String, Long> cooldowns = new HashMap<>();
    private final Set<Entity> effects = new HashSet<>();

    @Override
    public void onEnable() {
        saveDefaultConfig();
        getServer().getPluginManager().registerEvents(this, this);
    }

    @Override
    public void onDisable() {
        effects.forEach(Entity::remove);
        effects.clear();
    }

    private static NamespacedKey key(String name) {
        return new NamespacedKey("wardensword", name);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        Player target = args.length >= 2 ? getServer().getPlayer(args[1])
                : (sender instanceof Player p ? p : null);
        if (args.length == 0 || !args[0].equalsIgnoreCase("give") || target == null) {
            sender.sendMessage(Component.text("/wardensword give [игрок]"));
            return true;
        }
        ItemStack sword = new ItemStack(Material.NETHERITE_SWORD);
        ItemMeta meta = sword.getItemMeta();
        meta.setItemModel(key("warden_sword"));
        meta.displayName(Component.text("Меч Вардена"));
        meta.lore(List.of(Component.text("ПКМ: звуковой удар"), Component.text("Shift + ПКМ: цепи")));
        meta.setUnbreakable(true);
        sword.setItemMeta(meta);
        target.getInventory().addItem(sword);
        return true;
    }

    @EventHandler
    public void onUse(PlayerInteractEvent e) {
        Action a = e.getAction();
        if (e.getHand() != EquipmentSlot.HAND) return;
        if (a != Action.RIGHT_CLICK_AIR && a != Action.RIGHT_CLICK_BLOCK) return;
        if (a == Action.RIGHT_CLICK_BLOCK && !e.getPlayer().isSneaking()
                && e.getClickedBlock().getType().isInteractable()) return;
        use(e.getPlayer());
    }

    @EventHandler
    public void onUseEntity(PlayerInteractEntityEvent e) {
        if (e.getHand() == EquipmentSlot.HAND && !e.isCancelled()) use(e.getPlayer());
    }

    private void use(Player p) {
        ItemStack item = p.getInventory().getItemInMainHand();
        if (!item.hasItemMeta() || !item.getItemMeta().hasItemModel()
                || !key("warden_sword").equals(item.getItemMeta().getItemModel())) return;
        if (p.isSneaking()) {
            LivingEntity target = findTarget(p);
            if (target == null) p.sendActionBar(Component.text("Наведись на противника"));
            else if (ready(p, "chain")) chain(p, target);
        } else if (ready(p, "sonic")) {
            sonic(p);
        }
    }

    private boolean ready(Player p, String ability) {
        String k = p.getUniqueId() + ability;
        long now = System.currentTimeMillis();
        long left = cooldowns.getOrDefault(k, 0L) - now;
        if (left > 0) {
            p.sendActionBar(Component.text("Перезарядка: " + (left / 1000 + 1) + " с"));
            return false;
        }
        cooldowns.put(k, now + getConfig().getInt(ability + ".cooldown-seconds") * 1000L);
        return true;
    }

    private boolean valid(Player owner, Entity e) {
        if (!(e instanceof LivingEntity) || e instanceof ArmorStand || e.equals(owner) || e.isDead()) return false;
        if (e instanceof Player p) {
            return owner.getWorld().getPVP() && p.getGameMode() != GameMode.CREATIVE
                    && p.getGameMode() != GameMode.SPECTATOR;
        }
        return true;
    }

    private LivingEntity findTarget(Player p) {
        Location eye = p.getEyeLocation();
        Vector dir = eye.getDirection();
        RayTraceResult hit = p.getWorld().rayTraceEntities(eye, dir, getConfig().getDouble("chain.range"),
                0.4, e -> valid(p, e));
        if (hit == null || !(hit.getHitEntity() instanceof LivingEntity target)) return null;
        double dist = hit.getHitPosition().distance(eye.toVector());
        if (p.getWorld().rayTraceBlocks(eye, dir, dist, FluidCollisionMode.NEVER, true) != null) return null;
        return target;
    }

    // ---------- эффекты из своих моделей ----------
    private ItemDisplay spawn(Location at, String model, float scale) {
        ItemStack item = new ItemStack(Material.PAPER);
        ItemMeta meta = item.getItemMeta();
        meta.setItemModel(key(model));
        item.setItemMeta(meta);
        ItemDisplay display = at.getWorld().spawn(at, ItemDisplay.class, d -> {
            d.setItemStack(item);
            d.setPersistent(false);
            d.setBrightness(new Display.Brightness(15, 15));
            d.setTeleportDuration(1);
            d.setTransformation(size(scale));
        });
        effects.add(display);
        return display;
    }

    private static Transformation size(float s) {
        return new Transformation(new Vector3f(), new Quaternionf(), new Vector3f(s, s, s), new Quaternionf());
    }

    private void grow(ItemDisplay d, float scale, int ticks) {
        getServer().getScheduler().runTaskLater(this, () -> {
            if (!d.isValid()) return;
            d.setInterpolationDelay(0);
            d.setInterpolationDuration(ticks);
            d.setTransformation(size(scale));
        }, 2L);
    }

    private void remove(Entity e) {
        effects.remove(e);
        e.remove();
    }

    // ---------- ПКМ: звуковой удар ----------
    private void sonic(Player p) {
        Location start = p.getEyeLocation().subtract(0, 0.3, 0);
        Vector dir = start.getDirection().normalize();
        World w = p.getWorld();
        double range = getConfig().getDouble("sonic.range");
        double damage = getConfig().getDouble("sonic.damage");
        Set<UUID> hit = new HashSet<>();
        w.playSound(start, Sound.ENTITY_WARDEN_SONIC_BOOM, 2f, 1f);
        ItemDisplay bolt = spawn(start.clone().add(dir), "sonic_core", 1f);

        new BukkitRunnable() {
            double dist = 1;

            @Override
            public void run() {
                Location at = start.clone().add(dir.clone().multiply(dist));
                if (dist > range || !at.getBlock().isPassable()) {
                    remove(bolt);
                    cancel();
                    return;
                }
                bolt.teleport(at);
                ItemDisplay ring = spawn(at, "sonic_ring", 0.3f);
                grow(ring, 1.6f, 7);
                getServer().getScheduler().runTaskLater(WardenSword.this, () -> remove(ring), 11L);
                for (Entity e : w.getNearbyEntities(at, 1.2, 1.5, 1.2)) {
                    if (!valid(p, e) || !hit.add(e.getUniqueId())) continue;
                    LivingEntity t = (LivingEntity) e;
                    double before = t.getHealth() + t.getAbsorptionAmount();
                    t.damage(damage, p);
                    if (t.getHealth() + t.getAbsorptionAmount() < before) {
                        t.setVelocity(dir.clone().multiply(1.2).setY(0.4));
                    }
                }
                dist += 1.5;
            }
        }.runTaskTimer(this, 0L, 1L);
    }

    // ---------- Shift + ПКМ: цепи ----------
    private void chain(Player p, LivingEntity target) {
        World w = p.getWorld();
        List<ItemDisplay> links = new ArrayList<>();
        List<ItemDisplay> wraps = new ArrayList<>();
        w.playSound(p.getLocation(), Sound.BLOCK_CHAIN_PLACE, 2f, 0.6f);

        new BukkitRunnable() {
            int tick = 0;
            int wrapped = -1; // тик, когда цепь долетела
            double reach = 0;

            private void stop() {
                links.forEach(WardenSword.this::remove);
                wraps.forEach(WardenSword.this::remove);
                cancel();
            }

            @Override
            public void run() {
                tick++;
                if (!p.isOnline() || p.isDead() || !target.isValid() || target.isDead()
                        || target.getWorld() != w || p.getWorld() != w || tick > 80) {
                    stop();
                    return;
                }
                Location hand = p.getLocation().add(0, 1.0, 0);
                Location body = target.getLocation().add(0, target.getHeight() / 2, 0);
                Vector line = body.toVector().subtract(hand.toVector());
                double length = line.length();
                if (length > 0.1) {
                    Vector dir = line.clone().normalize();
                    reach = wrapped < 0 ? Math.min(length, reach + 1.8) : length;
                    int needed = (int) Math.ceil(reach);
                    while (links.size() < needed) links.add(spawn(hand, "chain", 1f));
                    while (links.size() > needed) remove(links.remove(links.size() - 1));
                    for (int i = 0; i < links.size(); i++) {
                        Location at = hand.clone().add(dir.clone().multiply(i + 0.5));
                        at.setDirection(dir);
                        links.get(i).teleport(at);
                    }
                }

                if (wrapped < 0) {
                    if (reach < length - 0.1) return;
                    wrapped = tick;
                    double before = target.getHealth() + target.getAbsorptionAmount();
                    target.damage(getConfig().getDouble("chain.damage"), p);
                    if (target.getHealth() + target.getAbsorptionAmount() >= before) { // урон отменён защитой
                        stop();
                        return;
                    }
                    float width = (float) Math.max(1.0, target.getWidth() * 1.5);
                    for (int i = 0; i < 3; i++) {
                        ItemDisplay wrap = spawn(body, "chain_wrap", width * 2.2f);
                        grow(wrap, width, 6);
                        wraps.add(wrap);
                    }
                    w.playSound(body, Sound.ENTITY_WARDEN_ATTACK_IMPACT, 1.5f, 1f);
                }

                for (int i = 0; i < wraps.size(); i++) {
                    Location at = target.getLocation().add(0, target.getHeight() * (0.25 + 0.25 * i), 0);
                    at.setYaw((i % 2 == 0 ? 1 : -1) * tick * 12f + i * 25);
                    at.setPitch(0);
                    wraps.get(i).teleport(at);
                }

                if (tick - wrapped < 10) { // цепи стягиваются
                    target.setVelocity(new Vector(0, 0, 0));
                    return;
                }
                if (length < 2.5 || tick - wrapped > 40) {
                    target.setVelocity(new Vector(0, 0, 0));
                    stop();
                    return;
                }
                target.setVelocity(line.normalize().multiply(-Math.min(1.1, length / 5)).add(new Vector(0, 0.08, 0)));
                target.setFallDistance(0);
                if (tick % 4 == 0) w.playSound(body, Sound.BLOCK_CHAIN_HIT, 1f, 0.8f);
            }
        }.runTaskTimer(this, 0L, 1L);
    }
}
