package me.lukiiy.mapix;

import me.lukiiy.mapling.Area;
import me.lukiiy.mapling.ManagedWorld;
import me.lukiiy.mapling.Position;
import me.lukiiy.mapling.WorldData;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.entity.*;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

public class SessionManager {
    private static final TextColor FIRST_POSITION = TextColor.color(0x7874b7);
    private static final TextColor SECOND_POSITION = TextColor.color(0xaf8a6f);

    private final Map<String, EditSession> sessions = new LinkedHashMap<>();
    private final Map<Player, PlayerEditState> playerState = new WeakHashMap<>();

    public void edit(String id, Player player) {
        Mapix mapix = Mapix.getInstance();

        EditSession existing = sessions.get(id);
        if (existing != null) {
            if (existing.world().getHandle() != null) enter(player, existing);
            return;
        }

        try {
            var managedWorld = mapix.getWorldManager().load(id);
            BossBar bar = BossBar.bossBar(Component.text("Editing ").color(NamedTextColor.GRAY).append(Component.text(id).color(NamedTextColor.YELLOW)), 1f, BossBar.Color.PURPLE, BossBar.Overlay.PROGRESS);
            EditSession session = new EditSession(managedWorld, new ArrayList<>(), bar);

            sessions.put(id, session);
            spawnPlips(session);
            enter(player, session);

            mapix.getLogger().info("Opened edit session: " + id);
        } catch (Exception e) {
            player.sendMessage(Component.text("Failed to initialize the session!").color(NamedTextColor.RED));
            mapix.getLogger().warning("Failed to open session '" + id + "': " + e.getMessage());
        }
    }

    public void save(String id) {
        EditSession session = sessions.remove(id);
        if (session == null) return;

        var managedWorld = session.world();
        World world = managedWorld.getHandle();

        if (world != null) {
            Location fallback = Bukkit.getWorlds().getFirst().getSpawnLocation();

            List.copyOf(world.getPlayers()).forEach(p -> {
                p.hideBossBar(session.bar());
                p.sendMessage(Component.text("Session saved.").color(NamedTextColor.GREEN));
                p.teleport(fallback);

                Item.removeAll(p.getInventory());
                playerState.remove(p);
            });

            removePlips(session);
        }

        var manager = Mapix.getInstance().getWorldManager();

        manager.save(id);
        manager.unload(id, false);

        Mapix.getInstance().getLogger().info("Saved and closed session: " + id);
    }

    public void saveAll() {
        new ArrayList<>(sessions.keySet()).forEach(this::save);
    }

    public Set<String> getActiveIds() {
        return Collections.unmodifiableSet(sessions.keySet());
    }

    public EditSession sessionFor(Player player) {
        for (EditSession session : sessions.values()) {
            World world = session.world().getHandle();

            if (world != null && world.equals(player.getWorld())) return session;
        }

        return null;
    }

    public ManagedWorld<World> mapFor(Player player) {
        EditSession session = sessionFor(player);

        return session == null ? null : session.world();
    }

    private void enter(Player player, EditSession session) {
        World world = session.world().getHandle();
        if (world == null) return;

        player.teleport(world.getSpawnLocation());
        player.setGameMode(GameMode.CREATIVE);
        player.setFlying(true);
        player.showBossBar(session.bar());

        Item.applyAll(player.getInventory());
        player.sendMessage(Component.text("Teleporting to session " + world.getName()).color(NamedTextColor.GREEN));
    }

    public void exit(Player player, boolean fullQuit) {
        sessions.values().stream()
                .filter(s -> s.world().getHandle() != null && s.world().getHandle() == player.getWorld())
                .findFirst().ifPresent(session -> player.hideBossBar(session.bar()));

        Item.removeAll(player.getInventory());

        if (fullQuit) playerState.remove(player);
    }

    public void setPos(Player player, Location loc, boolean first) {
        PlayerEditState state = getState(player);

        if (first) {
            if (loc.equals(state.first)) return;

            state.first = loc;
        } else {
            if (loc.equals(state.second)) return;

            state.second = loc;
        }

        player.sendMessage(Component.text("Position " + (first ? "1" : "2") + " set! (" + loc.blockX() + " " + loc.blockY() + " " + loc.blockZ() + ")").color(first ? FIRST_POSITION : SECOND_POSITION));
        player.playSound(player.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, .25f, 1);

        refreshPreview(state);
    }

    public Location getFirstPosition(Player player) {
        return getState(player).first;
    }

    public Location getSecondPosition(Player player) {
        return getState(player).second;
    }

