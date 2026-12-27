package net.thenextlvl.tweaks.controller;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.ComponentLike;
import net.thenextlvl.service.placeholder.Expansion;
import net.thenextlvl.tweaks.TweaksPlugin;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

/**
 * The placeholders of Tweaks for PlaceholderAPI and MiniPlaceholders. What is in the database is read in the background,
 * so that a placeholder is the last known value.
 */
@NullMarked
final class TweaksPlaceholders {
    private final Cache<UUID, Saved> saved = CacheBuilder.newBuilder().expireAfterAccess(Duration.ofMinutes(10)).build();
    private final Cache<UUID, Boolean> recent = CacheBuilder.newBuilder().expireAfterWrite(Duration.ofSeconds(1)).build();
    private final Set<UUID> loading = ConcurrentHashMap.newKeySet();
    private final TweaksPlugin plugin;

    private TweaksPlaceholders(final TweaksPlugin plugin) {
        this.plugin = plugin;
    }

    static Expansion create(final TweaksPlugin plugin, final ServiceController services) {
        final var placeholders = new TweaksPlaceholders(plugin);
        return Expansion.builder(plugin, "tweaks")
                .player("homes", (player, arguments) -> placeholders.get(player)
                        .map(saved -> Component.text(saved.homes())).orElse(Component.empty()))
                .player("max_homes", (player, arguments) -> Component.text(services.getKnownMaxHomeCount(player)
                        .orElse(plugin.config().homes.limit)))
                .player("accepts_messages", (player, arguments) -> placeholders.get(player)
                        .map(saved -> format(!saved.blocksMessages())).orElse(Component.empty()))
                .player("accepts_teleports", (player, arguments) -> placeholders.get(player)
                        .map(saved -> format(!saved.blocksTeleports())).orElse(Component.empty()))
                .player("vanished", (player, arguments) -> online(player, online -> !online.isVisibleByDefault()))
                .player("god", (player, arguments) -> online(player, Player::isInvulnerable))
                .build();
    }

    private static @Nullable ComponentLike online(final OfflinePlayer player, final Predicate<Player> predicate) {
        final var online = player.getPlayer();
        return online != null ? format(predicate.test(online)) : null;
    }

    private static Component format(final boolean value) {
        return Component.text(value ? "yes" : "no");
    }

    private Optional<Saved> get(final OfflinePlayer player) {
        final var id = player.getUniqueId();
        if (recent.getIfPresent(id) == null && loading.add(id)) CompletableFuture.runAsync(() -> {
            final var data = plugin.dataController();
            saved.put(id, new Saved(data.getHomeCount(player), data.isMsgToggled(player), data.isTpaToggled(player)));
        }).whenComplete((ignored, throwable) -> {
            recent.put(id, true);
            loading.remove(id);
            if (throwable != null)
                plugin.getComponentLogger().warn("Failed to load the placeholders of {}", id, throwable);
        });
        return Optional.ofNullable(saved.getIfPresent(id));
    }

    private record Saved(int homes, boolean blocksMessages, boolean blocksTeleports) {
    }
}
