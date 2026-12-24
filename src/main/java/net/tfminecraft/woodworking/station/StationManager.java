package net.tfminecraft.woodworking.station;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import dev.lone.itemsadder.api.Events.FurnitureBreakEvent;
import io.lumine.mythic.lib.api.item.NBTItem;
import net.tfminecraft.tlibs.TLibs;
import net.tfminecraft.tlibs.feedback.Arg;
import net.tfminecraft.tlibs.objects.utils.IntCounter;
import net.tfminecraft.woodworking.Texts;
import net.tfminecraft.woodworking.cache.Cache;
import net.tfminecraft.woodworking.command.Permissions;
import net.tfminecraft.woodworking.database.StationStore;
import net.tfminecraft.woodworking.gui.InventoryManager;
import net.tfminecraft.woodworking.hit.CraftingHit;
import net.tfminecraft.woodworking.loader.CategoryLoader;
import net.tfminecraft.woodworking.loader.HitLoader;
import net.tfminecraft.woodworking.loader.MaterialLoader;
import net.tfminecraft.woodworking.loader.MaterialTypeLoader;
import net.tfminecraft.woodworking.loader.ProjectLoader;
import net.tfminecraft.woodworking.project.Quality;
import net.tfminecraft.woodworking.project.WoodCategory;
import net.tfminecraft.woodworking.project.WoodMaterial;
import net.tfminecraft.woodworking.project.WoodProject;
import net.tfminecraft.woodworking.utils.Log;

/**
 * In-memory stations keyed by block location, plus click and furniture-break handling.
 */
public class StationManager implements Listener {

    private static final long CLICK_COOLDOWN_MS = 200L;

    private final HashMap<Location, WoodStation> stations = new HashMap<>();
    private final HashMap<UUID, Long> clickCooldown = new HashMap<>();
    private final HashMap<UUID, WoodStation> openMenu = new HashMap<>();
    private final InventoryManager menus = new InventoryManager();
    private boolean dirty;
    private boolean restored;

    public WoodStation get(Location loc) {
        Location key = key(loc);
        if (key == null) return null;
        return stations.get(key);
    }

    /** Returns the existing station at this block, or creates an empty one. */
    public WoodStation getOrCreate(Location loc) {
        Location key = key(loc);
        if (key == null) return null;
        WoodStation station = stations.get(key);
        if (station == null) {
            station = new WoodStation(key);
            stations.put(key, station);
        }
        return station;
    }

    public void put(WoodStation station) {
        if (station == null || station.getLoc() == null) return;
        stations.put(key(station.getLoc()), station);
    }

    public WoodStation remove(Location loc) {
        Location key = key(loc);
        if (key == null) return null;
        WoodStation removed = stations.remove(key);
        if (removed != null) {
            openMenu.entrySet().removeIf(e -> e.getValue() == removed);
            StationStore.delete(key);
            markDirty();
        }
        return removed;
    }

    public Collection<WoodStation> getStations() {
        return stations.values();
    }

    public Map<Location, WoodStation> getMap() {
        return stations;
    }

    public void clear() {
        stations.clear();
        clickCooldown.clear();
        openMenu.clear();
        dirty = false;
    }

    public void markDirty() {
        dirty = true;
    }

    /** Replaces the benches in this manager with those on disk. Call after configs are loaded. */
    public void loadPersisted() {
        List<WoodStation> saved = StationStore.loadAll();
        clear();
        for (WoodStation station : saved) {
            put(station);
        }
        restored = true;
    }

    /**
     * Writes live in-progress benches and drops leftover files. Does nothing until the saved benches
     * were restored once, because a start that failed before that would delete them all.
     * @param force write even when nothing changed
     * @return false when the save did not fully reach the disk. It stays due for the next autosave.
     */
    public boolean flush(boolean force) {
        if (!restored || (!force && !dirty)) return true;
        dirty = !StationStore.saveAll(stations.values());
        return !dirty;
    }

    public boolean isWoodworkingStation(Block block) {
        if (block == null || Cache.station == null) return false;
        return TLibs.getBlockAPI().getChecker().checkBlock(block, Cache.station);
    }

    /** Drop pitch/yaw so two clicks on the same block share a key. Null world keeps xyz as-is. */
    public static Location key(Location loc) {
        if (loc == null) return null;
        if (loc.getWorld() == null) {
            return new Location(null, loc.getBlockX(), loc.getBlockY(), loc.getBlockZ());
        }
        return loc.getBlock().getLocation();
    }

