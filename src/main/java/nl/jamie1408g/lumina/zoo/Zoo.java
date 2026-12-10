package nl.jamie1408g.lumina.zoo;

import nl.jamie1408g.lumina.LuminaPlugin;
import nl.jamie1408g.lumina.util.Menus;
import nl.jamie1408g.lumina.util.Msg;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Ageable;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityBreedEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityTransformEvent;
import org.bukkit.event.entity.PlayerLeashEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerShearEntityEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.RayTraceResult;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Zoo and petting-zoo animals (for a zoo like Blijdorp with a walk-through ocean). Staff look at
 * an animal (or a fish, dolphin, turtle...) and use /lumina zoo add <name> | <fact>. From then on
 * it can't be hurt, leashed, sheared, bred, ridden or taken, and doesn't despawn; its name floats
 * above it. Right-clicking it with an empty hand pets it (hearts, a happy sound) and shows its
 * card: name, species and the fact.
 * Every zoo animal can be petted; for a petting zoo, use baby animals (they stay babies).
 */
public final class Zoo implements Listener {

    private final LuminaPlugin plugin;
    private final NamespacedKey nameKey, factKey;
    private final Map<UUID, Long> lastPet = new HashMap<>();

    public Zoo(LuminaPlugin plugin) {
        this.plugin = plugin;
        this.nameKey = new NamespacedKey(plugin, "zoo_name");
        this.factKey = new NamespacedKey(plugin, "zoo_fact");
    }

    public boolean isZooAnimal(Entity e) {
        return e.getPersistentDataContainer().has(nameKey, PersistentDataType.STRING);
    }

    private LivingEntity lookedAt(Player p) {
        RayTraceResult hit = p.getWorld().rayTraceEntities(p.getEyeLocation(), p.getEyeLocation().getDirection(), 8, 0.4,
                e -> e instanceof LivingEntity && !(e instanceof Player));
        return hit != null && hit.getHitEntity() instanceof LivingEntity l ? l : null;
    }

    static String species(Entity e) {
        String n = e.getType().name().toLowerCase(Locale.ROOT).replace('_', ' ');
        return Character.toUpperCase(n.charAt(0)) + n.substring(1);
    }

    /** /lumina zoo add <name> | <fact> | remove | info */
    public void command(Player staff, String[] args) {
        if (args.length < 2) {
            plugin.msg().send(staff, "zoo.usage");
            return;
        }
        LivingEntity animal = lookedAt(staff);
        if (animal == null) {
            plugin.msg().send(staff, "zoo.look");
            return;
        }
        PersistentDataContainer pdc = animal.getPersistentDataContainer();
        switch (args[1].toLowerCase(Locale.ROOT)) {
            case "add" -> {
                String rest = args.length >= 3 ? String.join(" ", java.util.Arrays.copyOfRange(args, 2, args.length)) : "";
                String[] parts = rest.split("\\|", 2);
                String name = Menus.clean(parts[0]);
                if (name.isEmpty()) {
                    name = species(animal);
                }
                String fact = parts.length > 1 ? Menus.clean(parts[1]) : "";
                pdc.set(nameKey, PersistentDataType.STRING, name);
                pdc.set(factKey, PersistentDataType.STRING, fact);
                animal.setInvulnerable(true);
                animal.setPersistent(true);
                animal.setRemoveWhenFarAway(false);
                animal.setCustomName(Msg.color("&a" + name));
                animal.setCustomNameVisible(true);
                if (animal instanceof Ageable a && !a.isAdult()) {
                    a.setAgeLock(true); // a baby stays a baby (petting zoo)
                }
                plugin.msg().send(staff, "zoo.added", "name", name, "species", species(animal));
            }
            case "remove" -> {
                if (!isZooAnimal(animal)) {
                    plugin.msg().send(staff, "zoo.not-zoo");
                    return;
                }
                pdc.remove(nameKey);
                pdc.remove(factKey);
                animal.setInvulnerable(false);
                animal.setCustomNameVisible(false);
                animal.setCustomName(null);
                plugin.msg().send(staff, "zoo.removed");
            }
            case "info" -> {
                if (!isZooAnimal(animal)) {
                    plugin.msg().send(staff, "zoo.not-zoo");
                    return;
                }
                card(staff, animal);
            }
            default -> plugin.msg().send(staff, "zoo.usage");
        }
    }

