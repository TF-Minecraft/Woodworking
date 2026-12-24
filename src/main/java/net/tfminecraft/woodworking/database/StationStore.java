package net.tfminecraft.woodworking.database;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.Reader;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.io.BukkitObjectInputStream;
import org.bukkit.util.io.BukkitObjectOutputStream;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import net.tfminecraft.tlibs.objects.utils.IntCounter;
import net.tfminecraft.woodworking.Woodworking;
import net.tfminecraft.woodworking.hit.CraftingHit;
import net.tfminecraft.woodworking.loader.HitLoader;
import net.tfminecraft.woodworking.loader.MaterialLoader;
import net.tfminecraft.woodworking.loader.ProjectLoader;
import net.tfminecraft.woodworking.project.WoodMaterial;
import net.tfminecraft.woodworking.project.WoodProject;
import net.tfminecraft.woodworking.station.StationManager;
import net.tfminecraft.woodworking.station.WoodStation;
import net.tfminecraft.woodworking.utils.Log;

/**
 * One JSON file per bench, named {@code world_x_y_z.json}.
 * Finished benches disappear on the next rewrite of this folder.
 */
public final class StationStore {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private static final Set<java.nio.file.Path> retained = new HashSet<>();

    private StationStore() {
    }

    public static File folder() {
        return new File(Woodworking.plugin.getDataFolder(), "data/stations");
    }

    public static String fileName(Location loc) {
        String world = loc.getWorld() == null ? "unknown" : loc.getWorld().getName();
        String safe = world.replaceAll("[^a-zA-Z0-9._-]", "_");
        return safe + "_" + loc.getBlockX() + "_" + loc.getBlockY() + "_" + loc.getBlockZ() + ".json";
    }

    public static File fileFor(Location loc) {
        return new File(folder(), fileName(loc));
    }

    public static void delete(Location loc) {
        if (loc == null) return;
        File file = fileFor(loc);
        if (retained.contains(file.toPath().toAbsolutePath())) return;
        if (file.exists() && !file.delete()) {
            Log.warn("Failed to delete station file " + file.getName());
        }
    }

    /**
     * Writes every in-progress bench and deletes JSON files that no longer match.
     * @return false when anything could not be written or deleted, so the caller tries again
     */
    public static boolean saveAll(Collection<WoodStation> stations) {
        File dir = folder();
        if (!dir.exists()) dir.mkdirs();

        boolean complete = true;
        Set<String> keep = new HashSet<>();
        if (stations != null) {
            for (WoodStation station : stations) {
                if (station == null || !station.hasProject() || station.getLoc() == null) continue;
                File file = fileFor(station.getLoc());
                keep.add(file.getName());
                if (!write(station, file)) complete = false;
            }
        }

        File[] files = dir.listFiles();
        if (files == null) return false;
        for (File file : files) {
            if (!file.isFile() || !file.getName().endsWith(".json")) continue;
            if (retained.contains(file.toPath().toAbsolutePath())) continue;
            if (!keep.contains(file.getName()) && !file.delete()) {
                Log.warn("Failed to delete leftover station file " + file.getName());
                complete = false;
            }
        }
        return complete;
    }

    /**
     * Reads every saved bench.
     * @throws IllegalStateException when the folder cannot be read. Taken as empty, the next save would delete them all.
     */
    public static List<WoodStation> loadAll() {
        List<WoodStation> out = new ArrayList<>();
        Set<Path> rejected = new HashSet<>();
        File dir = folder();
        if (!dir.exists()) dir.mkdirs();
        File[] files = dir.listFiles();
        if (files == null) throw new IllegalStateException("Could not read the saved benches in " + dir);
        for (File file : files) {
            // Not isFile(): that is also false for a file in a folder without access, which must be kept, not forgotten.
            if (file.isDirectory() || !file.getName().endsWith(".json")) continue;
            WoodStation station = loadFile(file);
            if (station != null) out.add(station);
            else rejected.add(file.toPath().toAbsolutePath());
        }
        // Only now, so a load that fails above keeps protecting the files rejected before.
        retained.clear();
        retained.addAll(rejected);
        return out;
    }