    @EventHandler
    public void onInteract(PlayerInteractEvent e) {
        if (e.getHand() != org.bukkit.inventory.EquipmentSlot.HAND) return;
        if (e.getClickedBlock() == null) return;
        Action action = e.getAction();
        if (action != Action.RIGHT_CLICK_BLOCK && action != Action.LEFT_CLICK_BLOCK) return;
        if (!isWoodworkingStation(e.getClickedBlock())) return;
        Player player = e.getPlayer();
        if (!Permissions.canUse(player)) {
            e.setCancelled(true);
            if (!onCooldown(player)) {
                Permissions.tellNotSkilled(player);
                markCooldown(player);
            }
            return;
        }
        if (onCooldown(player)) return;

        if (action == Action.RIGHT_CLICK_BLOCK) {
            handleRightClick(e);
        } else {
            handleLeftClick(e);
        }
    }

    /** ItemsAdder breaks the furniture even when the tool click was cancelled, so working the bench would destroy it. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onToolBreak(FurnitureBreakEvent e) {
        if (!isStationFurniture(e)) return;
        Player breaker = e.getPlayer();
        if (breaker != null && isStationTool(breaker.getInventory().getItemInMainHand())) {
            e.setCancelled(true);
        }
    }

    /** Runs at MONITOR so a break cancelled by any other listener keeps its bench and project. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onFurnitureBreak(FurnitureBreakEvent e) {
        if (!isStationFurniture(e)) return;

        Location loc = e.getBukkitEntity().getLocation().getBlock().getLocation();
        WoodStation station = get(loc);
        if (station == null) return;

        List<ItemStack> refund = station.hasProject() ? station.cancel() : List.of();
        remove(loc);
        Player breaker = e.getPlayer();
        if (breaker != null) {
            giveOrDrop(breaker, refund);
        } else {
            dropAt(loc, refund);
        }
    }

    @EventHandler
    public void onMenuClick(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder(false) instanceof InventoryManager.Menu)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p)) return;
        if (!Permissions.requireUse(p)) {
            p.closeInventory();
            return;
        }
        ItemStack clicked = e.getCurrentItem();
        if (clicked == null || !clicked.hasItemMeta()) return;
        ItemMeta meta = clicked.getItemMeta();

        Integer page = meta.getPersistentDataContainer().get(InventoryManager.pageKey(), PersistentDataType.INTEGER);
        String categoryId = meta.getPersistentDataContainer().get(InventoryManager.categoryKey(), PersistentDataType.STRING);
        if (page != null && categoryId != null) {
            WoodCategory category = CategoryLoader.getByString(categoryId);
            if (category == null) return;
            menus.openProjects(p, category, page);
            return;
        }

        if (categoryId != null) {
            WoodCategory category = CategoryLoader.getByString(categoryId);
            if (category == null) return;
            menus.openProjects(p, category, 0);
            return;
        }

        String projectId = meta.getPersistentDataContainer().get(InventoryManager.projectKey(), PersistentDataType.STRING);
        if (projectId == null) return;
        WoodProject project = ProjectLoader.getByString(projectId);
        if (project == null) return;

        WoodStation station = openMenu.get(p.getUniqueId());
        if (station == null) {
            Texts.send(p, "bench.bench-gone");
            p.closeInventory();
            return;
        }
        if (station.hasProject()) {
            Texts.send(p, "bench.has-project");
            p.closeInventory();
            return;
        }
        station.setProject(project);
        markDirty();
        openMenu.remove(p.getUniqueId());
        p.closeInventory();
        Texts.send(p, "bench.selected", Texts.name("project", project.getName()));
        p.playSound(p.getLocation(), Sound.BLOCK_ANVIL_PLACE, 0.8f, 2f);
    }

    private void handleRightClick(PlayerInteractEvent e) {
        Player p = e.getPlayer();
        ItemStack hand = p.getInventory().getItemInMainHand();
        WoodStation existing = get(e.getClickedBlock().getLocation());

        if (existing == null || !existing.hasProject()) {
            e.setCancelled(true);
            markCooldown(p);
            WoodStation station = getOrCreate(e.getClickedBlock().getLocation());
            openMenu.put(p.getUniqueId(), station);
            menus.openCategories(p);
            return;
        }

        if (isBranding(hand)) {
            e.setCancelled(true);
            markCooldown(p);
            sendStatus(p, existing);
            return;
        }

        WoodMaterial material = matchMaterial(hand);
        if (material == null) return;

        e.setCancelled(true);
        markCooldown(p);
        existing.addMaterial(material, hand);
        consumeOne(p);
        markDirty();
        IntCounter bucket = existing.getTypes().get(material.getType());
        Texts.send(p, "bench.added", Texts.name("item", material.getName()),
                Texts.name("material", MaterialTypeLoader.display(material.getType())),
                Arg.text("current", bucket.getCurrent()), Arg.text("needed", bucket.getNeeded()));
        playWorkFx(existing.getLoc(), Material.OAK_LOG);
        p.getWorld().playSound(existing.getLoc(), Sound.ITEM_AXE_WAX_OFF, 0.7f, 2f);

    }

    private void handleLeftClick(PlayerInteractEvent e) {
        Player p = e.getPlayer();
        WoodStation station = get(e.getClickedBlock().getLocation());
        if (station == null || !station.hasProject()) return;

        ItemStack hand = p.getInventory().getItemInMainHand();
        if (hand == null || hand.getType().isAir()) return;

        if (isBranding(hand)) {
            e.setCancelled(true);
            markCooldown(p);
            if (p.isSneaking()) {
                List<ItemStack> refund = station.cancel();
                remove(station.getLoc());
                giveOrDrop(p, refund);
                Texts.send(p, "bench.cancelled");
                p.getWorld().playSound(station.getLoc(), Sound.ITEM_SHIELD_BREAK, 0.4f, 1f);
                return;
            }
            StationFeedback finish = station.canFinish();
            if (finish == StationFeedback.LACKING_ITEMS) {
                Texts.send(p, "bench.materials-missing-to-finish");
                p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 1f);
                return;
            }
            if (finish == StationFeedback.LACKING_HITS) {
                Texts.send(p, "bench.hits-missing-to-finish");
                p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 1f);
                return;
            }
            if (finish != StationFeedback.SUCCESS) {
                failCraft(p, station);
                return;
            }
            completeCraft(p, station);
            return;
        }

        CraftingHit hit = matchHit(hand);
        if (hit == null) return;

        e.setCancelled(true);
        markCooldown(p);
        StationFeedback feedback = station.hit(hit);
        if (feedback == StationFeedback.SUCCESS) {
                markDirty();
                IntCounter typeCounter = station.getHitTypes().get(hit.getType());
                Texts.send(p, "bench.worked", Texts.name("hit", hit.getName()),
                        Texts.name("group", hit.getType().getName()),
                        Arg.text("current", typeCounter.getCurrent()), Arg.text("needed", typeCounter.getNeeded()));
                playWorkFx(station.getLoc(), Material.OAK_PLANKS);
                p.getWorld().playSound(station.getLoc(), Sound.BLOCK_ANVIL_USE, 0.4f, 1f);
        } else if (feedback == StationFeedback.LACKING_ITEMS) {
                Texts.send(p, "bench.materials-missing-to-work");
                p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 1f);
        } else {
                Texts.send(p, "bench.wrong-tool");
                p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 1f);
        }
    }

    private void sendStatus(Player p, WoodStation station) {
        Texts.send(p, "status.project", Texts.name("project", station.getProject().getName()));
        for (Map.Entry<String, IntCounter> e : station.getTypes().entrySet()) {
            IntCounter c = e.getValue();
            Texts.send(p, "status.material", Texts.name("material", MaterialTypeLoader.display(e.getKey())),
                    Arg.text("current", c.getCurrent()), Arg.text("needed", c.getNeeded()));
        }
        // Like the other crafting benches: each tool with the hits done, never what it needs.
        Texts.send(p, "status.hits");
        int total = 0;
        for (CraftingHit hit : HitLoader.get().values()) {
            IntCounter c = station.getHits().get(hit);
            int done = c == null ? 0 : c.getCurrent();
            total += done;
            Texts.send(p, "status.hit", Texts.name("hit", hit.getName()), Arg.text("hits", done));
        }
        Texts.send(p, "status.total", Arg.text("hits", total));
        Texts.send(p, "status.how-to-finish");
        Texts.send(p, "status.how-to-cancel");
    }

    /** The finish percents, as goldsmithing shows them, so a ruined piece still tells how close it came. */
    private void sendPercents(Player p, WoodStation station) {
        int recipe = station.getRecipePercent();
        int hits = station.getHitPercent();
        Texts.send(p, "result.recipe", Arg.text("percent", recipe));
        Texts.send(p, "result.hits", Arg.text("percent", hits));
        Texts.send(p, "result.total", Arg.text("percent", Math.min(recipe, hits)));
    }

