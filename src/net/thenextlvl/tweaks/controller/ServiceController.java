package net.thenextlvl.tweaks.controller;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.thenextlvl.effect.Effect;
import net.thenextlvl.service.Controller;
import net.thenextlvl.service.Services;
import net.thenextlvl.service.economy.Account;
import net.thenextlvl.service.economy.EconomyController;
import net.thenextlvl.service.economy.bank.Bank;
import net.thenextlvl.service.economy.bank.BankController;
import net.thenextlvl.service.economy.currency.Currency;
import net.thenextlvl.service.permission.PermissionController;
import net.thenextlvl.service.permission.PermissionHolder;
import net.thenextlvl.service.permission.feature.GroupMember;
import net.thenextlvl.service.permission.feature.Groups;
import net.thenextlvl.service.permission.feature.Metadata;
import net.thenextlvl.service.permission.feature.Prefixes;
import net.thenextlvl.service.permission.feature.Weight;
import net.thenextlvl.service.placeholder.Placeholders;
import net.thenextlvl.tweaks.TweaksPlugin;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.util.Comparator;
import java.util.Optional;
import java.util.OptionalInt;

@NullMarked
public final class ServiceController {
    private static final Duration TIMEOUT = Duration.ofSeconds(10);

    private final Cache<Key, Object> known = CacheBuilder.newBuilder().expireAfterAccess(Duration.ofMinutes(10)).build();

    public ServiceController(final TweaksPlugin plugin) {
        TweaksPlaceholders.create(plugin, this).register();
    }

    /**
     * Returns the placeholders of PlaceholderAPI and MiniPlaceholders for a text about a player.
     *
     * @param player who the text is about
     * @param viewer who sees the text, or {@code null} if it is not a player
     * @return the tags
     */
    public TagResolver placeholders(final Player player, @Nullable final Player viewer) {
        return viewer != null ? Placeholders.relationalResolver(player, viewer) : Placeholders.resolver(player);
    }

    public TagResolver serviceResolvers(final Player player) {
        final var builder = TagResolver.builder();
        Services.find(PermissionController.class).ifPresent(permissions -> registerPermissionTags(permissions, player, builder));
        final var economy = Services.find(EconomyController.class);
        final var banks = Services.find(BankController.class);
        economy.ifPresent(controller -> registerBalance(controller, "balance", controller.getAccount(player), player, builder));
        banks.ifPresent(controller -> getBank(controller, player).ifPresent(bank ->
                registerBalance(controller, "bank_balance", bank, player, builder)));
        economy.map(EconomyController::getDefaultCurrency)
                .or(() -> banks.map(BankController::getDefaultCurrency))
                .ifPresent(currency -> registerCurrencyTags(player, currency, builder));
        return builder.build();
    }

    private void registerPermissionTags(final PermissionController permissions, final Player player, final TagResolver.Builder builder) {
        final var user = permissions.getUser(player);
        getMetadata(permissions, player, "DISPLAY_NAME").ifPresent(name -> builder.resolver(Placeholder.parsed("chat_display_name", name)));
        registerPrefixes(permissions, user, player.getUniqueId(), "chat", builder);
        getPrimaryGroup(permissions, player).ifPresent(name -> {
            builder.resolver(Placeholder.parsed("group", name));
            permissions.getFeature(Groups.class).ifPresent(groups ->
                    registerPrefixes(permissions, groups.getGroup(name), name, "group", builder));
        });
    }

    private void registerPrefixes(
            final PermissionController permissions, final PermissionHolder holder, final Object id,
            final String tag, final TagResolver.Builder builder
    ) {
        holder.getFeature(Prefixes.class).ifPresent(prefixes -> {
            prefixes.getCachedPrefix()
                    .or(() -> read(new Key(permissions, id, "prefix"), prefixes.getPrefix()).flatMap(prefix -> prefix))
                    .ifPresent(prefix -> builder.resolver(Placeholder.parsed(tag + "_prefix", prefix)));
            prefixes.getCachedSuffix()
                    .or(() -> read(new Key(permissions, id, "suffix"), prefixes.getSuffix()).flatMap(suffix -> suffix))
                    .ifPresent(suffix -> builder.resolver(Placeholder.parsed(tag + "_suffix", suffix)));
        });
    }

