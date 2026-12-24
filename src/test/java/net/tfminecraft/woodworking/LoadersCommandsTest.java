package net.tfminecraft.woodworking;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import net.tfminecraft.woodworking.cache.Cache;
import net.tfminecraft.woodworking.command.*;
import net.tfminecraft.woodworking.loader.*;
import net.tfminecraft.woodworking.project.*;
import net.tfminecraft.woodworking.station.*;
import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;

class LoadersCommandsTest extends TestSupport {
  @Test
  void loadersHandleMissingMalformedValidAndInvalidDefinitions() throws Exception {
    var loaders =
        List.of(
            new ConfigLoader(),
            new HitTypeLoader(),
            new HitLoader(),
            new MaterialLoader(),
            new MaterialTypeLoader(),
            new CategoryLoader(),
            new QualityLoader());
    for (var l : loaders) {
      l.load(null);
      l.load(dir.resolve("absent").toFile());
      l.load(yaml("bad.yml", "x: [").toFile());
    }
    new HitTypeLoader().load(yaml("types.yml", "cut: {name: Cutting}").toFile());
    new HitLoader()
        .load(
            yaml(
                    "hits.yml",
                    "badtype: {type: absent}\n"
                        + "missingtool: {type: cut}\n"
                        + "cut: {type: cut, tool: TOOL.KNIFE}")
                .toFile());
    assertEquals(1, HitLoader.get().size());
    assertNull(HitLoader.getByString(null));
    assertNull(HitLoader.getByTool(null));
    assertNull(HitLoader.getByTool("absent"));
    assertSame(HitLoader.getByString("cut"), HitLoader.getByTool("tool.knife"));
    assertNull(HitTypeLoader.getByString(null));
    new MaterialLoader()
        .load(yaml("mats.yml", "bad: {name: Bad}\noak: {path: v.oak_log, type: wood}").toFile());
    assertEquals(1, MaterialLoader.get().size());
    assertNull(MaterialLoader.getByString(null));
    new MaterialTypeLoader().load(yaml("mattypes.yml", "wood: {name: Lumber}").toFile());
    assertEquals(1, MaterialTypeLoader.get().size());
    new Cache();
    assertEquals("Lumber", MaterialTypeLoader.display("wood"));
    assertEquals("Unknown Materials", MaterialTypeLoader.display("unknown"));
    assertEquals("Materials", MaterialTypeLoader.display(null));
    assertEquals("Materials", MaterialTypeLoader.display(" "));
    new CategoryLoader().load(yaml("cats.yml", "furniture: {item: v.chest}").toFile());
    assertNull(CategoryLoader.getByString(null));
    new QualityLoader()
        .load(
            yaml(
                    "quality.yml",
                    "good: {amount: 90, value: 2}\n"
                        + "low: {amount: 0, value: 1}\n"
                        + "invalid: {amount: 0, value: -2}")
                .toFile());
    assertNull(QualityLoader.getByString(null));
    assertEquals("good", QualityLoader.getByAmount(100).getId());
    assertEquals("low", QualityLoader.getByAmount(50).getId());
    assertNull(QualityLoader.getByAmount(-10));
    assertNotNull(QualityLoader.getByString("good"));
    for (String text : List.of("{}", "permission: ' '", "permission: woodworking.use"))
      new ConfigLoader().load(yaml("config.yml", text).toFile());
    assertEquals("woodworking.use", Cache.permission);
    var projects = new ProjectLoader();
    projects.loadFolder(null);
    projects.loadFolder(dir.resolve("absent").toFile());
    var folder = Files.createDirectory(dir.resolve("projects"));
    projects.loadFolder(folder.toFile());
    File inaccessible = mock(File.class);
    when(inaccessible.isDirectory()).thenReturn(true);
    projects.loadFolder(inaccessible);
    Files.writeString(
        folder.resolve("a.yml"),
        "chair: {category: furniture, item: v.oak_stairs, hits: [cut.1], recipe: [oak.1]}\n"
            + "unknown: {category: missing}\n"
            + "noitem: {category: furniture}\n"
            + "empty: {category: furniture, item: v.chest}");
    Files.writeString(folder.resolve("b.yml"), "chair: {category: furniture, item: v.dirt}");
    Files.writeString(folder.resolve("c.yml"), "x: [");
    Files.writeString(folder.resolve("ignored.txt"), "");
    projects.loadFolder(folder.toFile());
    assertEquals(2, ProjectLoader.get().size());
    assertNull(ProjectLoader.getByString(null));
    assertEquals("v.oak_stairs", ProjectLoader.getByString("chair").getItem());
    var previous = Woodworking.plugin;
    Woodworking.plugin = null;
    assertNotNull(net.tfminecraft.woodworking.utils.Log.get());
    net.tfminecraft.woodworking.utils.Log.info("fallback");
    Woodworking.plugin = previous;
  }

