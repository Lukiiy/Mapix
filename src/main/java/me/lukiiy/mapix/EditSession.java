package me.lukiiy.mapix;

import me.lukiiy.mapling.ManagedWorld;
import net.kyori.adventure.bossbar.BossBar;
import org.bukkit.World;
import org.bukkit.entity.Display;

import java.util.List;

public record EditSession(ManagedWorld<World> world, List<Display> plips, BossBar bar) {}