package net.tfminecraft.woodworking;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;
import java.util.stream.Stream;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.title.Title;
import net.kyori.adventure.title.TitlePart;
import net.tfminecraft.tlibs.feedback.*;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.*;

class TextsTest extends TestSupport {
  static final Pattern KEY = Pattern.compile("\"([a-z-]+\\.(?!yml\")[a-z-]+)\"");
  static final Set<String> SETTINGS =
      Set.of("text", "subtitle", "type", "theme", "prefix", "channel", "sound");
  static final Set<String> ALWAYS = Set.of("bench.not-created", "result.ruined");

  final Player player = mock(Player.class);

  @BeforeEach
  void messages() throws IOException {
    when(plugin.getResource(anyString()))
        .thenAnswer(call -> TextsTest.class.getResourceAsStream("/" + call.getArgument(0)));
    load("");
  }

  @AfterEach
  void shippedTexts() throws IOException {
    load("");
  }

  void load(String live) throws IOException {
    Files.writeString(dir.resolve("messages.yml"), live);
    Texts.load(plugin);
  }

  static YamlConfiguration shipped() {
    return YamlConfiguration.loadConfiguration(
        new InputStreamReader(
            TextsTest.class.getResourceAsStream("/messages.yml"), StandardCharsets.UTF_8));
  }

  static Set<String> keys() {
    YamlConfiguration yaml = shipped();
    Set<String> keys = new TreeSet<>();
    for (String group : yaml.getKeys(false))
      for (String key : yaml.getConfigurationSection(group).getKeys(false)) keys.add(group + "." + key);
    return keys;
  }

  static boolean isMenu(String key) {
    return key.startsWith("menu.");
  }

  static String hex(Component text) {
    return LegacyComponentSerializer.builder()
        .hexColors()
        .useUnusualXRepeatedCharacterHexFormat()
        .build()
        .serialize(text);
  }