  @Test
  void commandsPermissionsSelectionAndCompletion() throws Exception {
    var c = new CommandManager();
    var cmd = mock(Command.class);
    var sender = mock(CommandSender.class);
    when(cmd.getName()).thenReturn("other");
    assertFalse(c.onCommand(sender, cmd, "w", new String[0]));
    assertNull(c.onTabComplete(sender, cmd, "w", new String[0]));
    when(cmd.getName()).thenReturn("woodworking");
    assertTrue(c.onTabComplete(sender, cmd, "w", new String[] {""}).isEmpty());
    var help = List.of("/woodworking reload", "/woodworking select <projectId>");
    c.onCommand(sender, cmd, "w", new String[0]);
    assertEquals(help, read(sender));
    c.onCommand(sender, cmd, "w", new String[] {"other"});
    assertEquals(help, read(sender));
    c.onCommand(sender, cmd, "w", new String[] {"reload"});
    c.onCommand(sender, cmd, "w", new String[] {"select"});
    assertEquals(Collections.nCopies(2, "You do not have access to this command!"), read(sender));
    when(sender.hasPermission(Permissions.ADMIN)).thenReturn(true);
    c.onCommand(sender, cmd, "w", new String[] {"reload"});
    verify(plugin).reload();
    var report = read(sender);
    assertEquals(List.of("Reloading plugin...", "Reload complete."), report.subList(0, 2));
    assertTrue(report.get(2).contains(" 0 projects, "), report.get(2));
    assertEquals(3, report.size());
    c.onCommand(sender, cmd, "w", new String[] {"select"});
    assertEquals(List.of("Only players can select a project on a bench."), read(sender));
    var p = mock(Player.class);
    Cache.permission = "woodworking.use";
    assertFalse(Permissions.requireUse(p));
    assertEquals(List.of("You are not skilled enough to work wood."), read(p));
    when(p.hasPermission(Permissions.ADMIN)).thenReturn(true);
    assertTrue(Permissions.canUse(p));
    c.onCommand(p, cmd, "w", new String[] {"select"});
    c.onCommand(p, cmd, "w", new String[] {"select", "<red>missing"});
    assertEquals(
        List.of("Usage: /woodworking select <projectId>", "Unknown project <red>missing."), read(p));
    var project = new WoodProject("chair", "furniture", config("item: v.chest"));
    ProjectLoader.get().put("chair", project);
    var manager = mock(StationManager.class);
    when(plugin.getStations()).thenReturn(manager);
    c.onCommand(p, cmd, "w", new String[] {"select", "chair"});
    var block = mock(org.bukkit.block.Block.class);
    when(p.getTargetBlockExact(6)).thenReturn(block);
    c.onCommand(p, cmd, "w", new String[] {"select", "chair"});
    assertEquals(
        Collections.nCopies(2, "Look at a woodworking bench within 6 blocks."), read(p));
    when(manager.isWoodworkingStation(block)).thenReturn(true);
    var station = new WoodStation(new Location(null, 0, 0, 0));
    when(manager.getOrCreate(any())).thenReturn(station);
    c.onCommand(p, cmd, "w", new String[] {"select", "chair"});
    assertTrue(station.hasProject());
    c.onCommand(p, cmd, "w", new String[] {"select", "chair"});
    assertEquals(
        List.of(
            "Selected chair as the current woodworking project.",
            "This bench already has a project. Shift + left-click with the branding tool to cancel it"
                + " first."),
        read(p));
    verify(manager).markDirty();
    when(p.hasPermission(Permissions.ADMIN)).thenReturn(false);
    Cache.permission = null;
    assertTrue(Permissions.canUse(p));
    Cache.permission = " ";
    assertTrue(Permissions.canUse(p));
    Cache.permission = "woodworking.use";
    when(p.hasPermission(Cache.permission)).thenReturn(true);
    assertTrue(Permissions.requireUse(p));
    assertEquals(List.of("reload"), c.onTabComplete(sender, cmd, "w", new String[] {"re"}));
    assertEquals(List.of("reload"), c.onTabComplete(sender, cmd, "w", new String[] {""}));
    assertTrue(c.onTabComplete(p, cmd, "w", new String[] {"select", ""}).isEmpty());
    assertTrue(c.onTabComplete(p, cmd, "w", new String[] {"SE"}).isEmpty());
    assertTrue(c.onTabComplete(sender, cmd, "w", new String[] {"select", ""}).isEmpty());
    when(p.hasPermission(Permissions.ADMIN)).thenReturn(true);
    assertEquals(List.of("reload", "select"), c.onTabComplete(p, cmd, "w", new String[] {""}));
    assertEquals(List.of("select"), c.onTabComplete(p, cmd, "w", new String[] {"SE"}));
    assertEquals(
        List.of("chair"), c.onTabComplete(p, cmd, "w", new String[] {"select", "ch"}));
    for (int i = 0; i < 50; i++) ProjectLoader.get().put("x" + i, project);
    assertEquals(40, c.onTabComplete(p, cmd, "w", new String[] {"select", ""}).size());
    assertTrue(c.onTabComplete(p, cmd, "w", new String[] {"select", "nope"}).isEmpty());
    assertTrue(c.onTabComplete(sender, cmd, "w", new String[] {"other", ""}).isEmpty());
    assertTrue(c.onTabComplete(sender, cmd, "w", new String[0]).isEmpty());
  }

