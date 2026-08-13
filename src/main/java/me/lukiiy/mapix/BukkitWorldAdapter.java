package me.lukiiy.mapix;

import me.lukiiy.mapling.WorldAdapter;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.WorldCreator;

import java.io.File;
import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

public final class BukkitWorldAdapter implements WorldAdapter<World> {
    private static final Set<String> IGNORED = Set.of("uid.dat", "session.lock", "mapling.toml", "players", "advancements", "stats", "datapacks", "paper-world.yml", "paper-world-defaults.yml");
    private final Map<String, LoadedWorld> worlds = new HashMap<>();

    @Override
    public World load(File folder) {
        Path source = folder.toPath();

        if (!Files.exists(source.resolve("level.dat"))) throw new IllegalArgumentException("No valid world at " + source);

        String name = folder.getName() + "_" + Long.toUnsignedString(ThreadLocalRandom.current().nextLong(), 36);
        Path instance = Bukkit.getWorldContainer().toPath().resolve(name);

        try {
            copyWorld(source, instance);
        } catch (IOException e) {
            throw new RuntimeException("Failed to copy world " + folder.getName(), e);
        }

        World world = new WorldCreator(name).createWorld();

        if (world == null) {
            try {
                deleteWorld(instance);
            } catch (IOException ignored) {}

            return null;
        }

        worlds.put(name, new LoadedWorld(source));

        return world;
    }

    @Override
    public void save(World world) {
        world.save();

        LoadedWorld loaded = worlds.get(world.getName());

        if (loaded != null) loaded.save = true;
    }

    @Override
    public boolean unload(World world) {
        world.getPlayers().forEach(p -> p.teleport(Bukkit.getWorlds().getFirst().getSpawnLocation()));

        LoadedWorld loaded = worlds.remove(world.getName());
        boolean result = Bukkit.unloadWorld(world, false);
        Path instance = world.getWorldFolder().toPath();

        try {
            if (loaded != null && loaded.save) {
                copyWorld(instance, loaded.source);
            }
        } catch (IOException e) {
            Mapix.getInstance().getLogger().severe("Failed saving world " + world.getName() + ": " + e.getMessage());
        }

        try {
            deleteWorld(instance);
        } catch (IOException e) {
            Mapix.getInstance().getLogger().warning("Failed deleting temporary world " + instance + ": " + e.getMessage());
        }

        return result;
    }

    private static void copyWorld(Path source, Path target) throws IOException {
        Files.walkFileTree(source, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                if (shouldIgnore(dir)) return FileVisitResult.SKIP_SUBTREE;

                Files.createDirectories(target.resolve(source.relativize(dir)));

                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                if (!shouldIgnore(file)) Files.copy(file, target.resolve(source.relativize(file)), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES);

                return FileVisitResult.CONTINUE;
            }
        });
    }

    private static void deleteWorld(Path folder) throws IOException {
        if (!Files.exists(folder)) return;

        Files.walkFileTree(folder, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Files.delete(file);

                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path dir, IOException exc) throws IOException {
                Files.delete(dir);

                return FileVisitResult.CONTINUE;
            }
        });
    }

    private static boolean shouldIgnore(Path path) {
        return IGNORED.contains(path.getFileName().toString());
    }

    private static boolean isUsingNewFormat() {
        String version = Bukkit.getMinecraftVersion();

        if (version.startsWith("1.")) return false;

        String[] parts = version.split("\\.");
        int major = Integer.parseInt(parts[0]);
        int minor = parts.length > 1 ? Integer.parseInt(parts[1]) : 0;

        return major > 26 || (major == 26 && minor >= 1);
    }

    private static final class LoadedWorld {
        private final Path source;
        private boolean save;

        private LoadedWorld(Path source) {
            this.source = source;
        }
    }
}