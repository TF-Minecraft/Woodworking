package net.tfminecraft.woodworking.hit;

import org.bukkit.configuration.ConfigurationSection;

import net.tfminecraft.tlibs.objects.api.subapi.StringFormatter;

/** A bucket of related hits, used to group requirements in the project menu. */
public class HitType {

    private final String id;
    private final String name;

    public HitType(String key, ConfigurationSection config) {
        this.id = key;
        this.name = StringFormatter.formatHex(config.getString("name", key));
    }

    public String getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    /** Equal by id, so a bench kept through a failed reload still counts a type that was read again. */
    @Override
    public boolean equals(Object other) {
        return other instanceof HitType type && id.equals(type.id);
    }

    @Override
    public int hashCode() {
        return id.hashCode();
    }
}