    private void registerBalance(final Controller controller, final String tag, final Account account, final Player player, final TagResolver.Builder builder) {
        final var currency = account.getCurrencyProvider().getDefaultCurrency();
        account.getCachedBalance(currency)
                .or(() -> read(new Key(controller, player.getUniqueId(), tag), account.getBalance(currency)))
                .ifPresent(balance -> {
                    builder.resolver(Placeholder.component(tag, currency.format(balance, player)));
                    builder.resolver(Placeholder.parsed(tag + "_unformatted", balance.stripTrailingZeros().toPlainString()));
                });
    }

    /**
     * Returns the first bank the player owns, by name.
     */
    private Optional<Bank> getBank(final BankController controller, final Player player) {
        final var id = player.getUniqueId();
        return read(new Key(controller, id, "bank"), controller.getBanks(id).map(banks -> banks.stream()
                .filter(bank -> bank.getOwner().filter(id::equals).isPresent())
                .min(Comparator.comparing(Bank::getName)))).flatMap(bank -> bank);
    }

    private static void registerCurrencyTags(final Player player, final Currency currency, final TagResolver.Builder builder) {
        currency.getDisplayNameSingular(player.locale()).ifPresent(name -> builder.resolver(Placeholder.component("currency_name", name)));
        currency.getDisplayNamePlural(player.locale()).ifPresent(name -> builder.resolver(Placeholder.component("currency_name_plural", name)));
        currency.getSymbol().ifPresent(symbol -> builder.resolver(Placeholder.component("currency_symbol", symbol)));
    }

    public int getChatDeleteWeight(final Player player) {
        return Services.find(PermissionController.class)
                .flatMap(permissions -> getMetadata(permissions, player, "chat-delete-weight"))
                .flatMap(ServiceController::parse)
                .orElse(-1);
    }

    /**
     * Returns the weight of the player's primary group. While it is not known yet, nobody has a higher one, so that
     * their messages cannot be deleted by mistake.
     */
    public int getWeight(final Player player) {
        final var permissions = Services.find(PermissionController.class).orElse(null);
        if (permissions == null) return 0;
        final var member = permissions.getUser(player).getFeature(GroupMember.class).orElse(null);
        final var groups = permissions.getFeature(Groups.class).orElse(null);
        if (member == null || groups == null) return 0;
        return read(new Key(permissions, player.getUniqueId(), "weight"), member.getPrimaryGroup()
                .flatMap(group -> group.flatMap(name -> groups.getGroup(name).getFeature(Weight.class))
                        .map(Weight::getWeight)
                        .orElseGet(() -> Effect.succeed(OptionalInt.empty())))
        ).map(weight -> weight.orElse(0)).orElse(Integer.MAX_VALUE);
    }

    /**
     * Returns the maximum number of homes that is defined for the player, and waits for it if it has to be loaded.
     */
    public Optional<Integer> getMaxHomeCount(final Player player) {
        return Services.find(PermissionController.class)
                .flatMap(permissions -> permissions.getUser(player).getFeature(Metadata.class))
                .flatMap(metadata -> metadata.getMetadata("max-homes").await(TIMEOUT))
                .flatMap(ServiceController::parse);
    }

    /**
     * Returns the maximum number of homes that is defined for the player, as far as it is known.
     */
    public Optional<Integer> getKnownMaxHomeCount(final OfflinePlayer player) {
        return Services.find(PermissionController.class)
                .flatMap(permissions -> getMetadata(permissions, player, "max-homes"))
                .flatMap(ServiceController::parse);
    }

    private Optional<String> getPrimaryGroup(final PermissionController permissions, final OfflinePlayer player) {
        return permissions.getUser(player).getFeature(GroupMember.class)
                .flatMap(member -> read(new Key(permissions, player.getUniqueId(), "group"), member.getPrimaryGroup()))
                .flatMap(group -> group);
    }

    private Optional<String> getMetadata(final PermissionController permissions, final OfflinePlayer player, final String key) {
        return permissions.getUser(player).getFeature(Metadata.class)
                .flatMap(metadata -> read(new Key(permissions, player.getUniqueId(), "meta." + key), metadata.getMetadata(key)))
                .flatMap(value -> value);
    }

    private static Optional<Integer> parse(final String value) {
        try {
            return Optional.of(Integer.parseInt(value.trim()));
        } catch (final NumberFormatException e) {
            return Optional.empty();
        }
    }

    /**
     * Returns the value of an effect if it is available right away, otherwise the last known one.
     */
    @SuppressWarnings("unchecked")
    private <T> Optional<T> read(final Key key, final Effect<T> effect) {
        effect.tap(value -> known.put(key, value)).timeout(TIMEOUT).fork();
        return Optional.ofNullable((T) known.getIfPresent(key));
    }

    private record Key(Controller controller, Object id, String value) {
    }
}