  @Test
  void everyKeyInCodeExistsAndEveryKeyInTheFileIsUsed() throws IOException {
    Set<String> used = new TreeSet<>();
    try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
      for (Path file : files.filter(path -> path.toString().endsWith(".java")).toList()) {
        String code = Files.readString(file);
        if (!code.contains("Texts.")) continue; // The others read config paths, which look the same.
        Matcher key = KEY.matcher(code);
        while (key.find())
          if (!key.group(1).equals("woodworking.admin")) used.add(key.group(1));
      }
    }
    assertEquals(keys(), used);
    YamlConfiguration yaml = shipped();
    for (String key : keys()) assertEquals(!isMenu(key), yaml.isSet(key + ".type"), key + " type");
    assertEquals(List.of(), Texts.problems());
  }

  @Test
  void noTextIsNamedLikeASetting() {
    YamlConfiguration yaml = shipped();
    for (String key : yaml.getKeys(true)) {
      ConfigurationSection section = yaml.getConfigurationSection(key);
      if (section != null && !section.isSet("text"))
        assertTrue(Collections.disjoint(SETTINGS, section.getKeys(false)), key);
    }
  }

  @Test
  void channelsAndSoundsFollowTheTypeAndNoTextNamesThePlugin() {
    YamlConfiguration yaml = shipped();
    for (String key : keys()) {
      if (isMenu(key)) continue;
      Message message = Texts.get(key);
      MessageType type = message.type();
      boolean bar = type == MessageType.DENIED || type == MessageType.PROGRESS;
      boolean title = Set.of("result.made", "result.ruined").contains(key);
      Channel expected = title ? Channel.TITLE : bar ? Channel.ACTION_BAR : Channel.CHAT;
      assertEquals(Set.of(expected), message.channels(), key);
      // No text had a sound of its own; the plugin plays them.
      if (type == MessageType.ERROR) assertEquals("none", yaml.getString(key + ".sound"), key);
      // Only staff texts get the plugin name in front.
      assertEquals(key.startsWith("reload."), type == MessageType.STAFF, key);
      assertFalse(message.plain().contains("[Woodworking]"), key);
    }
  }

  @Test
  void refusalsAboveTheHotbarColourOnlyTheirKeyWords() {
    YamlConfiguration yaml = shipped();
    for (String key : keys()) {
      if (Texts.get(key).type() != MessageType.DENIED) continue;
      String text = yaml.getString(key + ".text");
      assertTrue(text.startsWith("<text>") && text.contains("<denied>") && !text.endsWith("."), key);
    }
  }

  @Test
  void blankTextsAreNotShownUnlessWorkIsLostOrStuck() throws IOException {
    for (String blank : List.of("", " ")) {
      YamlConfiguration live = new YamlConfiguration();
      for (String key : keys()) live.set(key, blank);
      load(live.saveToString());
      sent.clear();
      for (String key : keys()) Texts.send(player, key);
      sent.assertNothingSent();
      assertEquals(List.of(), Texts.lore("menu.needs-hits"));
      for (String key : ALWAYS) Texts.sendAlways(player, key, Texts.name("project", "Chair"));
      sent.assertSent(player, MessageType.ERROR, "Could not create that item. Contact staff.");
      sent.assertSent(player, MessageType.ERROR, "The craft failed");
    }
    load("bench: {not-created: 'Ask a helper.'}");
    Texts.sendAlways(player, "bench.not-created");
    sent.assertSent(player, MessageType.ERROR, "Ask a helper.");
  }

  @Test
  void titlesNameTheProjectAndItsQuality() {
    sent.close(); // So the titles reach the player.
    when(player.getUniqueId()).thenReturn(UUID.randomUUID());
    var shown = new ArrayList<String>();
    doAnswer(call -> shown.add(plain(((Title) call.getArgument(0)).title()) + " / "
            + plain(((Title) call.getArgument(0)).subtitle())))
        .when(player).showTitle(any(Title.class));
    doAnswer(call -> shown.add(String.valueOf((Object) call.getArgument(1))))
        .when(player).sendTitlePart(any(TitlePart.class), any());
    Texts.send(player, "result.made", Texts.name("project", "§aChair"), Texts.name("quality", "§9Fine"));
    Texts.sendAlways(player, "result.ruined", Texts.name("project", "§aChair"));
    assertEquals(
        List.of(
            "You made a Chair / Fine",
            "The craft failed / Chair was ruined and the materials were lost"),
        shown);
  }

  @Test
  void aMessageThatFailsDoesNotStopWhatCameWithIt() {
    sent.close(); // So the messages reach the player, who cannot take them.
    doThrow(new IllegalStateException("gone")).when(player).sendMessage(any(Component.class));
    when(player.getUniqueId()).thenReturn(UUID.randomUUID());
    assertDoesNotThrow(() -> Texts.send(player, "bench.cancelled"));
    verify(player).sendMessage(any(Component.class));
  }

  @Test
  void namesKeepTheColoursTheyWereGivenAndNothingElse() {
    String typed = "<red>&cAsh<click:run_command:/x>#ff0000";
    String coloured = Texts.get("status.project", Texts.name("project", "§6" + typed)).legacy();
    assertTrue(coloured.endsWith("§6" + typed), coloured);
    String hex = Texts.get("status.project", Texts.name("project", "§x§8§c§7§2§6§aAsh")).legacy();
    assertTrue(hex.endsWith("§x§8§c§7§2§6§aAsh"), hex);
    // Names are made outside the guarded send, right after materials changed hands, so none may throw.
    assertDoesNotThrow(() -> Texts.name("project", null));
  }

  @Test
  void menuTitlesUseTheDarkPalette() {
    for (String key : List.of("menu.categories", "menu.projects"))
      assertTrue(hex(Texts.title(key)).startsWith("§x§6§b§4§a§1§2"), key);
  }
}