    public void clearPosition(Player player) {
        PlayerEditState state = getState(player);

        state.first = null;
        state.second = null;

        if (state.selectionDisplay != null) {
            state.selectionDisplay.remove();

            state.selectionDisplay = null;
        }
    }

    public void setMode(Player player, SelectionMode mode) {
        PlayerEditState state = getState(player);
        if (state.selectionMode == mode) return;

        clearPosition(player);

        state.selectionMode = mode;
    }

    // Groups

    public Set<String> getGroups(ManagedWorld<World> managedWorld) {
        return managedWorld.getData().groupKeys();
    }

    public List<Position> getGroupPositions(ManagedWorld<World> managedWorld, String group) {
        WorldData data = managedWorld.getData();

        if (!data.hasGroup(group)) return new ArrayList<>();

        return new ArrayList<>(data.group(group)); // clone
    }

    public boolean createGroup(ManagedWorld<World> managedWorld, String name) {
        WorldData data = managedWorld.getData();

        if (data.hasGroup(name)) return false;
        data.group(name);

        return true;
    }

    public boolean deleteGroup(ManagedWorld<World> managedWorld, String name) {
        boolean removed = managedWorld.getData().removeGroup(name);
        if (removed) reloadPlips(managedWorld);

        return removed;
    }

    public String getSelectedGroup(Player player) {
        ManagedWorld<World> managedWorld = mapFor(player);
        if (managedWorld == null) return null;

        PlayerEditState state = getState(player);
        if (state.selectedGroup == null) {
            Set<String> groups = getGroups(managedWorld);

            if (!groups.isEmpty()) state.selectedGroup = groups.iterator().next();
        }

        return state.selectedGroup;
    }

    public void selectGroup(Player player, String group) {
        getState(player).selectedGroup = group;
    }

    public int addToGroup(ManagedWorld<World> managedWorld, String group, Location loc, boolean silent) {
        WorldData data = managedWorld.getData();
        if (!data.hasGroup(group)) return -1;

        List<Position> positions = data.group(group);
        positions.add(Utils.toPos(loc));

        if (!silent) reloadPlips(managedWorld);

        return positions.size() - 1;
    }

    public boolean removeFromGroup(ManagedWorld<World> managedWorld, String group, int index) {
        WorldData data = managedWorld.getData();
        if (!data.hasGroup(group)) return false;

        List<Position> positions = data.group(group);
        if (index < 0 || index >= positions.size()) return false;

        positions.remove(index);
        reloadPlips(managedWorld);

        return true;
    }

    /**
     * Adds the player's selection to their selected group.
     * @param player The player
     * @return -1 means invalid; 0 means nothing was added; Anything higher than 0 means count added
     */
    public int addSelectionToGroup(Player player) {
        PlayerEditState state = getState(player);
        if (state.selectedGroup == null) return -1;

        ManagedWorld<World> managedWorld = mapFor(player);
        if (managedWorld == null) return -1;

        int added = 0;

        if (state.first != null) {
            int index = addToGroup(managedWorld, state.selectedGroup, state.first, true);

            if (index >= 0) {
                player.sendMessage(Component.text("Added to '" + state.selectedGroup + "' (" + index + ").").color(NamedTextColor.GREEN));

                added++;
            }
        }

        if (state.selectionMode == SelectionMode.AREA && state.second != null) {
            int index = addToGroup(managedWorld, state.selectedGroup, state.second, true);

            if (index >= 0) {
                player.sendMessage(Component.text("Added to '" + state.selectedGroup + "' (" + index + ").").color(NamedTextColor.GREEN));

                added++;
            }
        }

        if (added > 0) reloadPlips(managedWorld);

        clearPosition(player);

        return added;
    }

    public boolean saveArea(Player player, String name) {
        PlayerEditState state = getState(player);
        if (state.first == null || state.second == null) return false;

        ManagedWorld<World> managedWorld = mapFor(player);
        if (managedWorld == null) return false;

        managedWorld.getData().setArea(name, Utils.toPos(state.first), Utils.toPos(state.second));
        reloadPlips(managedWorld);
        clearPosition(player);

        return true;
    }

    public boolean deleteArea(ManagedWorld<World> managed, String name) {
        boolean removed = managed.getData().removeArea(name);
        if (removed) reloadPlips(managed);

        return removed;
    }

    public boolean selectArea(Player player, String name) {
        ManagedWorld<World> managed = mapFor(player);
        if (managed == null) return false;

        Area area = managed.getData().getArea(name);
        if (area == null) return false;

        PlayerEditState state = getState(player);
        state.selectionMode = SelectionMode.AREA;

        World w = player.getWorld();

        state.first = Utils.toLoc(w, area.getMin()).toCenterLocation();
        state.second = Utils.toLoc(w, area.getMax()).toCenterLocation();
        refreshPreview(state);

        return true;
    }