  @Test
  void usePermissionDoesNotAuthorizeAdminProjectSelection() throws Exception {
    var command = mock(Command.class);
    when(command.getName()).thenReturn("woodworking");
    var player = mock(Player.class);
    Cache.permission = "woodworking.use";
    when(player.hasPermission(Cache.permission)).thenReturn(true);
    when(player.hasPermission(Permissions.ADMIN)).thenReturn(false);
    assertTrue(Permissions.canUse(player));

    var project = new WoodProject("chair", "furniture", config("item: v.chest"));
    ProjectLoader.get().put("chair", project);
    var location = new Location(server.addSimpleWorld("world"), 1, 2, 3);
    var station = new WoodStation(location);
    var block = mock(org.bukkit.block.Block.class);
    when(block.getLocation()).thenReturn(location);
    when(player.getTargetBlockExact(6)).thenReturn(block);
    var manager = mock(StationManager.class);
    when(plugin.getStations()).thenReturn(manager);
    when(manager.isWoodworkingStation(block)).thenReturn(true);
    when(manager.getOrCreate(location)).thenReturn(station);

    var commands = new CommandManager();
    assertTrue(commands.onCommand(player, command, "w", new String[] {"select", "chair"}));
    assertEquals(List.of("You do not have access to this command!"), read(player));
    assertFalse(station.hasProject());
    verify(manager, never()).getOrCreate(any());
    verify(manager, never()).markDirty();

    when(player.hasPermission(Permissions.ADMIN)).thenReturn(true);
    assertTrue(commands.onCommand(player, command, "w", new String[] {"select", "chair"}));
    assertTrue(station.hasProject());
    verify(manager).markDirty();
  }