    private static boolean write(WoodStation station, File file) {
        StationData data = toData(station);
        if (data == null) return true;
        file.getParentFile().mkdirs();
        if (retained.contains(file.toPath().toAbsolutePath())) {
            try {
                Files.move(file.toPath(), file.toPath().resolveSibling(file.getName() + ".rejected-" + java.util.UUID.randomUUID()));
            } catch (IOException ex) {
                if (!Files.notExists(file.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                    Log.warn("Failed to preserve rejected station " + file.getName() + ": " + ex.getMessage());
                    return false;
                }
            }
            retained.remove(file.toPath().toAbsolutePath());
        }
        Path target = file.toPath();
        try {
            byte[] content = GSON.toJson(data).getBytes(StandardCharsets.UTF_8);
            if (holds(target, content)) return true;
            replace(target, content);
            return true;
        } catch (IOException ex) {
            Log.warn("Failed to save station " + file.getName() + ": " + ex.getMessage());
            return false;
        }
    }

    /** The old file stays complete until the new one is, so a full disk or a crash never empties it. */
    private static void replace(Path target, byte[] content) throws IOException {
        Path temporary = target.resolveSibling(target.getFileName() + ".tmp");
        try {
            try (FileChannel channel = FileChannel.open(temporary, StandardOpenOption.CREATE,
                    StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
                ByteBuffer bytes = ByteBuffer.wrap(content);
                while (bytes.hasRemaining()) channel.write(bytes);
                channel.force(true);
            }
            Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private static boolean holds(Path target, byte[] content) {
        try {
            return Arrays.equals(content, Files.readAllBytes(target));
        } catch (IOException missing) {
            return false;
        }
    }

    private static WoodStation loadFile(File file) {
        StationData data;
        try (Reader reader = Files.newBufferedReader(file.toPath(), StandardCharsets.UTF_8)) {
            data = GSON.fromJson(reader, StationData.class);
        } catch (IOException | com.google.gson.JsonParseException ex) {
            Log.warn("Failed to read station file " + file.getName() + ": " + ex.getMessage());
            return null;
        }
        if (data == null || data.world == null || data.project == null) {
            Log.warn("Invalid station file " + file.getName() + ", leaving it on disk.");
            return null;
        }
        World world = Bukkit.getWorld(data.world);
        if (world == null) {
            Log.warn("Station file " + file.getName() + " world '" + data.world + "' is missing, leaving it on disk.");
            return null;
        }
        WoodProject project = ProjectLoader.getByString(data.project);
        if (project == null) {
            Log.warn("Station file " + file.getName() + " unknown project '" + data.project
                    + "', leaving it on disk.");
            return null;
        }
        // Without them every count on the bench would be dropped, and the next save would make that permanent.
        if (HitLoader.get().isEmpty() || MaterialLoader.get().isEmpty()) {
            Log.warn("Station file " + file.getName() + " not restored because no hits or materials are loaded, leaving it on disk.");
            return null;
        }
        Location loc = StationManager.key(new Location(world, data.x, data.y, data.z));
        WoodStation station = new WoodStation(loc);
        station.setProject(project);
        station.applySavedProgress(data.materials, data.hits, decodeItems(data.deposited));
        return station;
    }

    private static StationData toData(WoodStation station) {
        Location loc = station.getLoc();
        if (loc.getWorld() == null || station.getProject() == null) return null;
        StationData data = new StationData();
        data.world = loc.getWorld().getName();
        data.x = loc.getBlockX();
        data.y = loc.getBlockY();
        data.z = loc.getBlockZ();
        data.project = station.getProject().getId();
        data.materials = new LinkedHashMap<>();
        for (Map.Entry<WoodMaterial, Integer> e : station.getDepositedByMaterial().entrySet()) {
            data.materials.put(e.getKey().getId(), e.getValue());
        }
        data.hits = new LinkedHashMap<>();
        for (Map.Entry<CraftingHit, IntCounter> e : station.getHits().entrySet()) {
            data.hits.put(e.getKey().getId(), e.getValue().getCurrent());
        }
        data.deposited = encodeItems(station.getDeposited());
        return data;
    }

    private static List<String> encodeItems(List<ItemStack> items) {
        List<String> out = new ArrayList<>();
        if (items == null) return out;
        for (ItemStack item : items) {
            String encoded = encodeItem(item);
            if (encoded != null) out.add(encoded);
        }
        return out;
    }

    private static List<ItemStack> decodeItems(List<String> raw) {
        List<ItemStack> out = new ArrayList<>();
        if (raw == null) return out;
        for (String encoded : raw) {
            ItemStack item = decodeItem(encoded);
            if (item != null) out.add(item);
        }
        return out;
    }

    // Preserve the existing serialized item format so previously saved graves remain readable.
    @SuppressWarnings("deprecation")
    private static String encodeItem(ItemStack item) {
        if (item == null) return null;
        try (ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                BukkitObjectOutputStream out = new BukkitObjectOutputStream(bytes)) {
            out.writeObject(item);
            out.flush();
            return Base64.getEncoder().encodeToString(bytes.toByteArray());
        } catch (IOException ex) {
            Log.warn("Failed to encode deposited item: " + ex.getMessage());
            return null;
        }
    }

    // Preserve the existing serialized item format so previously saved graves remain readable.
    @SuppressWarnings("deprecation")
    private static ItemStack decodeItem(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try (ByteArrayInputStream bytes = new ByteArrayInputStream(Base64.getDecoder().decode(raw));
                BukkitObjectInputStream in = new BukkitObjectInputStream(bytes)) {
            Object value = in.readObject();
            return value instanceof ItemStack stack ? stack : null;
        } catch (IOException | ClassNotFoundException | IllegalArgumentException ex) {
            Log.warn("Failed to decode deposited item: " + ex.getMessage());
            return null;
        }
    }

    static final class StationData {
        String world;
        int x;
        int y;
        int z;
        String project;
        Map<String, Integer> materials = new HashMap<>();
        Map<String, Integer> hits = new HashMap<>();
        List<String> deposited = new ArrayList<>();
    }
}
