package net.tfminecraft.woodworking.command;

import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import net.tfminecraft.woodworking.Texts;
import net.tfminecraft.woodworking.cache.Cache;

public final class Permissions {

    public static final String ADMIN = "woodworking.admin";

    private Permissions() {
    }

    public static boolean isAdmin(CommandSender sender) {
        return sender.hasPermission(ADMIN);
    }

    public static boolean canUse(CommandSender sender) {
        if (isAdmin(sender)) return true;
        String perm = Cache.permission;
        if (perm == null || perm.isBlank()) return true;
        return sender.hasPermission(perm);
    }

    public static boolean requireAdmin(CommandSender sender) {
        if (isAdmin(sender)) return true;
        Texts.send(sender, "command.no-permission");
        return false;
    }

    /** Tells a player without the woodworking profession that they cannot use a bench. */
    public static void tellNotSkilled(Player player) {
        Texts.send(player, "bench.not-skilled");
    }

    public static boolean requireUse(Player player) {
        if (canUse(player)) return true;
        tellNotSkilled(player);
        return false;
    }
}
