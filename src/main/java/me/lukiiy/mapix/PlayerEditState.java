package me.lukiiy.mapix;

import org.bukkit.Location;
import org.bukkit.entity.BlockDisplay;

public class PlayerEditState {
    public Location first;
    public Location second;

    public BlockDisplay selectionDisplay;
    public boolean selectionDisplayToggle = true;

    public String selectedGroup;
    public SelectionMode selectionMode = SelectionMode.POINT;

    public boolean plips = true;
}

