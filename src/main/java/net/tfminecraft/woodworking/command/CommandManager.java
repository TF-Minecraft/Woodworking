package net.tfminecraft.woodworking.command;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import net.tfminecraft.tlibs.feedback.Arg;
import net.tfminecraft.woodworking.Texts;
import net.tfminecraft.woodworking.Woodworking;
import net.tfminecraft.woodworking.loader.CategoryLoader;
import net.tfminecraft.woodworking.loader.HitLoader;
import net.tfminecraft.woodworking.loader.HitTypeLoader;
import net.tfminecraft.woodworking.loader.MaterialLoader;
import net.tfminecraft.woodworking.loader.ProjectLoader;
import net.tfminecraft.woodworking.loader.QualityLoader;
import net.tfminecraft.woodworking.project.WoodProject;
import net.tfminecraft.woodworking.station.StationManager;
import net.tfminecraft.woodworking.station.WoodStation;

public class CommandManager implements CommandExecutor, TabCompleter {

    public String cmd1 = "woodworking";

    private static final List<String> SUB_COMMANDS = Arrays.asList("reload", "select");

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!cmd.getName().equalsIgnoreCase(cmd1)) return false;

        if (args.length == 0) {
            sendHelp(sender);
            return true;
        }

        if (args[0].equalsIgnoreCase("reload")) {
            if (!Permissions.requireAdmin(sender)) return true;

            reload(sender);
            return true;
        }

        if (args[0].equalsIgnoreCase("select")) {
            if (!Permissions.requireAdmin(sender)) return true;
            if (!(sender instanceof Player p)) {
                Texts.send(sender, "command.players-only");
                return true;
            }
            if (args.length < 2) {
                Texts.send(p, "command.select-usage");
                return true;
            }
            handleSelect(p, args[1]);
            return true;
        }

        sendHelp(sender);
        return true;
    }

    private void sendHelp(CommandSender sender) {
        Texts.send(sender, "command.help-reload");
        Texts.send(sender, "command.help-select");
    }

    private void reload(CommandSender sender) {
        Texts.send(sender, "reload.started");
        Woodworking.plugin.reload();
        Texts.send(sender, "reload.done");
        Texts.send(sender, "reload.loaded",
                Arg.text("types", HitTypeLoader.get().size()),
                Arg.text("hits", HitLoader.get().size()),
                Arg.text("materials", MaterialLoader.get().size()),
                Arg.text("categories", CategoryLoader.get().size()),
                Arg.text("projects", ProjectLoader.get().size()),
                Arg.text("qualities", QualityLoader.get().size()));
        List<String> problems = Texts.problems();
        if (problems.isEmpty()) return;
        Texts.send(sender, "reload.problems", Arg.text("count", problems.size()));
        for (String problem : problems) {
            Texts.send(sender, "reload.problem", Arg.text("problem", problem));
        }
    }

    private void handleSelect(Player p, String projectId) {
        WoodProject project = ProjectLoader.getByString(projectId);
        if (project == null) {
            Texts.send(p, "command.unknown-project", Arg.text("project", projectId));
            return;
        }

        Block target = p.getTargetBlockExact(6);
        StationManager stations = Woodworking.plugin.getStations();
        if (target == null || !stations.isWoodworkingStation(target)) {
            Texts.send(p, "command.no-bench-in-sight");
            return;
        }

        WoodStation station = stations.getOrCreate(target.getLocation());
        if (station.hasProject()) {
            Texts.send(p, "bench.has-project");
            return;
        }

        station.setProject(project);
        stations.markDirty();
        Texts.send(p, "bench.selected", Texts.name("project", project.getName()));
        p.playSound(p.getLocation(), org.bukkit.Sound.BLOCK_ANVIL_PLACE, 0.8f, 2f);
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String label, String[] args) {
        if (!cmd.getName().equalsIgnoreCase(cmd1)) return null;
        if (!Permissions.isAdmin(sender)) return List.of();

        if (args.length == 1) {
            String prefix = args[0].toLowerCase(Locale.ROOT);
            List<String> out = new ArrayList<>();
            for (String s : SUB_COMMANDS) {
                if (s.equals("select") && !(sender instanceof Player)) continue;
                if (s.startsWith(prefix)) out.add(s);
            }
            return out;
        }

        if (args.length == 2 && args[0].equalsIgnoreCase("select")) {
            if (!(sender instanceof Player)) return List.of();
            String prefix = args[1].toLowerCase(Locale.ROOT);
            List<String> out = new ArrayList<>();
            for (String id : ProjectLoader.get().keySet()) {
                if (id.toLowerCase(Locale.ROOT).startsWith(prefix)) out.add(id);
                if (out.size() >= 40) break;
            }
            return out;
        }

        return new ArrayList<>();
    }
}