  @Test
  void aStartOrReloadThatFailsKeepsTheSavedBenches() throws Exception {
    for (String name : List.of("TLibs", "MMOItems", "MythicLib", "ItemsAdder"))
      MockBukkit.createMockPlugin(name);
    var loaded = MockBukkit.load(Woodworking.class);
    var data = loaded.getDataFolder().toPath();
    var world = server.addSimpleWorld("world");
    var station = loaded.getStations().getOrCreate(new Location(world, 1, 2, 3));
    station.setProject(ProjectLoader.get().values().iterator().next());
    var material = station.getProject().getRecipe().keySet().iterator().next();
    station.addMaterial(material, null);
    loaded.onDisable();
    var file = data.resolve("data/stations/world_1_2_3.json");
    var saved = Files.readString(file);

    // A start that stops before the benches were read is followed by onDisable, which saves.
    var failed = new StationManager();
    failed.markDirty();
    failed.flush(false);
    failed.flush(true);
    assertEquals(saved, Files.readString(file));

    // A reload that stops halfway keeps the benches in memory, so the next save writes them again.
    var projects = data.resolve("materials.yml");
    var materials = Files.readString(projects);
    Files.writeString(projects, "broken: 1");
    assertThrows(RuntimeException.class, loaded::reload);
    loaded.onDisable();
    assertEquals(saved, Files.readString(file));
    // What was read before it stopped is put back, so the bench still counts the hits and materials it knows.
    Runnable sameObjects =
        () -> {
          var project = station.getProject();
          assertSame(project, ProjectLoader.getByString(project.getId()));
          assertTrue(CategoryLoader.getByString(project.getCategoryId()).getProjects().contains(project));
          assertSame(material, MaterialLoader.getByString(material.getId()));
          for (var hit : project.getHits().keySet())
            assertSame(hit, HitLoader.getByString(hit.getId()));
          for (var type : project.getHitsByType().keySet())
            assertSame(type, HitTypeLoader.getByString(type.getId()));
        };
    sameObjects.run();
    try (var store = mockStatic(net.tfminecraft.woodworking.database.StationStore.class)) {
      store
          .when(net.tfminecraft.woodworking.database.StationStore::loadAll)
          .thenThrow(new IllegalStateException("unreadable"));
      Files.writeString(projects, materials);
      var settings = data.resolve("config.yml");
      var before = Files.readString(settings);
      var used = List.of(Cache.station, Cache.brandingTool, Cache.permission);
      Files.writeString(settings, "station: v.barrel\nbranding-tool: m.tools.other\npermission: other\n");
      // An unsaved bench is never replaced by its older file.
      assertThrows(IllegalStateException.class, loaded::reload);
      store.verify(net.tfminecraft.woodworking.database.StationStore::loadAll, never());
      store.when(() -> net.tfminecraft.woodworking.database.StationStore.saveAll(any())).thenReturn(true);
      assertThrows(IllegalStateException.class, loaded::reload);
      assertEquals(used, List.of(Cache.station, Cache.brandingTool, Cache.permission));
      Files.writeString(settings, before);
    }
    sameObjects.run();
    loaded.onDisable();
    assertEquals(saved, Files.readString(file));
    loaded.reload();
    assertTrue(loaded.getStations().get(station.getLoc()).hasProject());
  }

  @Test
  void lifecycleLoadsReloadsAndFlushes() throws Exception {
    for (String name : List.of("TLibs", "MMOItems", "MythicLib", "ItemsAdder"))
      MockBukkit.createMockPlugin(name);
    try (var managers = mockConstruction(StationManager.class,
        (made, context) -> when(made.flush(anyBoolean())).thenReturn(true))) {
      var loaded = MockBukkit.load(Woodworking.class);
      assertSame(loaded, Woodworking.plugin);
      assertNotNull(loaded.getCommand("woodworking").getExecutor());
      assertNotNull(loaded.getCommand("woodworking").getTabCompleter());
      assertTrue(loaded.loadSummary().startsWith("Loaded"));
      loaded.createFolders();
      loaded.createConfigs();
      loaded.reload();
      // Benches are only replaced after everything else was read, in loadPersisted itself.
      verify(loaded.getStations(), never()).clear();
      verify(loaded.getStations(), times(2)).loadPersisted();
      var data = loaded.getDataFolder().toPath();
      // A first start leaves an empty file for the server's own changes and the full list beside it.
      assertTrue(config(Files.readString(data.resolve("messages.yml"))).getKeys(true).isEmpty());
      assertTrue(Files.readString(data.resolve("messages-default.yml")).contains("not-skilled:"));
      // A broken file is reported, and the texts stay as they were.
      Files.writeString(data.resolve("messages.yml"), "bench: [\n");
      var console = server.getConsoleSender();
      read(console);
      server.dispatchCommand(console, "woodworking reload");
      var report = read(console);
      assertEquals(5, report.size(), report.toString());
      assertEquals("messages.yml has 1 problem(s):", report.get(3));
      assertEquals("Project cancelled.", Texts.get("bench.cancelled").plain());
      Files.writeString(data.resolve("messages.yml"), "");
      Texts.reload();
      server.getScheduler().performTicks(1200);
      verify(loaded.getStations()).flush(false);
      loaded.onDisable();
      verify(loaded.getStations(), atLeastOnce()).flush(true);
      var spy = spy(loaded);
      doReturn(dir.resolve("new").toFile()).when(spy).getDataFolder();
      spy.createFolders();
      assertTrue(Files.isDirectory(dir.resolve("new/data/stations")));
    }
  }
}