    private void card(Player p, Entity animal) {
        PersistentDataContainer pdc = animal.getPersistentDataContainer();
        String fact = pdc.getOrDefault(factKey, PersistentDataType.STRING, "");
        plugin.msg().send(p, fact.isEmpty() ? "zoo.card-nofact" : "zoo.card", "name",
                pdc.getOrDefault(nameKey, PersistentDataType.STRING, "?"), "species", species(animal), "fact", fact);
    }

    /** Petting: empty hand, right-click. Anything else on a zoo animal (food, leads, shears, saddles, riding) is stopped. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInteract(PlayerInteractEntityEvent event) {
        Entity e = event.getRightClicked();
        if (!isZooAnimal(e)) {
            return;
        }
        event.setCancelled(true);
        if (event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        Player p = event.getPlayer();
        long now = System.currentTimeMillis();
        Long before = lastPet.get(p.getUniqueId());
        if (before != null && now - before < 1500) {
            return;
        }
        lastPet.put(p.getUniqueId(), now);
        if (p.getInventory().getItemInMainHand().getType().isAir()) {
            e.getWorld().spawnParticle(Particle.HEART, e.getLocation().add(0, e.getHeight() + 0.3, 0), 4, 0.3, 0.2, 0.3, 0);
            Sound sound = happySound(e);
            if (sound != null) {
                e.getWorld().playSound(e.getLocation(), sound, 0.8f, 1.1f);
            }
            plugin.msg().actionBar(p, "zoo.petted", "name",
                    e.getPersistentDataContainer().getOrDefault(nameKey, PersistentDataType.STRING, "?"));
        }
        card(p, e);
    }

    private static Sound happySound(Entity e) {
        return switch (e.getType()) {
            case CAT -> Sound.ENTITY_CAT_PURR;
            case SHEEP -> Sound.ENTITY_SHEEP_AMBIENT;
            case GOAT -> Sound.ENTITY_GOAT_AMBIENT;
            case RABBIT -> Sound.ENTITY_RABBIT_AMBIENT;
            case FOX -> Sound.ENTITY_FOX_AMBIENT;
            case PANDA -> Sound.ENTITY_PANDA_AMBIENT;
            case LLAMA, TRADER_LLAMA -> Sound.ENTITY_LLAMA_AMBIENT;
            case HORSE -> Sound.ENTITY_HORSE_AMBIENT;
            case DONKEY -> Sound.ENTITY_DONKEY_AMBIENT;
            case AXOLOTL -> Sound.ENTITY_AXOLOTL_IDLE_AIR;
            case DOLPHIN -> Sound.ENTITY_DOLPHIN_PLAY;
            case PARROT -> Sound.ENTITY_PARROT_AMBIENT;
            case CAMEL -> Sound.ENTITY_CAMEL_AMBIENT;
            case FROG -> Sound.ENTITY_FROG_AMBIENT;
            case SNIFFER -> Sound.ENTITY_SNIFFER_HAPPY;
            default -> Sound.ENTITY_EXPERIENCE_ORB_PICKUP;
        };
    }

    @EventHandler(ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        if (isZooAnimal(event.getEntity())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onLeash(PlayerLeashEntityEvent event) {
        if (isZooAnimal(event.getEntity())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onShear(PlayerShearEntityEvent event) {
        if (isZooAnimal(event.getEntity())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onBreed(EntityBreedEvent event) {
        if (isZooAnimal(event.getMother()) || isZooAnimal(event.getFather())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onTransform(EntityTransformEvent event) {
        if (isZooAnimal(event.getEntity())) {
            event.setCancelled(true);
        }
    }
}