    // the cool thing :3

    public void reloadPlips(ManagedWorld<World> managedWorld) {
        sessions.values().stream().filter(s -> s.world() == managedWorld)
                .findFirst().ifPresent(s -> {
                    removePlips(s);
                    spawnPlips(s);
                });
    }

    public void togglePlips(Player player) {
        PlayerEditState state = getState(player);

        state.plips = !state.plips;

        ManagedWorld<World> managedWorld = mapFor(player);
        if (managedWorld == null) return;

        sessions.values().stream().filter(s -> s.world() == managedWorld).findFirst().ifPresent(session -> session.plips().forEach(display -> {
            if (state.plips) player.showEntity(Mapix.getInstance(), display); else player.hideEntity(Mapix.getInstance(), display);
        }));
    }

    private void spawnPlips(EditSession session) {
        World world = session.world().getHandle();
        if (world == null) return;

        WorldData data = session.world().getData();

        for (String group : data.groupKeys()) {
            List<Position> positions = data.group(group);

            for (int i = 0; i < positions.size(); i++) {
                Location base = Utils.toLoc(world, positions.get(i));
                boolean blocked = !base.getBlock().isPassable();

                Component text = Component.text(group).color(NamedTextColor.WHITE).appendSpace().append(Component.text("[" + i + "]").color(NamedTextColor.YELLOW));
                Display extra = null;

                if (!blocked) extra = world.spawn(base, BlockDisplay.class, e -> {
                    e.setBlock(Material.NOTE_BLOCK.createBlockData());
                    e.setPersistent(false);
                    e.setViewRange(.25f);
                    e.setTransformation(new Transformation(new Vector3f(-.125f), new Quaternionf(), new Vector3f(.25f), new Quaternionf()));
                });

                TextDisplay display = world.spawn(blocked ? base.clone().add(0, 0.75, 0) : base, TextDisplay.class, e -> {
                    e.text(text);
                    e.setPersistent(false);
                    e.setDefaultBackground(false);
                    e.setBackgroundColor(Color.fromARGB(0, 0, 0, 0));
                    e.setSeeThrough(true);
                    e.setBillboard(Display.Billboard.VERTICAL);
                    e.setViewRange(.25f);
                });

                session.plips().add(display);
                session.plips().add(extra);

                playerState.forEach((p, state) -> {
                    if (!state.plips) p.hideEntity(Mapix.getInstance(), display);
                });
            }
        }
    }

    private BlockDisplay spawnRegionPreview(Location first, Location second) {
        Location base = first != null ? first : second;
        if (base == null) return null;

        World world = base.getWorld();
        float scaleAdd = .1f;
        double offAmt = -.5 - (scaleAdd / 2);
        float scale = 1 + scaleAdd;

        Vector3f nothingVector = new Vector3f(0, 0, 0);
        AxisAngle4f nothingAngle = new AxisAngle4f(0, 0, 0, 0);
        Vector offset = new Vector(offAmt, offAmt, offAmt);

        BlockDisplay display = world.spawn(base.toVector().toLocation(world).add(offset), BlockDisplay.class, e -> {
            e.setBlock(Material.TINTED_GLASS.createBlockData());
            e.setTransformation(new Transformation(nothingVector, nothingAngle, new Vector3f(scale, scale, scale), nothingAngle));
            e.setGlowing(true);
            e.setBrightness(new Display.Brightness(15, 15));
            e.setPersistent(false);
        });

        if (first != null && second != null) {
            Vector min = Vector.getMinimum(first.toVector(), second.toVector());
            Vector max = Vector.getMaximum(first.toVector(), second.toVector());
            Vector dims = max.subtract(min).add(new Vector(scale, scale, scale));

            display.teleport(min.toLocation(world).add(offset));
            display.setTransformation(new Transformation(nothingVector, nothingAngle, new Vector3f((float) dims.getX(), (float) dims.getY(), (float) dims.getZ()), nothingAngle));
        }

        return display;
    }

    private void refreshPreview(PlayerEditState state) {
        if (state.selectionDisplay != null) {
            state.selectionDisplay.remove();
            state.selectionDisplay = null;
        }

        if (!state.selectionDisplayToggle || state.first == null) return;

        state.selectionDisplay = spawnRegionPreview(state.first, state.second);
    }

    private void removePlips(EditSession session) {
        session.plips().forEach(Entity::remove);
        session.plips().clear();
    }

    public PlayerEditState getState(Player player) {
        return playerState.computeIfAbsent(player, a -> new PlayerEditState());
    }
}