    private void completeCraft(Player p, WoodStation station) {
        WoodProject project = station.getProject();
        String path = project.getItem();
        ItemStack output = TLibs.getItemAPI().getCreator().getItemFromPath(path);
        if (output == null || output.getType().isAir() || (path != null && path.toLowerCase().startsWith("ia.") && output.getType() == Material.DIRT)) {
            Log.warn("Could not build output for project " + project.getId() + " (" + path + "). Station left intact.");
            Texts.sendAlways(p, "bench.not-created");
            p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 1f);
            return;
        }
        output.setAmount(1);
        Location drop = station.getLoc().clone().add(0.5, 1, 0.5);
        if (drop.getWorld() != null) {
            drop.getWorld().dropItemNaturally(drop, output);
            drop.getWorld().playSound(drop, Sound.ENTITY_PLAYER_LEVELUP, 1f, 1f);
            drop.getWorld().playSound(drop, Sound.BLOCK_ANVIL_PLACE, 1f, 1f);
            drop.getWorld().spawnParticle(Particle.LAVA, drop, 20, 0.1, 0.2, 0.1);
        }
        Quality q = station.getQuality();
        Arg quality = Texts.name("quality", q == null ? "" : q.getName());
        Texts.send(p, "result.made", Texts.name("project", project.getName()), quality);
        sendPercents(p, station);
        if (q != null) Texts.send(p, "result.quality", quality);
        station.cancel();
        remove(station.getLoc());
    }

    /** A wrong recipe or hit mix destroys the work. Deposited materials are not refunded; only the percents are shown. */
    private void failCraft(Player p, WoodStation station) {
        Texts.sendAlways(p, "result.ruined", Texts.name("project", station.getProject().getName()));
        sendPercents(p, station);
        station.cancel();
        remove(station.getLoc());
        Location loc = station.getLoc().clone().add(0.5, 1, 0.5);
        if (loc.getWorld() != null) {
            loc.getWorld().playSound(loc, Sound.ENTITY_ITEM_BREAK, 1f, 0.8f);
            loc.getWorld().spawnParticle(Particle.SMOKE, loc, 20, 0.2, 0.2, 0.2, 0.02);
        }
    }

    private boolean isBranding(ItemStack item) {
        return TLibs.getItemAPI().getChecker().checkItemWithPath(item, Cache.brandingTool);
    }

    private boolean isStationFurniture(FurnitureBreakEvent e) {
        return e.getNamespacedID() != null && e.getNamespacedID().equalsIgnoreCase(furnitureId());
    }

    /** Resolves the MMOItems TYPE.ID of a held tool to its hit, or null when it is not a hit tool. */
    private CraftingHit matchHit(ItemStack item) {
        NBTItem nbt = NBTItem.get(item);
        if (!nbt.hasType()) return null;
        return HitLoader.getByTool(nbt.getType() + "." + nbt.getString("MMOITEMS_ITEM_ID"));
    }

    /** True for the branding tool and every configured hit tool. */
    private boolean isStationTool(ItemStack item) {
        if (item == null || item.getType().isAir()) return false;
        return isBranding(item) || matchHit(item) != null;
    }

    private WoodMaterial matchMaterial(ItemStack item) {
        if (item == null || item.getType().isAir()) return null;
        for (WoodMaterial material : MaterialLoader.get().values()) {
            if (TLibs.getItemAPI().getChecker().checkItemWithPath(item, material.getPath())) {
                return material;
            }
        }
        return null;
    }

    private void consumeOne(Player p) {
        ItemStack hand = p.getInventory().getItemInMainHand();
        hand.setAmount(hand.getAmount() - 1);
    }

    private void giveOrDrop(Player p, List<ItemStack> items) {
        for (ItemStack item : items) {
            HashMap<Integer, ItemStack> leftover = p.getInventory().addItem(item);
            for (ItemStack extra : leftover.values()) {
                p.getWorld().dropItemNaturally(p.getLocation(), extra);
            }
        }
    }

    private void dropAt(Location loc, List<ItemStack> items) {
        if (loc.getWorld() == null) return;
        Location drop = loc.clone().add(0.5, 1, 0.5);
        for (ItemStack item : items) {
            loc.getWorld().dropItemNaturally(drop, item);
        }
    }

    private void playWorkFx(Location loc, Material dust) {
        if (loc.getWorld() == null) return;
        loc.getWorld().spawnParticle(
                Particle.BLOCK,
                loc.clone().add(0.5, 1, 0.5),
                20, 0.1, 0.2, 0.1,
                dust.createBlockData());
    }

    private boolean onCooldown(Player p) {
        Long until = clickCooldown.get(p.getUniqueId());
        return until != null && System.currentTimeMillis() < until;
    }

    private void markCooldown(Player p) {
        clickCooldown.put(p.getUniqueId(), System.currentTimeMillis() + CLICK_COOLDOWN_MS);
    }

    /** Strips iaf(...) wrapping from Cache.station into namespace:id. */
    public static String furnitureId() {
        String path = Cache.station;
        if (path == null) return "";
        int open = path.indexOf('(');
        int close = path.indexOf(')', open + 1);
        if (open >= 0 && close > open) {
            return path.substring(open + 1, close);
        }
        if (path.contains(":")) return path;
        return path;
    }
}
