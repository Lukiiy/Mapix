package me.lukiiy.mapix;

import org.bukkit.Location;
import org.bukkit.entity.TextDisplay;

public class PlayerEditState {
    public Location first;
    public Location second;

    public TextDisplay previewFirst;
    public TextDisplay previewSecond;

    public String selectedGroup;
    public SelectionMode selectionMode = SelectionMode.POINT;

    public boolean plips = true;
}

