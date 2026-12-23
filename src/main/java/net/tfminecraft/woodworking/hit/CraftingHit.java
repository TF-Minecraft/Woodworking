package net.tfminecraft.woodworking.hit;

import org.bukkit.configuration.ConfigurationSection;

import net.tfminecraft.tlibs.objects.api.subapi.StringFormatter;
import net.tfminecraft.woodworking.loader.HitTypeLoader;

/** One tool action, for example a whittle. Resolved from the tool in the player's hand. */
public class CraftingHit {

    private final String id;
    private final String tool;
    private final String name;
    private final HitType type;

    public CraftingHit(String key, ConfigurationSection config) {
        this.id = key;
        this.tool = config.getString("tool");
        this.name = StringFormatter.formatHex(config.getString("name", key));
        this.type = HitTypeLoader.getByString(config.getString("type"));
    }

    public String getId() {
        return id;
    }

    /** MMOItems TYPE.ID of the tool that produces this hit. */
    public String getTool() {
        return tool;
    }

    public String getName() {
        return name;
    }

    public HitType getType() {
        return type;
    }

    /** Equal by id, so a bench kept through a failed reload still counts a hit that was read again. */
    @Override
    public boolean equals(Object other) {
        return other instanceof CraftingHit hit && id.equals(hit.id);
    }

    @Override
    public int hashCode() {
        return id.hashCode();
    }
}
